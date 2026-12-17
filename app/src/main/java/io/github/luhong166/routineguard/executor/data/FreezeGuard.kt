package io.github.luhong166.routineguard.executor.data

import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager

/**
 * 冻结白名单与系统应用豁免。
 *
 * 两件事分开看，别混：
 *
 * ① **白名单**（用户在设置里能看到的）：那几个「绝对不能封」的应用。
 *    用户 2026-12-17 21:3x 点名要加：Shizuku（`moe.shizuku.privileged.api` 与
 *    `moe.shizuku.manager` 两个包）、Operit1（`com.ai.assistance.operit`）、
 *    Operit2（`app.operit`）。
 *    **这四个强制加入**，用户不能从界面上删掉。
 *    界面上只显示这四个，**不显示系统应用**（用户明说）。
 *
 * ② **系统应用豁免**（界面上不显示，但判定时一律跳过）：
 *    把系统设置、电话、桌面封了会出事——轻则打不开设置，重则接不了电话。
 *    所以判定层直接豁免所有 `FLAG_SYSTEM` 应用，且这一条**不开放给用户改**。
 *    为什么不显示在界面上：显示出来用户会以为可以删，删了就出事；
 *    不显示，行为照旧生效，界面干净。
 *
 * 还有一个**硬编码的自我保护**：本 App 自己不封。
 * 封了自己等于把管理入口一起封掉，没有手动解封入口就真死了。
 */
object FreezeGuard {

    /** 强制白名单：不能从界面上删。 */
    val FORCED: List<ForcedEntry> = listOf(
        ForcedEntry("moe.shizuku.privileged.api", "Shizuku 服务", "没有它就不能以 shell 身份执行封禁"),
        ForcedEntry("moe.shizuku.manager", "Shizuku 管理器", "Shizuku 的界面入口"),
        ForcedEntry("com.ai.assistance.operit", "Operit 1", "AI 对话入口"),
        ForcedEntry("app.operit", "Operit 2", "AI 对话入口")
    )

    data class ForcedEntry(val packageName: String, val label: String, val why: String)

    /** 本 App 自己的包名：永不封自己。 */
    private const val SELF = "io.github.luhong166.routineguard.executor"

    /**
     * 这个包是否豁免（不参与封禁）。
     *
     * @param settings 设置（含用户自加的额外白名单）
     */
    fun isExempt(context: Context, pkg: String, settings: Settings): Boolean {
        if (pkg == SELF) return true
        if (FORCED.any { it.packageName == pkg }) return true
        if (pkg in settings.whitelist) return true
        return isSystemApp(context, pkg)
    }

    /** 是否系统应用。查不到时按 false 处理（宁可多管一个，也别把该管的漏了）。 */
    fun isSystemApp(context: Context, pkg: String): Boolean = try {
        val ai: ApplicationInfo = context.packageManager.getApplicationInfo(pkg, 0)
        (ai.flags and ApplicationInfo.FLAG_SYSTEM) != 0
    } catch (e: PackageManager.NameNotFoundException) {
        false
    }

    /** 给界面用：白名单列表（只含强制项，系统应用不显示）。 */
    fun visibleWhitelist(): List<ForcedEntry> = FORCED
}
