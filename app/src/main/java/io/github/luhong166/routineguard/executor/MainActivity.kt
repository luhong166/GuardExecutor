package io.github.luhong166.routineguard.executor

import android.app.Application
import android.content.Intent
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import io.github.luhong166.routineguard.executor.perm.PermissionCenter
import io.github.luhong166.routineguard.executor.shizuku.ShizukuHelper
import io.github.luhong166.routineguard.executor.ui.ConsoleScreen
import io.github.luhong166.routineguard.executor.ui.GuardAppShell
import io.github.luhong166.routineguard.executor.ui.GuardTheme
import io.github.luhong166.routineguard.executor.ui.PermissionScreen
import io.github.luhong166.routineguard.executor.ui.RuleScreen
import io.github.luhong166.routineguard.executor.ui.SettingsScreen
import io.github.luhong166.routineguard.executor.ui.ShieldScreen

/**
 * 唯一的 Activity，两个页面切换：权限引导页 / 冻结测试页。
 *
 * **启动时什么都不申请**（用户 2026-12-17 18:4x 明确要求）：
 * 打开 App 只做两件事——注册 Shizuku 监听、显示引导页。
 * 任何系统授权框都只能在用户点了引导页上的按钮之后出现。
 *
 * 关于「去设置里开了、回来还显示待授予」：那是页面里存的 items 没重算。
 * 这里用一个 resumeSequence 计数器，每次从别处回到本页就 +1，引导页监听它重算。
 * 这样用户不用手动点刷新，也不用退出重进。
 *
 * 关于「页面和手机通知栏重合」（用户 19:3x 指出）：
 * 用 enableEdgeToEdge() 让内容铺到全屏，再由页面自己按 WindowInsets 留出通知栏与
 * 导航栏的高度。这样背景能延伸到底、不留割裂的色带，内容又不会被栏压住。
 */
class MainActivity : ComponentActivity() {

