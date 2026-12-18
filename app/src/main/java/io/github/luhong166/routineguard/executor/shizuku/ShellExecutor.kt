package io.github.luhong166.routineguard.executor.shizuku

import android.content.pm.PackageManager
import rikka.shizuku.Shizuku
import java.util.concurrent.TimeUnit
import kotlin.text.Charsets.UTF_8

/**
 * 通过 Shizuku 以 shell 身份执行命令，以及封装好的「冻结/解冻应用」。
 *
 * 为什么用 `Shizuku.newProcess`（反射调）而不是 AIDL UserService：
 *   写 UserService 要额外一套 aidl、还要在 shizuku 侧起独立进程，第一版没必要。
 *   `newProcess` 用来跑一两条 pm 命令足够了，代价只是要反射。
 *
 * 注意：所有方法都是阻塞 IO，**不得在主线程调用**。
 */
object ShellExecutor {

    /** 一次命令执行的结果。 */
    data class Result(
        val exitCode: Int,
        val stdout: String,
        val stderr: String,
        /** 若是框架层失败（未授权、反射失败、命令没跑起来），这里是原因；命令正常执行完则为 null。 */
        val failure: String? = null
    ) {
        val ok: Boolean get() = failure == null && exitCode == 0

        /** 便于日志：单行摘要。 */
        fun brief(): String = buildString {
            append("exit=").append(exitCode)
            if (stderr.isNotBlank()) append(" err=").append(stderr.trim().take(200))
            if (failure != null) append(" failure=").append(failure)
        }
    }

    /** newProcess 的反射句柄。第一次用到时才解析。 */
    private var newProcessMethod: java.lang.reflect.Method? = null

    private fun resolveNewProcess(): java.lang.reflect.Method? {
        newProcessMethod?.let { return it }
        return try {
            // Shizuku.newProcess(String[] cmd, String[] env, String dir) —— private static
            val m = Shizuku::class.java.getDeclaredMethod(
                "newProcess",
                Array<String>::class.java,
                Array<String>::class.java,
                String::class.java
            )
            m.isAccessible = true
            newProcessMethod = m
            m
        } catch (t: Throwable) {
            null
        }
    }

    /**
     * 以 Shizuku 的 shell 身份执行一条命令。
     * @param timeoutSeconds 超时后 destroy 进程，按失败返回
     */
    fun run(command: String, timeoutSeconds: Long = 10): Result {
        val state = ShizukuHelper.state()
        if (state != ShizukuHelper.State.GRANTED) {
            return Result(-1, "", "", failure = "shizuku_not_granted:$state")
        }
        val method = resolveNewProcess()
            ?: return Result(-1, "", "", failure = "newProcess_reflect_failed")

        val proc: Process = try {
            val ret = method.invoke(null, arrayOf("sh", "-c", command), null, null)
            ret as? Process ?: return Result(-1, "", "", failure = "newProcess_returned_null")
        } catch (t: Throwable) {
            val cause = (t as? java.lang.reflect.InvocationTargetException)?.targetException ?: t
            return Result(-1, "", "", failure = "newProcess_threw:${cause.javaClass.simpleName}:${cause.message}")
        }

        return try {
            // 0.4.4：读流放独立线程并行读，waitFor 才能真正按 timeout 生效。
            // 旧写法「先 readAll 再 waitFor」的坑：子进程若卡住不退出（pm suspend
            // 遇系统服务卡死），readAll 永远等 EOF，超时永远到不了 → worker 线程
            // 永久卡死 → 之后所有 future.get(20s) 全部白等 → tick 卡住、通知停表。
            // 并行读还能顾上大输出（dumpsys package 写满管道会阻塞子进程）。
            val outBuf = StringBuilder()
            val errBuf = StringBuilder()
            val outT = Thread { outBuf.append(readAll(proc.inputStream)) }.apply { isDaemon = true; start() }
            val errT = Thread { errBuf.append(readAll(proc.errorStream)) }.apply { isDaemon = true; start() }
            val finished = if (proc is rikka.shizuku.ShizukuRemoteProcess) {
                proc.waitForTimeout(timeoutSeconds, TimeUnit.SECONDS)
            } else {
                proc.waitFor(timeoutSeconds, TimeUnit.SECONDS)
            }
            if (!finished) {
                proc.destroy()
            }
            outT.join(800)
            errT.join(800)
            if (!finished) {
                Result(-1, outBuf.toString(), errBuf.toString(), failure = "timeout_${timeoutSeconds}s")
            } else {
                Result(proc.exitValue(), outBuf.toString(), errBuf.toString())
            }
        } catch (t: Throwable) {
            try { proc.destroy() } catch (_: Throwable) {}
            Result(-1, "", "", failure = "read_or_wait_failed:${t.javaClass.simpleName}")
        }
    }

