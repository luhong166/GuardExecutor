package io.github.luhong166.routineguard.executor.ui

import android.app.Application
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.luhong166.routineguard.executor.perm.PermissionCenter

/**
 * 设置页。**树形结构**，不是平铺。
 *
 * 用户 2026-12-17 21:3x 明确要求：「每个列表项均为可点击进入的；是树形结构，而非平铺」。
 *
 * 做法：`SettingsRoute` 是一个「当前在树里的哪一格」的状态。
 * 首页（ROOT）列出五个入口；点进去换到对应的二级页；二级页有返回箭头回到 ROOT。
 * 不引 navigation-compose——树只有两层，自己管状态更直接，
 * 也避免切页时丢表单状态（二级页里的输入框要保住）。
 */
private sealed class SettingsRoute {
    data object Root : SettingsRoute()
    data object Permissions : SettingsRoute()
    data object AiNotify : SettingsRoute()
    data object Data : SettingsRoute()
    data object Guide : SettingsRoute()
    data object Declaration : SettingsRoute()
    data object About : SettingsRoute()
}

@Composable
fun SettingsScreen(
    app: Application,
    resumeTick: Int = 0,
    onPermissionClick: (PermissionCenter.Action) -> Unit = {}
) {
    var route by remember { mutableStateOf<SettingsRoute>(SettingsRoute.Root) }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .windowInsetsPadding(WindowInsets.safeDrawing),
        contentAlignment = Alignment.TopCenter
    ) {
        Column(
            modifier = Modifier
                .widthIn(max = 560.dp)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
        ) {
            Spacer(Modifier.height(12.dp))

            when (val r = route) {
                SettingsRoute.Root -> {
                    SettingsTitle("设置")
                    Spacer(Modifier.height(12.dp))
                    SettingsHome(
                        onGo = { route = it }
                    )
                }

                SettingsRoute.AiNotify -> {
                    SettingsBackTitle("发送给 AI 的通知", onBack = { route = SettingsRoute.Root })
                    AiNotifySettings(app)
                }

                SettingsRoute.Permissions -> {
                    SettingsBackTitle("权限", onBack = { route = SettingsRoute.Root })
                    PermissionScreen(
                        app = app,
                        resumeTick = resumeTick,
                        onPermissionClick = onPermissionClick,
                        onGoShield = { },
                        onGoRules = { route = SettingsRoute.Root },
                        showActions = false,
                        embedded = true
                    )
                }

                SettingsRoute.Data -> {
                    SettingsBackTitle("数据", onBack = { route = SettingsRoute.Root })
                    DataSettings(app)
                }

                SettingsRoute.Guide -> {
                    SettingsBackTitle("指南", onBack = { route = SettingsRoute.Root })
                    GuideSettings()
                }

                SettingsRoute.Declaration -> {
                    SettingsBackTitle("声明", onBack = { route = SettingsRoute.Root })
                    DeclarationSettings()
                }

                SettingsRoute.About -> {
                    SettingsBackTitle("关于", onBack = { route = SettingsRoute.Root })
                    AboutSettings()
                }
            }

            Spacer(Modifier.height(24.dp))
        }
    }
}

@Composable
private fun SettingsTitle(text: String) {
    Text(
        text,
        fontSize = 22.sp,
        fontWeight = FontWeight.SemiBold,
        color = MaterialTheme.colorScheme.onBackground
    )
}

@Composable
private fun SettingsBackTitle(text: String, onBack: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        TextButton(onClick = onBack, contentPadding = androidx.compose.foundation.layout.PaddingValues(0.dp)) {
            Text("← 设置")
        }
        Spacer(Modifier.weight(1f))
        Text(
            text,
            fontSize = 20.sp,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onBackground
        )
    }
}

/**
 * 设置首页：五个入口，每项可点。
 *
 * 为什么用「一行一条、带右箭头」而不是卡片：树形结构里第一层是**目录**，
 * 目录项该是细行、不该是厚卡片——卡片会让人以为点进去是内容页。
 */
@Composable
private fun SettingsHome(onGo: (SettingsRoute) -> Unit) {
    Card(
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column {
            SettingsRow("发送给 AI 的通知", "管理员、日报") { onGo(SettingsRoute.AiNotify) }
            SettingsDivider()
            // 权限放第二位（用户 2026-12-17 21:5x 明确：「位于第二个」）。
            // 首次启动会直接进权限页；之后要看权限，就从这里进。
            SettingsRow("权限", "使用情况访问、通知、Shizuku 等") { onGo(SettingsRoute.Permissions) }
            SettingsDivider()
            SettingsRow("数据", "导出设置与统计") { onGo(SettingsRoute.Data) }
            SettingsDivider()
            SettingsRow("指南", "APP 与插件的介绍") { onGo(SettingsRoute.Guide) }
            SettingsDivider()
            SettingsRow("声明", "无联网说明") { onGo(SettingsRoute.Declaration) }
            SettingsDivider()
            SettingsRow("关于", "版本、网址") { onGo(SettingsRoute.About) }
        }
    }
}

@Composable
private fun SettingsRow(title: String, subtitle: String?, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 20.dp, vertical = 16.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, fontSize = 15.sp)
            if (subtitle != null) {
                Text(subtitle, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        Text("›", fontSize = 18.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun SettingsDivider() {
    HorizontalDivider(
        color = MaterialTheme.colorScheme.outlineVariant,
        modifier = Modifier.padding(horizontal = 20.dp)
    )
}