    /** 运行时权限：由引导页按钮触发，这个 launcher 只负责发起，不主动调 */
    private val requestRuntimePermission =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            if (!granted) Toast.makeText(this, "没给这项权限，对应功能会不可用", Toast.LENGTH_SHORT).show()
            resumeTick++
        }

    /**
     * 「回到前台」的计数。每次 onResume 自增，Compose 侧用它触发权限重算。
     * 这是自动刷新的真解法：从系统设置页返回必然走 onResume。
     */
    var resumeTick by mutableStateOf(0)
        private set

    override fun onResume() {
        super.onResume()
        resumeTick++
    }

    /** 首次引导是否已完成。存在 SharedPreferences，一次写完永不再看。 */
    private fun hasOnboarded(): Boolean =
        getSharedPreferences("guard", MODE_PRIVATE).getBoolean("onboarded", false)

    private fun markOnboarded() {
        getSharedPreferences("guard", MODE_PRIVATE).edit().putBoolean("onboarded", true).apply()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        // Shizuku 的三个监听器在这里注册一次，之后整个进程都吃这套。
        // init 是幂等的，不弹任何框，纯粹挂监听。
        ShizukuHelper.init(application)

        // 已经完成过首次引导的话，进主界面时顺手把内核拉起来。
        // 为什么必须做：内核只在「权限页 → 启动内核并去规则页」那一下被启动过。
        // 一旦首次引导走完、之后每次打开直接进主界面，就再也没有地方启动它了——
        // 用户看到的现象就是「统计里全是管控执行器自己、限时怎么都不触发」：
        // 因为 tick 只在 App 被打开时跑了一次（onStartCommand），之后循环没起来。
        // 这里补一刀：只要内核该在跑（引导已完成），进主界面就拉起来。
        // 服务是 START_STICKY + 幂等启动，重复调用不会叠出第二个循环（onStartCommand
        // 里 `if (!looping)` 挡住）。
        if (hasOnboarded()) {
            runCatching {
                TickService.start(applicationContext)
            }
        }

        setContent {
            // 首次启动（装好后第一次打开）走权限引导页；之后每次打开直接进主导航。
            // 用户 2026-12-17 21:5x：「只有第一次打开时一打开就出现权限设置，后来就不出现，直接进入了」。
            // 之后想再看权限，去 设置 → 权限（位于第二个）。
            var showPermission by remember { mutableStateOf(!hasOnboarded()) }

            // 声明弹窗（0.4.4 补：0.4.3 说加了 DeclarationDialog，代码里没有）
            // 每次进入都弹，勾了「不再显示」并确认才写 declarationSeen。
            val declStore = remember {
                io.github.luhong166.routineguard.executor.rule.RuleStore(applicationContext)
            }
            var showDeclaration by remember { mutableStateOf(!declStore.loadSettings().declarationSeen) }

            GuardTheme {
                Surface(modifier = Modifier.fillMaxSize()) {
                    if (showPermission) {
                        PermissionScreen(
                            app = application,
                            resumeTick = resumeTick,
                            onPermissionClick = ::handlePermissionAction,
                            onGoShield = { /* 冻结测试页已并入规则页 */ },
                            onGoRules = {
                                markOnboarded()
                                showPermission = false
                            }
                        )
                    } else {
                        io.github.luhong166.routineguard.executor.ui.GuardAppShell(
                            rulesContent = { RuleScreen(app = application) },
                            consoleContent = { ConsoleScreen(app = application, refreshTick = resumeTick) },
                            settingsContent = {
                                SettingsScreen(
                                    app = application,
                                    resumeTick = resumeTick,
                                    onPermissionClick = ::handlePermissionAction
                                )
                            }
                        )
                    }
                }
                if (showDeclaration) {
                    io.github.luhong166.routineguard.executor.ui.DeclarationDialog(
                        onDismiss = { showDeclaration = false },
                        onDontShowAgain = {
                            val s = declStore.loadSettings()
                            declStore.saveSettings(
                                s.copy(declarationSeen = true, updatedAtMillis = System.currentTimeMillis())
                            )
                            showDeclaration = false
                        }
                    )
                }
            }
        }
    }

    /**
     * 引导页上点了某一项权限。
     *
     * 三条分支各走自己的通道：运行时权限走 launcher；特殊页面走 Intent；
     * Shizuku 授权交给 ShizukuHelper。任何一条失败都明确告知，不静默吞掉——
     * 上一版电池优化「点了没反应」就是失败被吞了，用户以为是坏了。
     */
    private fun handlePermissionAction(action: PermissionCenter.Action) {
        when (action) {
            is PermissionCenter.Action.RuntimePermission ->
                requestRuntimePermission.launch(action.permission)

            is PermissionCenter.Action.SpecialPage -> {
                val target = PermissionCenter.intentFor(this, action)
                if (target == null) {
                    Toast.makeText(this, "这个权限没有可直接打开的页面", Toast.LENGTH_SHORT).show()
                    return
                }
                try {
                    startActivity(target)
                } catch (e: android.content.ActivityNotFoundException) {
                    // 所有文件访问：带包名的本应用页部分 ROM 不认，回退到总列表页
                    if (action is PermissionCenter.Action.SpecialPage &&
                        action.kind == PermissionCenter.SpecialKind.ALL_FILES
                    ) {
                        val fallback = runCatching {
                            startActivity(
                                Intent(android.provider.Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION)
                                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                            )
                        }
                        if (fallback.isSuccess) return
                    }
                    // 自启动：荣耀的启动管理页打不开时，退回本应用的系统详情页
                    if (action is PermissionCenter.Action.SpecialPage &&
                        action.kind == PermissionCenter.SpecialKind.AUTOSTART
                    ) {
                        val fallback = runCatching {
                            startActivity(
                                Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS)
                                    .setData(android.net.Uri.parse("package:$packageName"))
                                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                            )
                        }
                        if (fallback.isSuccess) {
                            Toast.makeText(this, "没找到启动管理页，已打开应用详情；请把「自启动」「关联启动」「后台活动」都打开", Toast.LENGTH_LONG).show()
                            return
                        }
                    }
                    Toast.makeText(this, "这台机器打不开对应的设置页，需手动在设置里找", Toast.LENGTH_LONG).show()
                }
            }

            PermissionCenter.Action.ShizukuPermission ->
                ShizukuHelper.requestPermission()

            is PermissionCenter.Action.ManualInstruction ->
                Toast.makeText(this, action.text, Toast.LENGTH_LONG).show()
        }
    }
}