    private fun readAll(stream: java.io.InputStream): String = try {
        stream.use { it.readBytes().toString(UTF_8) }
    } catch (t: Throwable) {
        ""
    }

    // ---------------------------------------------------------------- 应用冻结

    /**
     * 冻结一个应用。
     *
     * 用 `pm suspend`（Android 10 引入）：被冻结的应用图标变灰、点开提示「应用已被暂停」，
     * 后台也不跑。这是系统级手段，比杀进程干净、比停用（disable）温和。
     */
    fun suspendApp(packageName: String): Result {
        // --user 0：只影响主人。确认设备有工作资料时也不外溢。
        return run("pm suspend --user 0 '$packageName'")
    }

    /** 解冻。 */
    fun unsuspendApp(packageName: String): Result {
        return run("pm unsuspend --user 0 '$packageName'")
    }

    /** 一次解冻全部（`pm unsuspend --all`），用于「今天不限额了」这类兜底与清理残留。 */
    fun unsuspendAll(): Result {
        return run("pm unsuspend --all --user 0", timeoutSeconds = 15)
    }

    /**
     * 查一个应用当前是否处于冻结状态。
     * 返回 null 表示查不出来（Shizuku 或命令本身出错），不要当成「未冻结」。
     */
    fun isSuspended(packageName: String): Boolean? {
        val r = run("dumpsys package '$packageName' | grep -i 'suspended='")
        if (r.failure != null || !r.ok) return null
        val line = r.stdout.lineSequence().firstOrNull { it.contains("suspended=", true) } ?: return null
        return line.substringAfter("suspended=").trim().startsWith("true", true)
    }

    /**
     * 列出所有被冻结的应用包名。
     * 失败返回 null（区别于「列表为空」）。
     *
     * 【注意：这条命令的解析尚未在真机上验证】`pm list packages` 没有「只看冻结」的旗标
     * （`-s` 是"系统应用"，不是"suspend"），所以只能从 `dumpsys package` 里扫
     * `suspended=true` 的段落。第一版页面没用到这个方法，留到「已封」页时再实测校准。
     */
    fun listSuspended(): List<String>? {
        val r = run("dumpsys package", timeoutSeconds = 20)
        if (r.failure != null || !r.ok) return null
        val out = mutableListOf<String>()
        var current: String? = null
        for (line in r.stdout.lineSequence()) {
            val t = line.trim()
            // 段落首行形如 "Package [com.xxx] (xxxxx):"
            if (t.startsWith("Package [") && t.contains(']')) {
                current = t.substringAfter('[').substringBefore(']').ifBlank { null }
                continue
            }
            // 用户状态下形如 "suspended=true"
            if (current != null && t.startsWith("suspended=") &&
                t.substringAfter('=').trim().startsWith("true", true)
            ) {
                if (current !in out) out.add(current)
            }
        }
        // 空结果要靠一条已知可靠的命令来区分「真没有」与「扫不到」
        val probe = run("echo probe")
        return if (probe.ok) out else null
    }

    /**
     * 查一个包是否已安装，以及是否可被冻结（系统应用可能不行）。
     * 返回 null 表示查不出。
     */
    fun packageExists(packageName: String): Boolean? {
        val r = run("pm list packages '$packageName'")
        if (r.failure != null || !r.ok) return null
        return r.stdout.contains("package:$packageName")
    }
}
