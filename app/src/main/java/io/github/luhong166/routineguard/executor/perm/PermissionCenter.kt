package io.github.luhong166.routineguard.executor.perm

import android.Manifest
import android.app.AppOpsManager
import android.app.Application
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Process
import android.provider.Settings
import androidx.core.content.ContextCompat
import io.github.luhong166.routineguard.executor.shizuku.ShizukuHelper

/**
 * 全应用唯一的「权限从哪来、到哪去」入口。
 *
 * 设计原则（用户 2026-12-17 18:4x 当面要求）：
 * **一律在引导页由用户手动点击触发，不在 App 一打开就弹一堆系统授权框。**
 * 所以这个类只做两件事：① 如实报告每项权限现在的状态；② 用户点了某个权限的按钮时，
 * 带他去对应的系统页面。任何自动弹框、启动即申请，在这里都不做。
 *
 * 为什么要一个单独的类：权限分散在四个地方（运行时权限、特殊 AppOps、Shizuku 授权、
 * 前台服务限制），散在 UI 里判断容易漏，且同一个判断在多个页面重复。集中在这里，
 * 加一项权限只改这一个文件。
 */
object PermissionCenter {

    /** 一项权限的当前状态。Unknown 只出现在本机版本号不支持该权限时。 */
    enum class Status {
        /** 已授予，可正常使用 */
        GRANTED,

        /** 未授予，用户点按钮可去补 */
        MISSING,

        /** 本机系统版本不需要这项权限 */
        NOT_REQUIRED,

        /** 已授予但实际用不了（例如 AppOps 显示禁止，或 Shizuku 未运行） */
        BLOCKED,

        /** 系统不给查（例如自启动），只能由用户自己去设置里确认（0.4.8） */
        INFO
    }

    /** 一项权限的完整描述。UI 直接拿去渲染，不用自己拼判断。 */
    data class Item(
        /** 稳定的 id，用于日志与状态记录，不要改 */
        val id: String,
        /** 给人看的中文名 */
        val title: String,
        /** 一句话说明「为什么需要它」，要说清用途而不是背 API 名 */
        val why: String,
        /** 现在的状态 */
        val status: Status,
        /** 缺失时点哪个按钮能去补；已授予时为 null */
        val action: Action?,

        /** 仅 BLOCKED 时有值：说清卡在哪，让用户知道为什么点不了 */
        val blockedReason: String? = null
    )

    /** 用户点击后要做的事。用密封类而不是函数类型，便于 UI 用 when 穷举、不漏分支。 */
    sealed class Action {
        /** 申请一个运行时权限（会弹系统框，但这只在用户点按钮时发生） */
        data class RuntimePermission(val permission: String) : Action()

        /** 跳系统的特殊权限页（AppOps 类，不能用运行时申请） */
        data class SpecialPage(val kind: SpecialKind) : Action()

        /** 在 App 内发起 Shizuku 授权请求 */
        data object ShizukuPermission : Action()

        /** 无法用 Intent 打开的，只能给文字指引（例如要用户手动去开发者选项） */
        data class ManualInstruction(val text: String) : Action()
    }

    enum class SpecialKind {
        /** 使用情况访问权限（PACKAGE_USAGE_STATS） */
        USAGE_ACCESS,

        /** 电池优化豁免（会弹系统确认框，不是通知设置页） */
        BATTERY,

        /** 精确闹钟（Android 12 起要用户单独允许） */
        EXACT_ALARM,

        /** 无障碍服务（切换监听：切换应用时立刻催一轮 tick） */
        ACCESSIBILITY,

        /** 所有文件访问（MANAGE_EXTERNAL_STORAGE）：写 /sdcard/OperitGuard/ 用 */
        ALL_FILES,

        /** 自启动／应用启动管理（荣耀没有可查询的接口，只能引导去设置） */
        AUTOSTART
    }

