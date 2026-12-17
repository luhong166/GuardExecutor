package io.github.luhong166.routineguard.executor.exec

import android.os.Handler
import android.os.Looper
import io.github.luhong166.routineguard.executor.shizuku.ShizukuHelper
import io.github.luhong166.routineguard.executor.shizuku.ShellExecutor
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicLong

/**
 * 执行层门面：所有需要 shell 身份的动作都从这里出去。
 *
 * 职责：
 * - 单线程队列：冻结/解冻不并发跑，避免两条 pm 命令互相踩（suspend 与 unsuspend 同一包并发会得到怪异结果）。
 * - 统一回调到主线程，界面不用自己切线程。
 * - 保留一小组最近记录，供排障页显示「刚才到底跑了什么、返回什么」——这是本项目最需要的东西，
 *   因为出问题时用户看不到任何东西，只能靠这层留痕。
 */
object ShieldExecutor {

    /** 一条执行记录。 */
    data class Record(
        val id: Long,
        /** 动作名，如 `suspend`、`unsuspend`、`suspend_all_check` */
        val action: String,
        /** 目标，可为空（如 `unsuspend_all`） */
        val target: String?,
        val result: ShellExecutor.Result,
        /** 发起时刻（毫秒） */
        val at: Long = System.currentTimeMillis(),
    ) {
        fun summary(): String = buildString {
            append('#').append(id).append(' ').append(action)
            if (target != null) append(' ').append(target)
            append(" → ").append(if (result.ok) "成功" else "失败")
            if (!result.ok) append("（").append(result.brief()).append('）')
        }

        /**
         * 供「复制」用的纯文本全文。
         * 屏幕识别常把 shell 输出认错（`s0` 认成 `sO`、`AN00` 认成 `ANO0`），
         * 所以详情必须能原样复制出去，别靠截图。
         */
        fun toText(): String = buildString {
            append("[").append(formatTime(at)).append("] ")
            append(action)
            if (target != null) append(' ').append(target)
            append(if (result.ok) " → 成功" else " → 失败")
            append("  exit=").append(result.exitCode)
            if (result.stdout.isNotBlank()) append('\n').append(result.stdout.trim())
            if (result.stderr.isNotBlank()) append("\n[stderr]\n").append(result.stderr.trim())
            if (result.failure != null) append("\n[failure] ").append(result.failure)
        }
    }

