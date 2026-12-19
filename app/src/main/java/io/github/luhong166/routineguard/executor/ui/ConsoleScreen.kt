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
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.luhong166.routineguard.executor.data.GuardEvent
import io.github.luhong166.routineguard.executor.perm.PermissionCenter
import io.github.luhong166.routineguard.executor.rule.BlockKind
import io.github.luhong166.routineguard.executor.rule.LedgerMath
import io.github.luhong166.routineguard.executor.rule.RuleStore
import io.github.luhong166.routineguard.executor.rule.TickEngine

/**
 * 控制台。
 *
 * 六块：监控状态、使用统计时长、应用额度、当前锁定、今日战绩、日志。
 *
 * 这一页是**只读**的——它不提供任何改规则或改设置的入口（那些在规则页与设置页）。
 * 原因：控制台是「看」的地方，放按钮会让人在查问题时误点。
 *
 * 数据全部现读：`TickEngine.peekXxx` 每帧都读盘。看起来浪费，但这些文件只有几 KB，
 * 读一次不到一毫秒；而且它们是别的进程/别的线程在改的（内核每 60 秒写一次），
 * 缓存了就会显示旧值。
 */
@Composable
fun ConsoleScreen(app: Application, refreshTick: Int) {
    val context = LocalContext.current
    val store = remember { RuleStore(app) }
    var ledger by remember { mutableStateOf(TickEngine.peekLedger(app)) }
    var suspension by remember { mutableStateOf(TickEngine.peekSuspension(app)) }
    var stats by remember { mutableStateOf(TickEngine.peekStats(app)) }
    var events by remember { mutableStateOf(store.loadEvents()) }
    var rules by remember { mutableStateOf(store.loadRules()) }
    var settings by remember { mutableStateOf(store.loadSettings()) }
    val perms = remember { PermissionCenter.snapshot(app) }

    // 每次进来（refreshTick 变）重读一遍
    androidx.compose.runtime.LaunchedEffect(refreshTick) {
        ledger = TickEngine.peekLedger(app)
        suspension = TickEngine.peekSuspension(app)
        stats = TickEngine.peekStats(app)
        events = store.loadEvents()
        rules = store.loadRules()
        settings = store.loadSettings()
    }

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
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "控制台",
                    fontSize = 22.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onBackground
                )
                Spacer(Modifier.weight(1f))
                TextButton(onClick = {
                    ledger = TickEngine.peekLedger(app)
                    suspension = TickEngine.peekSuspension(app)
                    stats = TickEngine.peekStats(app)
                    events = store.loadEvents()
                    rules = store.loadRules()
                    settings = store.loadSettings()
                }) { Text("刷新") }
            }

            Spacer(Modifier.height(12.dp))

            // ---- 监控状态 ----
            Card(
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(Modifier.padding(20.dp)) {
                    Text("监控状态", fontSize = 15.sp, fontWeight = FontWeight.Medium)
                    Spacer(Modifier.height(8.dp))
                    val running = TickEngine.lastRound != null
                    StatusLine("内核", if (running) "运行中" else "未启动", running)
                    Spacer(Modifier.height(4.dp))
                    StatusLine("总开关", if (settings.enabled) "开" else "关（暂停管控）", settings.enabled)
                    Spacer(Modifier.height(4.dp))
                    val bridgeErr = io.github.luhong166.routineguard.executor.data.Bridge.lastError
                    val bridgeOk = bridgeErr.isEmpty() &&
                        java.io.File("/sdcard/OperitGuard/status.json").exists()
                    StatusLine(
                        "状态镜像",
                        when {
                            bridgeErr.isNotEmpty() -> "写入失败：$bridgeErr"
                            bridgeOk -> "已写入 /sdcard/OperitGuard/"
                            else -> "还没写（内核未跑，或缺「所有文件访问」权限）"
                        },
                        bridgeOk
                    )
                    Spacer(Modifier.height(4.dp))
                    perms.forEach { p ->
                        val (txt, ok) = when (p.status) {
                            PermissionCenter.Status.GRANTED -> "已授予" to true
                            PermissionCenter.Status.NOT_REQUIRED -> "不需要" to true
                            PermissionCenter.Status.MISSING -> "待授予" to false
                            PermissionCenter.Status.BLOCKED -> "不可用" to false
                            PermissionCenter.Status.INFO -> "去设置里看" to false
                        }
                        StatusLine(p.title, txt, ok)
                    }
                }
            }

            Spacer(Modifier.height(12.dp))

            // ---- 使用统计时长 ----
            Card(
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(Modifier.padding(20.dp)) {
                    Text("今日使用统计", fontSize = 15.sp, fontWeight = FontWeight.Medium)
                    Spacer(Modifier.height(8.dp))
                    val daily = ledger.dailySeconds.entries.sortedByDescending { it.value }
                    if (daily.isEmpty()) {
                        Text("还没有记录", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    } else {
                        daily.take(10).forEach { (pkg, secs) ->
                            Row(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                                Text(
                                    // 直接查 PackageManager 拿应用名。之前用只在打开过
                                    // 选应用弹窗后才有的 map，没开过就显示成「aweme」这种残片。
                                    AppCatalog.labelOf(context, pkg),
                                    fontSize = 13.sp,
                                    modifier = Modifier.weight(1f)
                                )
                                Text(
                                    LedgerMath.humanDuration(secs),
                                    fontSize = 13.sp,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }
            }

            Spacer(Modifier.height(12.dp))

            // ---- 应用额度 ----
            Card(
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(Modifier.padding(20.dp)) {
                    Text("应用额度", fontSize = 15.sp, fontWeight = FontWeight.Medium)
                    Spacer(Modifier.height(8.dp))
                    val limits = rules?.appLimits.orEmpty()
                    if (limits.isEmpty()) {
                        Text("还没有设置限时", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    } else {
                        limits.forEach { r ->
                            val pkg = r.packages.firstOrNull() ?: "—"
                            val used = ledger.dailySeconds[pkg] ?: 0L
                            Row(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                                Text(
                                    AppCatalog.labelOf(context, pkg),
                                    fontSize = 13.sp,
                                    modifier = Modifier.weight(1f)
                                )
                                Text(
                                    "${LedgerMath.humanDuration(used)} / ${LedgerMath.humanDuration(r.dailyMaxSeconds)}",
                                    fontSize = 13.sp,
                                    color = if (used >= r.dailyMaxSeconds) GuardColors.blocked
                                    else MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }
            }

            Spacer(Modifier.height(12.dp))

            // ---- 当前锁定 ----
            Card(
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(Modifier.padding(20.dp)) {
                    Text("当前锁定", fontSize = 15.sp, fontWeight = FontWeight.Medium)
                    Spacer(Modifier.height(8.dp))
                    val list = suspension.items.values.toList()
                    if (list.isEmpty()) {
                        Text("当前没有锁定的应用", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    } else {
                        list.forEach { rec ->
                            Column(Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
                                Row {
                                    Text(
                                        AppCatalog.labelOf(context, rec.pkg),
                                        fontSize = 14.sp,
                                        modifier = Modifier.weight(1f)
                                    )
                                    if (rec.kind == BlockKind.SINGLE) {
                                        Text(
                                            "冷静期 ${LedgerMath.humanDuration(
                                                (rec.earliestReleaseMillis - rec.sinceMillis) / 1000
                                            )}",
                                            fontSize = 12.sp,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                }
                                Text(
                                    rec.reason + " · 自动解封 " +
                                        LedgerMath.formatClock(rec.earliestReleaseMillis),
                                    fontSize = 12.sp,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }
            }

            Spacer(Modifier.height(12.dp))

            // ---- 今日战绩 ----
            Card(
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(Modifier.padding(20.dp)) {
                    Text("今日战绩", fontSize = 15.sp, fontWeight = FontWeight.Medium)
                    Spacer(Modifier.height(8.dp))
                    val curfewOn = rules?.curfew?.let { it.enabled } ?: false
                    StatRow("夜间门禁", if (curfewOn) "已开启" else "未开启")
                    StatRow("已达当日上限的应用", "${stats.blockedPackages.size} 个")
                    StatRow("冷静期拦截", "${stats.cooldownBlocks} 次")
                    StatRow("额度拦截", "${stats.quotaBlocks} 次")
                    StatRow("被外部解锁", "${stats.externalUnlocks} 次")
                    StatRow("APP 内修改次数", "${stats.ruleEdits} 次")
                }
            }

            Spacer(Modifier.height(12.dp))

            // ---- 日志 ----
            Card(
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(Modifier.padding(20.dp)) {
                    Text("日志", fontSize = 15.sp, fontWeight = FontWeight.Medium)
                    Spacer(Modifier.height(8.dp))
                    if (events.isEmpty()) {
                        Text("还没有日志", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    } else {
                        events.takeLast(20).reversed().forEach { e ->
                            val time = remember(e.at) {
                                java.text.SimpleDateFormat("HH:mm", java.util.Locale.getDefault())
                                    .format(java.util.Date(e.at))
                            }
                            Row(Modifier.fillMaxWidth().padding(vertical = 3.dp)) {
                                Text(
                                    time,
                                    fontSize = 11.sp,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.width(44.dp)
                                )
                                Text(
                                    e.text,
                                    fontSize = 12.sp,
                                    color = when (e.kind) {
                                        GuardEvent.Kind.BLOCK, GuardEvent.Kind.EXTERNAL_UNLOCK -> GuardColors.blocked
                                        GuardEvent.Kind.RELEASE -> GuardColors.granted
                                        else -> MaterialTheme.colorScheme.onSurface
                                    }
                                )
                            }
                        }
                    }
                }
            }

            Spacer(Modifier.height(24.dp))
        }
    }
}

@Composable
private fun StatusLine(label: String, value: String, ok: Boolean) {
    Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, fontSize = 13.sp, modifier = Modifier.weight(1f))
        Text(
            value,
            fontSize = 13.sp,
            color = if (ok) GuardColors.granted else GuardColors.blocked
        )
    }
}

@Composable
private fun StatRow(label: String, value: String) {
    Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f))
        Text(value, fontSize = 13.sp, fontWeight = FontWeight.Medium)
    }
}
