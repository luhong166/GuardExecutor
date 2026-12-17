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

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        // Shizuku 的三个监听器在这里注册一次，之后整个进程都吃这套。
        // init 是幂等的，不弹任何框，纯粹挂监听。
        ShizukuHelper.init(application)

        setContent {
            // 首次进入（权限还没齐）走权限引导页；之后进主导航（规则 / 控制台 / 设置）
            var showPermission by remember { mutableStateOf(true) }
            GuardTheme {
                Surface(modifier = Modifier.fillMaxSize()) {
                    if (showPermission) {
                        PermissionScreen(
                            app = application,
                            resumeTick = resumeTick,
                            onPermissionClick = ::handlePermissionAction,
                            onGoShield = { /* 冻结测试页已并入规则页 */ },
                            onGoRules = { showPermission = false }
                        )
                    } else {
                        io.github.luhong166.routineguard.executor.ui.GuardAppShell(
                            rulesContent = { RuleScreen(app = application) },
                            consoleContent = { ConsoleScreen(app = application, refreshTick = resumeTick) },
                            settingsContent = { SettingsScreen(app = application) }
                        )
                    }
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