    private fun formatTime(millis: Long): String {
        val fmt = java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.getDefault())
        return fmt.format(java.util.Date(millis))
    }

    private val seq = AtomicLong(0)
    private const val HISTORY_CAP = 50
    private val history = ArrayDeque<Record>()

    private val worker = Executors.newSingleThreadExecutor { r ->
        Thread(r, "guard-exec").apply { isDaemon = true }
    }
    private val main = Handler(Looper.getMainLooper())

    private fun post(action: String, target: String?, block: () -> ShellExecutor.Result) {
        val id = seq.incrementAndGet()
        worker.execute {
            val result = try {
                block()
            } catch (t: Throwable) {
                ShellExecutor.Result(-1, "", "", failure = "exception:${t.javaClass.simpleName}:${t.message}")
            }
            val rec = Record(id, action, target, result)
            synchronized(history) {
                history.addLast(rec)
                while (history.size > HISTORY_CAP) history.removeFirst()
            }
            main.post { listeners.toList().forEach { it(rec) } }
        }
    }

    /**
     * 阻塞版：在 worker 线程跑完，把结果直接还给调用线程。
     *
     * 【为什么要有这一版——0.4.2 的「只能锁不能解」就是缺了它】
     * [post] 的回调走 `main.post`。如果调用方在主线程上等结果（例如按钮 onClick 里
     * 调 TickEngine.forceRelease → runShell 里 CountDownLatch.await(15s)），主线程被
     * await 卡住 → main.post 的回调永远排不上 → latch 永远不 countDown → 白等 15 秒
     * 超时返回 false。用户看到的就是「点了解除没反应」。
     * 这一版用 Future 等 worker 的结果，**不依赖主线程**，谁调都能拿到真结果。
     * 回调仍照旧 post 到主线程，界面监听不受影响。
     */
    private fun runBlocking(
        action: String,
        target: String?,
        block: () -> ShellExecutor.Result
    ): ShellExecutor.Result {
        val id = seq.incrementAndGet()
        val future = worker.submit<ShellExecutor.Result> {
            val result = try {
                block()
            } catch (t: Throwable) {
                ShellExecutor.Result(-1, "", "", failure = "exception:${t.javaClass.simpleName}:${t.message}")
            }
            val rec = Record(id, action, target, result)
            synchronized(history) {
                history.addLast(rec)
                while (history.size > HISTORY_CAP) history.removeFirst()
            }
            main.post { listeners.toList().forEach { it(rec) } }
            result
        }
        return try {
            future.get(20, java.util.concurrent.TimeUnit.SECONDS)
        } catch (t: Throwable) {
            future.cancel(true)
            ShellExecutor.Result(-1, "", "", failure = "blocking_wait_failed:${t.javaClass.simpleName}")
        }
    }

    /** 阻塞冻结。**不得在主线程调用**（会卡住界面），请放 IO 线程。 */
    fun suspendBlocking(packageName: String): ShellExecutor.Result =
        runBlocking("suspend", packageName) { ShellExecutor.suspendApp(packageName) }

    /** 阻塞解冻。**不得在主线程调用**（会卡住界面），请放 IO 线程。 */
    fun unsuspendBlocking(packageName: String): ShellExecutor.Result =
        runBlocking("unsuspend", packageName) { ShellExecutor.unsuspendApp(packageName) }

    private val listeners = mutableListOf<(Record) -> Unit>()

    fun observe(onRecord: (Record) -> Unit) {
        listeners.add(onRecord)
    }

    fun removeObserver(onRecord: (Record) -> Unit) {
        listeners.remove(onRecord)
    }

    fun historySnapshot(): List<Record> = synchronized(history) { history.toList() }

    fun clearHistory() {
        synchronized(history) { history.clear() }
    }

    // ---------------------------------------------------------------- 动作

    /** 冻结一个应用。回调在主线程。 */
    fun suspend(packageName: String, onDone: ((Record) -> Unit)? = null) {
        if (onDone != null) onceListener(onDone)
        post("suspend", packageName) { ShellExecutor.suspendApp(packageName) }
    }

    /** 解冻一个应用。 */
    fun unsuspend(packageName: String, onDone: ((Record) -> Unit)? = null) {
        if (onDone != null) onceListener(onDone)
        post("unsuspend", packageName) { ShellExecutor.unsuspendApp(packageName) }
    }

    /** 解冻全部。 */
    fun unsuspendAll(onDone: ((Record) -> Unit)? = null) {
        if (onDone != null) onceListener(onDone)
        post("unsuspend_all", null) { ShellExecutor.unsuspendAll() }
    }

    /** 查一个应用是否被冻结。 */
    fun querySuspended(packageName: String, onDone: ((Record) -> Unit)? = null) {
        if (onDone != null) onceListener(onDone)
        post("query_suspended", packageName) {
            // 把布尔结果折叠成 exitCode 0/1，统一走 Result 结构，省一套回调
            val b = ShellExecutor.isSuspended(packageName)
            when (b) {
                null -> ShellExecutor.Result(-1, "", "", failure = "query_failed")
                true -> ShellExecutor.Result(0, "suspended=true", "")
                false -> ShellExecutor.Result(0, "suspended=false", "")
            }
        }
    }

    /** 一条探活命令，验证 shell 身份到底拿没拿到。 */
    fun probe(onDone: ((Record) -> Unit)? = null) {
        if (onDone != null) onceListener(onDone)
        post("probe", null) {
            // id 能打出 uid=2000(shell) 就说明身份对了
            ShellExecutor.run("id; echo ---; getprop ro.product.model", timeoutSeconds = 8)
        }
    }

    /**
     * 扫一遍冻结名单。用 `dumpsys package` 全量扫，耗时较长（真机上可能几秒），
     * 所以超时给宽一点。结果为空时不能等同于「命令失败」，靠尾部探活区分。
     */
    fun listSuspended(onDone: ((Record) -> Unit)? = null) {
        if (onDone != null) onceListener(onDone)
        post("list_suspended", null) {
            val list = ShellExecutor.listSuspended()
            if (list == null) {
                ShellExecutor.Result(-1, "", "", failure = "list_failed")
            } else {
                ShellExecutor.Result(
                    0,
                    if (list.isEmpty()) "（无冻结应用）" else list.joinToString("\n"),
                    ""
                )
            }
        }
    }

    // 一次性回调：执行完自动摘除，避免页面反复刷新时叠一堆监听
    private fun onceListener(onDone: (Record) -> Unit) {
        lateinit var wrap: (Record) -> Unit
        wrap = { record ->
            removeObserver(wrap)
            onDone(record)
        }
        observe(wrap)
    }

    /** 当前 Shizuku 状态，透传给界面用。 */
    fun shizukuState(): ShizukuHelper.State = ShizukuHelper.state()
}
