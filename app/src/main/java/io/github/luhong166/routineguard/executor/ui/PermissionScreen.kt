package io.github.luhong166.routineguard.executor.ui

import android.app.Application
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.luhong166.routineguard.executor.perm.PermissionCenter
import io.github.luhong166.routineguard.executor.shizuku.ShizukuHelper

/**
 * 权限引导页。
 *
 * **启动时什么都不申请**，所有系统交互都由这里的点击触发。
 * 点「去授予」才发生系统交互，已授予的那行显示「已授予」且不可点。
 *
 * 版式（用户 2026-12-17 19:3x 定的）：
 * ① 全部权限合成一个圆角卡片，内部用分隔线；左名称、右状态。
 * ② **整体居中**：内容限制最大宽度（宽屏与折叠屏上不铺成一整条），水平居中。
 * ③ **避开通知栏**：内容按 `WindowInsets.safeDrawing` 留边，背景仍铺满整屏。
 * ④ 配色走 `GuardTheme` 的自定义 scheme，不再用 Material 默认的灰紫。
 */
@Composable
fun PermissionScreen(
    app: Application,
    resumeTick: Int,
    onPermissionClick: (PermissionCenter.Action) -> Unit,
    onGoShield: () -> Unit,
    onGoRules: () -> Unit = {},
    /** 是否显示底部那两个按钮。首次引导时显示（启动内核），从设置进来时不显示。 */
    showActions: Boolean = true,
    /**
     * 嵌入模式：不自己套 Box/verticalScroll，直接吐内容列。
     *
     * 为什么需要：从「设置 → 权限」进来时，外层 SettingsScreen 已经是一个
     * `Column + verticalScroll`。如果这里再来一层 `verticalScroll`，
     * 就成了同方向滚动嵌套——Compose 会直接抛
     * `IllegalStateException: Vertically scrollable component was measured with
     * an infinity maximum height constraints`，表现为**点进权限页就闪退**（0.4.1 实测）。
     * 嵌入时外层管滚动，这里只管吐内容。
     */
    embedded: Boolean = false
) {
    val context = LocalContext.current
    // 每次进页面重算，不缓存：这台荣耀会自己回收通知权限（实测过），缓存会骗人
    var items by remember { mutableStateOf(PermissionCenter.snapshot(app)) }
    // 手动刷新：从系统页回来时状态可能已经变了，而 Compose 不知道你出去过
    var tick by remember { mutableStateOf(0) }

    // Shizuku 状态变化时自动刷一次（连上/断开都会回调）
    DisposableEffect(Unit) {
        val refresh: () -> Unit = { items = PermissionCenter.snapshot(app) }
        ShizukuHelper.observe(refresh)
        onDispose { ShizukuHelper.removeObserver(refresh) }
    }
    // tick 变了就重算，这是刷新按钮的落点
    LaunchedEffect(tick) { items = PermissionCenter.snapshot(app) }
    // 从系统设置页返回、或权限框关闭，都会让 resumeTick 变化，自动重算一次
    LaunchedEffect(resumeTick) { items = PermissionCenter.snapshot(app) }

    // 外层负责留出系统栏的高度；背景色由 Surface 铺满
    if (embedded) {
        // 嵌入模式：外层已有滚动容器，这里只吐内容列，不再套 Box / verticalScroll。
        // 套了就是同方向滚动嵌套 → 直接闪退（0.4.1 实测）。
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
        ) {
            PermissionBody(
                app = app,
                items = items,
                onPermissionClick = onPermissionClick,
                onRefresh = { items = PermissionCenter.snapshot(app); tick++ },
                showActions = showActions,
                onGoRules = onGoRules,
                onGoShield = onGoShield
            )
        }
        return
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .windowInsetsPadding(WindowInsets.safeDrawing),
        contentAlignment = Alignment.TopCenter
    ) {
        Column(
            modifier = Modifier
                // 居中且不铺满：手机上约等于铺满，平板/折叠屏上收成中间一条
                .widthIn(max = 560.dp)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
        ) {
            PermissionBody(
                app = app,
                items = items,
                onPermissionClick = onPermissionClick,
                onRefresh = { items = PermissionCenter.snapshot(app); tick++ },
                showActions = showActions,
                onGoRules = onGoRules,
                onGoShield = onGoShield
            )
            Spacer(Modifier.height(24.dp))
        }
    }
}

/**
 * 权限页的正文（不含外层容器）。两种模式共用同一份，避免抄两遍。
 */