    /**
     * 全部权限项的现状。UI 每次刷新都调它，不做缓存——
     * 权限随时可能被系统回收（这台荣耀会把通知权限自动收回，实测过），缓存会骗人。
     */
    fun snapshot(app: Application): List<Item> = listOf(
        usageStatsItem(app),
        notificationItem(app),
        shizukuItem(app),
        accessibilityItem(app),
        exactAlarmItem(app),
        batteryItem(app),
        allFilesItem(app),
        autostartItem(app)
    )

    // ---- 使用情况访问权限 ----
    // 判定不能用 checkSelfPermission：它是 AppOps 类权限，声明了也永远返回「未授予」。
    // 正确判法是 AppOpsManager.checkOpNoThrow(OPSTR_GET_USAGE_STATS, uid, packageName)。
    private fun usageStatsItem(app: Application): Item {
        val status = if (hasUsageStats(app)) Status.GRANTED else Status.MISSING
        return Item(
            id = "usage_stats",
            title = "使用情况访问权限",
            why = "采样当前前台是哪个应用。没有它就无法判断你在用什么，整套管控都跑不起来。",
            status = status,
            action = if (status == Status.GRANTED) null
            else Action.SpecialPage(SpecialKind.USAGE_ACCESS)
        )
    }

    /** 使用情况访问权限是否已授予。 */
    fun hasUsageStats(context: Context): Boolean {
        val ops = context.getSystemService(Context.APP_OPS_SERVICE) as? AppOpsManager
            ?: return false
        val mode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ops.unsafeCheckOpNoThrow(
                AppOpsManager.OPSTR_GET_USAGE_STATS,
                Process.myUid(),
                context.packageName
            )
        } else {
            @Suppress("DEPRECATION")
            ops.checkOpNoThrow(
                AppOpsManager.OPSTR_GET_USAGE_STATS,
                Process.myUid(),
                context.packageName
            )
        }
        return mode == AppOpsManager.MODE_ALLOWED
    }

    /**
     * 使用情况访问权限的跳转 Intent。
     *
     * 2026-12-17 实测的坑：带 `package:` data 的那条在荣耀上会被无视（不少 ROM 不认），
     * 落到一个空白页或干脆没反应。所以这里**不带 data**，直接去列表页让用户自己找本应用，
     * 比「点了没动静」强。列表页在荣耀上叫「使用情况访问权限」，能按应用名找到自己。
     */
    private fun usageAccessIntent(): Intent =
        Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }

    // ---- 通知权限 ----
    // Android 13 起是运行时权限；13 以下不需要（默认有）。
    private fun notificationItem(app: Application): Item {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
            return Item(
                id = "notification",
                title = "通知权限",
                why = "本机系统版本不需要（Android 13 起才要求）。",
                status = Status.NOT_REQUIRED,
                action = null
            )
        }
        val granted = ContextCompat.checkSelfPermission(
            app, Manifest.permission.POST_NOTIFICATIONS
        ) == PackageManager.PERMISSION_GRANTED
        return Item(
            id = "notification",
            title = "通知权限",
            why = "前台服务要在通知栏挂一条常驻通知，没有它通知不显示、服务容易被系统掐。",
            status = if (granted) Status.GRANTED else Status.MISSING,
            action = if (granted) null
            else Action.RuntimePermission(Manifest.permission.POST_NOTIFICATIONS)
        )
    }

    // ---- Shizuku 授权 ----
    // 这层不是系统权限，而是 Shizuku 服务自己的授权；状态完全交给 ShizukuHelper 判，不重复实现。
    private fun shizukuItem(app: Application): Item {
        val state = ShizukuHelper.state()
        val status = when (state) {
            ShizukuHelper.State.GRANTED -> Status.GRANTED
            ShizukuHelper.State.NO_PERMISSION -> Status.MISSING
            ShizukuHelper.State.NOT_RUNNING -> Status.BLOCKED
        }
        return Item(
            id = "shizuku",
            title = "Shizuku 授权",
            why = "以 shell 身份执行 pm suspend。没有这个身份，什么应用都封不住。",
            status = status,
            action = when (status) {
                Status.GRANTED -> null
                Status.MISSING -> Action.ShizukuPermission
                // 服务没起来时，申请也没用，只能给指引
                else -> Action.ManualInstruction("先打开 Shizuku App 启动服务，回到这里会自动变成可授权")
            },
            blockedReason = if (status == Status.BLOCKED) "Shizuku 服务没在运行，先打开 Shizuku App 启动它" else null
        )
    }

    // ---- 无障碍服务（切换监听）----
    // 不是必须的权限：不开也能用，只是采样要等每分钟那一轮。
    // 开了以后，切换应用的瞬间就会催一轮 tick——用户 2026-12-17 22:4x 点名要的
    // 「切换 APP 的瞬间采集到」。判定用系统设置里的已启用列表，不用 bind 状态。
    private fun accessibilityItem(app: Application): Item {
        val enabled = isAccessibilityEnabled(app)
        return Item(
            id = "accessibility",
            title = "切换监听（无障碍）",
            why = "切换应用的瞬间就触发一次检查，不用等一分钟。只读包名，不读屏幕内容。",
            status = if (enabled) Status.GRANTED else Status.MISSING,
            action = if (enabled) null else Action.SpecialPage(SpecialKind.ACCESSIBILITY)
        )
    }

    /** 无障碍服务是否已启用。 */
    fun isAccessibilityEnabled(context: Context): Boolean {
        val enabled = Settings.Secure.getString(
            context.contentResolver,
            Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
        ) ?: return false
        val me = context.packageName + "/" + "io.github.luhong166.routineguard.executor.sample.GuardAccessibilityService"
        return enabled.split(':').any { it.equals(me, ignoreCase = true) }
    }

    // ---- 精确闹钟 ----
    // Android 12 起 SCHEDULE_EXACT_ALARM 变成需要用户单独允许的特殊权限；
    // Android 13 起新装默认关闭，不判就会以为能精准每分钟触发、实则被延后。
    private fun exactAlarmItem(app: Application): Item {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) {
            return Item(
                id = "exact_alarm",
                title = "精确闹钟",
                why = "本机系统版本不需要（Android 12 起才要求）。",
                status = Status.NOT_REQUIRED,
                action = null
            )
        }
        val am = app.getSystemService(android.app.AlarmManager::class.java)
        val can = am?.canScheduleExactAlarms() ?: false
        return Item(
            id = "exact_alarm",
            title = "精确闹钟",
            why = "每分钟准点触发一次检查。不准的话计时会漂，限时会放得过宽。",
            status = if (can) Status.GRANTED else Status.MISSING,
            action = if (can) null else Action.SpecialPage(SpecialKind.EXACT_ALARM)
        )
    }

    // ---- 所有文件访问（MANAGE_EXTERNAL_STORAGE）----
    // 0.4.7 新增：Bridge 要往 /sdcard/OperitGuard/ 写 status.json / rules.json。
    // targetSdk 35 下没有这项权限，java.io.File 直接写 /sdcard 会被系统拒掉——
    // 0.4.6 实测：装了 App、内核也在跑，公共目录里却一个文件都没有（appops rejectTime 对得上）。
    // 判法用 Environment.isExternalStorageManager()，不是 checkSelfPermission。
    private fun allFilesItem(app: Application): Item {
        val ok = Build.VERSION.SDK_INT < Build.VERSION_CODES.R ||
            android.os.Environment.isExternalStorageManager()
        return Item(
            id = "all_files",
            title = "所有文件访问",
            why = "往 /sdcard/OperitGuard/ 写状态与规则镜像，Operit 插件才读得到。没有它，App 写了也落不了盘。",
            status = if (ok) Status.GRANTED else Status.MISSING,
            action = if (ok) null else Action.SpecialPage(SpecialKind.ALL_FILES)
        )
    }

    // ---- 自启动（0.4.8 新增，用户要求）----
    // 荣耀的「应用启动管理」没有公开的查询接口，App 查不到自己有没有被允许自启动，
    // 所以这一项不报状态（Status.INFO），只给一个入口让用户自己去开。
    // 为什么重要：不开的话，重启后 BootReceiver 不一定被放行、后台服务也会被系统清——
    // 前台采样「有时行有时不行」，一半是事件丢，一半是服务被系统收了。
    private fun autostartItem(app: Application): Item {
        return Item(
            id = "autostart",
            title = "自启动（应用启动管理）",
            why = "允许自启动、关联启动、后台活动。不开的话服务被系统清掉后不会再起来，采样就会断断续续。",
            status = Status.INFO,
            action = Action.SpecialPage(SpecialKind.AUTOSTART)
        )
    }

    // ---- 电池优化 ----
    // 不是必须的权限，但国产 ROM 不忽略电池优化就会冻后台服务，管控直接失效。
    // 仅提示，不强制。判法用 isIgnoringBatteryOptimizations，不能用 checkSelfPermission。
    private fun batteryItem(app: Application): Item {
        val ignoring = isIgnoringBatteryOptimizations(app)
        return Item(
            id = "battery",
            title = "忽略电池优化",
            why = "国产系统会冻后台服务，熄屏后 tick 会被拖慢甚至停掉。这一项要开，不然熄屏后可能几分钟才动一次。",
            status = if (ignoring) Status.GRANTED else Status.MISSING,
            action = if (ignoring) null else Action.SpecialPage(SpecialKind.BATTERY)
        )
    }

    /** 电池优化豁免的准确判定。UI 用这个，不要用上面快照里的占位值。 */
    fun isIgnoringBatteryOptimizations(context: Context): Boolean {
        val pm = context.getSystemService(Context.POWER_SERVICE) as? android.os.PowerManager
            ?: return false
        return pm.isIgnoringBatteryOptimizations(context.packageName)
    }

    /**
     * 生成「带用户去补这项权限」的 Intent。返回 null 表示没有可直接打开的页面，
     * 调用方应回退到 Action.ManualInstruction 里的文字指引。
     *
     * 通用注意：所有跳转都加 `FLAG_ACTIVITY_NEW_TASK`，因为这些 Intent 从非 Activity
     * 上下文发起时会失败（`startActivity` 要求 FLAG 或 Activity 上下文）。加上无害。
     */
    fun intentFor(context: Context, action: Action): Intent? = when (action) {
        is Action.SpecialPage -> when (action.kind) {
            // 使用情况访问：不带 package data。荣耀上带 data 会被无视、点了没反应（实测），
            // 直接落到列表页让用户自己找本应用，比「点了没动静」强。
            SpecialKind.USAGE_ACCESS -> usageAccessIntent()

            // 精确闹钟：带 package 是官方推荐写法，多数 ROM 认；不认的由调用方回退到列表页
            SpecialKind.EXACT_ALARM ->
                Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM).apply {
                    data = Uri.parse("package:${context.packageName}")
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }

            // 电池优化：2026-12-17 实测「点了没反应」。原因是
            // ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS 需要 Manifest 里有
            // REQUEST_IGNORE_BATTERY_OPTIMIZATIONS 权限，且部分 ROM（含荣耀）直接不认这条。
            // 改为落到「电池优化列表」页，用户在那里把本应用选成「不限制」，路径更稳。
            SpecialKind.BATTERY ->
                Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }

            // 无障碍：去系统无障碍列表，用户自己找「管控执行器 · 切换监听」打开
            SpecialKind.ACCESSIBILITY ->
                Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }

            // 所有文件访问：先试带包名的本应用页；部分 ROM 不认时由调用方回退到总列表页
            SpecialKind.ALL_FILES ->
                Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION).apply {
                    data = Uri.parse("package:${context.packageName}")
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }

            // 自启动：荣耀「应用启动管理」的页面。组件名按社区通行写法试，
            // 打不开时由 MainActivity 回退到本应用的系统详情页。
            SpecialKind.AUTOSTART ->
                Intent().apply {
                    setComponent(android.content.ComponentName(
                        "com.hihonor.systemmanager",
                        "com.hihonor.systemmanager.startupmgr.ui.StartupNormalAppListActivity"
                    ))
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
        }

        // 运行时权限与 Shizuku 授权不走 Intent 打开，由 Activity 侧处理
        else -> null
    }
}
