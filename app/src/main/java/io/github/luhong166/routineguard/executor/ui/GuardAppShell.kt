package io.github.luhong166.routineguard.executor.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.List
import androidx.compose.material.icons.filled.Settings

/**
 * 底部导航外壳。
 *
 * 三个页签：规则 / 控制台 / 设置。
 *
 * 为什么用 `NavigationBar` 而不是自己画一排按钮：它是 Material3 的标准底部导航，
 * 自带选中态、涟漪、无障碍语义；自己画要重做这些，且要处理导航栏 insets。
 *
 * 为什么不在页签内部再套一层 NavController：这个 App 只有三页，且每页的状态
 * （规则表单、滚动位置）需要在切页时保住。用 `rememberSaveable` + 一个 `when`
 * 比引入 navigation-compose 依赖简单得多，也不会在切页时丢状态。
 *
 * 设置页内部的树形结构不用导航库：用「当前在哪一层」的状态自己管（见 SettingsScreen），
 * 树的深度只有两层，不需要路由表。
 */
enum class Tab(val label: String, val icon: ImageVector) {
    RULES("规则", Icons.Filled.Build),
    CONSOLE("控制台", Icons.Filled.List),
    SETTINGS("设置", Icons.Filled.Settings)
}

@Composable
fun GuardAppShell(
    rulesContent: @Composable () -> Unit,
    consoleContent: @Composable () -> Unit,
    settingsContent: @Composable () -> Unit
) {
    var tab by remember { mutableStateOf(Tab.RULES) }

    Scaffold(
        bottomBar = {
            NavigationBar(
                containerColor = MaterialTheme.colorScheme.surface,
                tonalElevation = 0.dp
            ) {
                Tab.entries.forEach { t ->
                    NavigationBarItem(
                        selected = tab == t,
                        onClick = { tab = t },
                        icon = { Icon(t.icon, contentDescription = t.label, modifier = Modifier.size(22.dp)) },
                        label = { Text(t.label, fontSize = 11.sp) }
                    )
                }
            }
        },
        containerColor = MaterialTheme.colorScheme.background
    ) { inner ->
        // 页面自己处理顶部 insets（状态栏），这里只让出底部导航栏的高度
        Box(Modifier.fillMaxSize().padding(bottom = inner.calculateBottomPadding())) {
            when (tab) {
                Tab.RULES -> rulesContent()
                Tab.CONSOLE -> consoleContent()
                Tab.SETTINGS -> settingsContent()
            }
        }
    }
}