@Composable
private fun PermissionBody(
    app: Application,
    items: List<PermissionCenter.Item>,
    onPermissionClick: (PermissionCenter.Action) -> Unit,
    onRefresh: () -> Unit,
    showActions: Boolean,
    onGoRules: () -> Unit,
    onGoShield: () -> Unit
) {
    Spacer(Modifier.height(16.dp))

    // 标题行：左标题，右纯图标刷新
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(
            "权限",
            fontSize = 22.sp,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onBackground,
            modifier = Modifier.weight(1f)
        )
        IconButton(onClick = onRefresh) {
            Icon(
                imageVector = Icons.Filled.Refresh,
                contentDescription = "刷新权限状态",
                tint = MaterialTheme.colorScheme.primary
            )
        }
    }

    Spacer(Modifier.height(10.dp))

    // 五项合成一个卡片，内部用分隔线
    Card(
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surface
        ),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column {
            items.forEachIndexed { index, item ->
                PermissionRow(item, onPermissionClick)
                if (index != items.lastIndex) {
                    HorizontalDivider(
                        color = MaterialTheme.colorScheme.outlineVariant,
                        thickness = 1.dp,
                        modifier = Modifier.padding(horizontal = 20.dp)
                    )
                }
            }
        }
    }

    Spacer(Modifier.height(14.dp))

    SampleProbeCard(app)

    Spacer(Modifier.height(14.dp))

    if (showActions) {
        // 主按钮：启动内核并进入规则页。启动内核是这之后所有功能的前提，
        // 放在这个位置是因为用户补完权限后，下一步就是让它跑起来。
        Button(
            onClick = {
                io.github.luhong166.routineguard.executor.TickService.start(app)
                onGoRules()
            },
            modifier = Modifier
                .fillMaxWidth()
                .height(48.dp),
            shape = RoundedCornerShape(12.dp),
            enabled = items.none { it.id == "shizuku" && it.status != PermissionCenter.Status.GRANTED }
        ) { Text("启动内核并去规则页", fontSize = 15.sp) }

        Spacer(Modifier.height(8.dp))

        // 次按钮：冻结测试页，只做单点验证，不是主线
        OutlinedButton(
            onClick = onGoShield,
            modifier = Modifier
                .fillMaxWidth()
                .height(44.dp),
            shape = RoundedCornerShape(12.dp)
        ) { Text("冻结测试页", fontSize = 14.sp) }
    }
}

/**
 * 一行权限：左名右态，中间没有解释文字。
 *
 * 右侧三态：
 * - GRANTED / NOT_REQUIRED：绿色「已授予」，不可点
 * - MISSING：主色「去授予」，可点
 * - BLOCKED：红色「不可用」，不可点，名下补一行小字说明原因（全页唯一保留的说明文字）
 *
 * 颜色取自 GuardColors，不在各处硬写 0xFF 字面量，换主题时一处改全变。
 */
@Composable
private fun PermissionRow(
    item: PermissionCenter.Item,
    onClick: (PermissionCenter.Action) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp, vertical = 16.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                item.title,
                fontSize = 15.sp,
                color = MaterialTheme.colorScheme.onSurface
            )
            // 仅 BLOCKED 时补一行小字
            if (item.status == PermissionCenter.Status.BLOCKED) {
                Spacer(Modifier.height(2.dp))
                Text(
                    item.blockedReason ?: "条件不满足",
                    fontSize = 12.sp,
                    color = GuardColors.blocked.copy(alpha = 0.9f)
                )
            }
        }

        Spacer(Modifier.width(12.dp))

        val action = item.action
        when (item.status) {
            PermissionCenter.Status.MISSING -> {
                if (action != null && action !is PermissionCenter.Action.ManualInstruction) {
                    TextButton(
                        onClick = { onClick(action) },
                        contentPadding = androidx.compose.foundation.layout.PaddingValues(
                            horizontal = 10.dp,
                            vertical = 0.dp
                        )
                    ) {
                        Text(
                            "去授予",
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Medium,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                } else {
                    StatusText("不可用", GuardColors.blocked)
                }
            }

            PermissionCenter.Status.GRANTED,
            PermissionCenter.Status.NOT_REQUIRED ->
                StatusText("已授予", GuardColors.granted)

            PermissionCenter.Status.BLOCKED ->
                StatusText("不可用", GuardColors.blocked)

            // 0.4.8：系统查不到的项（自启动）——给「去设置」按钮，点了跳系统页
            PermissionCenter.Status.INFO -> {
                if (action != null) {
                    TextButton(
                        onClick = { onClick(action) },
                        contentPadding = androidx.compose.foundation.layout.PaddingValues(
                            horizontal = 10.dp,
                            vertical = 0.dp
                        )
                    ) {
                        Text(
                            "去设置",
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Medium,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                } else {
                    StatusText("手动确认", MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
}

@Composable
private fun StatusText(text: String, color: Color) {
    Text(
        text,
        fontSize = 14.sp,
        fontWeight = FontWeight.Medium,
        color = color,
        modifier = Modifier.padding(horizontal = 10.dp)
    )
}

/**
 * 采样自检：点一下读一次前台应用。
 *
 * 这是唯一能当场证明「使用情况访问权限真通了」的东西——那个权限是 AppOps 类，
 * 系统页面上打开了、App 里未必真拿到。读到了说明权限通、采样器也能用；
 * 读不到说明权限没到位。纯读，不执行任何命令。
 */
@Composable
private fun SampleProbeCard(app: Application) {
    val context = LocalContext.current
    var result by remember { mutableStateOf<String?>(null) }

    Card(
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(Modifier.weight(1f)) {
                Text(
                    "采样自检",
                    fontSize = 15.sp,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    result ?: "读一次当前前台，验证权限真通了",
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Spacer(Modifier.width(8.dp))
            TextButton(onClick = {
                val s = io.github.luhong166.routineguard.executor.sample.ForegroundSampler.sample(context)
                result = describeSample(context, s)
            }) {
                Text(
                    "读一次",
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.primary
                )
            }
        }
    }
}
