package io.github.luhong166.routineguard.executor.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.luhong166.routineguard.executor.data.FreezeGuard
import io.github.luhong166.routineguard.executor.rule.RuleStore
import io.github.luhong166.routineguard.executor.rule.TickEngine

/**
 * 冻结白名单卡。
 *
 * 用户 2026-12-17 21:3x 点名要的四个（Shizuku 两个包、Operit1、Operit2）强制加入，
 * **界面上只显示这四个**，不显示系统应用——系统应用在判定层自动豁免，但不上界面，
 * 免得用户以为能删、删了出事。
 *
 * 这四个不能删，所以不给删除按钮。用户自加的额外白名单（settings.whitelist）也可以显示，
 * 那一部分给删。
 */
@Composable
fun WhitelistCard(
    app: android.app.Application,
    settings: io.github.luhong166.routineguard.executor.data.Settings,
    onSettingsChange: (io.github.luhong166.routineguard.executor.data.Settings) -> Unit
) {
    var showPicker by remember { mutableStateOf(false) }
    var apps by remember { mutableStateOf<List<AppCatalog.Entry>?>(null) }

    Card(
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(Modifier.padding(20.dp)) {
            Text("冻结白名单", fontSize = 15.sp, fontWeight = FontWeight.Medium)
            Spacer(Modifier.height(4.dp))
            Text(
                "这几个应用永不被封（强制，不能删）。系统应用也自动豁免，不在这里显示。",
                fontSize = 12.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.height(10.dp))

            FreezeGuard.visibleWhitelist().forEach { f ->
                Row(
                    Modifier.fillMaxWidth().padding(vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(f.label, fontSize = 14.sp)
                        // 应用名与包名都写（用户 2026-12-17 21:5x 要求）
                        Text(f.packageName, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text(f.why, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Text("强制", fontSize = 11.sp, color = GuardColors.granted)
                }
            }

            val extra = settings.whitelist.toList()
            if (extra.isNotEmpty()) {
                Spacer(Modifier.height(6.dp))
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                Spacer(Modifier.height(6.dp))
                extra.forEach { pkg ->
                    Row(
                        Modifier.fillMaxWidth().padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(AppCatalog.labelOf(app, pkg), fontSize = 13.sp)
                            Text(pkg, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        TextButton(onClick = {
                            onSettingsChange(settings.copy(whitelist = settings.whitelist - pkg))
                        }) { Text("删", color = GuardColors.blocked) }
                    }
                }
            }

            Spacer(Modifier.height(8.dp))
            OutlinedButton(onClick = {
                if (apps == null) apps = AppCatalog.load(app)
                showPicker = true
            }) { Text("加一个") }
        }
    }

    if (showPicker) {
        AppPickerDialog(
            apps = apps ?: emptyList(),
            onPick = { entry ->
                onSettingsChange(settings.copy(whitelist = settings.whitelist + entry.packageName))
                showPicker = false
            },
            onDismiss = { showPicker = false }
        )
    }
}

/**
 * 「测试单次应用锁定」卡。
 *
 * 用户 2026-12-17 21:3x 说：「规则：测试单次应用锁定（这个功能不止我们测试，也让用户测试）」。
 * 意思是有两个用处：**我们开发时验功能**，**用户装好后自验这个 App 到底管不管用**。
 *
 * 所以它必须**真封**（走真 suspend），不能是个假动画。做法：
 * 选一个应用 → 立刻给它建一条「单次上限 = 10 秒」的临时规则 → 立刻跑一轮判定 →
 * 它马上被封 → 十秒后自动解（冷却 5 分钟？不，测完要立刻能解，所以这里用最短冷却）。
 *
 * 关键：**测完自动删掉这条临时规则**，不能留一堆「测试-xxx」的规则在用户表里。
 */
@Composable
fun TestLockCard(
    app: android.app.Application,
    onDone: () -> Unit
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val store = remember { RuleStore(app) }
    val scope = rememberCoroutineScope()

    var apps by remember { mutableStateOf<List<AppCatalog.Entry>?>(null) }
    var showPicker by remember { mutableStateOf(false) }
    var target by remember { mutableStateOf<AppCatalog.Entry?>(null) }
    var message by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }

    Card(
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(Modifier.padding(20.dp)) {
            Text("测试单次应用锁定", fontSize = 15.sp, fontWeight = FontWeight.Medium)
            Spacer(Modifier.height(4.dp))
            Text(
                "选一个应用立刻封住它，看看这个 APP 到底管不管用。测完自动解封并删掉临时规则。",
                fontSize = 12.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.height(10.dp))

            OutlinedButton(
                onClick = {
                    if (apps == null) apps = AppCatalog.load(app)
                    showPicker = true
                },
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(target?.let { "已选 ${it.label} · 换一个" } ?: "选一个应用")
            }

            Spacer(Modifier.height(8.dp))
            // 「封住它试试」与「解除」并排：用户 2026-12-17 22:1x 要求解除放旁边，
            // 不要放最下面。理由也成立——测完想立刻解，得在同一处找得到，
            // 不能让人往下翻一大段去控制台的封禁名单里点。
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    enabled = target != null && !busy,
                    onClick = {
                        val entry = target ?: return@Button
                        busy = true
                        // 放 IO 线程：封禁要走 shell，主线程上等会卡住界面
                        // （0.4.2 的「只能锁不能解」就是主线程等回调等不到）
                        scope.launch {
                            val ok = withContext(Dispatchers.IO) {
                                runTestLock(app, store, entry.packageName)
                            }
                            message = if (ok) "已封住「${entry.label}」，10 秒后自动解。"
                            else "封禁没成功——看看权限页的 Shizuku 授权是不是没给。"
                            busy = false
                            onDone()
                        }
                    }
                ) { Text("封住它试试") }

                OutlinedButton(
                    enabled = target != null && !busy,
                    onClick = {
                        val entry = target ?: return@OutlinedButton
                        busy = true
                        scope.launch {
                            val ok = withContext(Dispatchers.IO) {
                                TickEngine.forceRelease(app, entry.packageName)
                            }
                            message = if (ok) "已解开「${entry.label}」。"
                            else "没解开——可能是它本来就没被封，或 Shizuku 授权没给。"
                            busy = false
                            onDone()
                        }
                    }
                ) { Text("解除") }
            }

            message?.let {
                Spacer(Modifier.height(8.dp))
                Text(it, fontSize = 12.sp, color = GuardColors.granted)
            }
        }
    }

    if (showPicker) {
        AppPickerDialog(
            apps = apps ?: emptyList(),
            onPick = { entry ->
                target = entry
                showPicker = false
            },
            onDismiss = { showPicker = false }
        )
    }
}

/**
 * 测试锁定：建临时规则 → 跑一轮 → 立即封 → 安排自动解。
 *
 * 为什么走真规则而不是直接调 suspend：
 * 直接调 suspend 就绕过了判定链，测出来「能封」但测不出「规则生效」。
 * 走一遍真判定才说明整条链是通的。
 */
private fun runTestLock(
    app: android.app.Application,
    store: RuleStore,
    pkg: String
): Boolean {
    val now = System.currentTimeMillis()
    val rule = io.github.luhong166.routineguard.executor.rule.AppLimitRule(
        id = "test-lock-$now",
        packages = setOf(pkg),
        singleMaxSeconds = 0L,      // 0 秒 = 一进去就超，保证立刻触发
        dailyMaxSeconds = 0L,
        label = "测试锁定"
    )
    val old = store.loadRules() ?: io.github.luhong166.routineguard.executor.rule.RuleTable()
    val next = old.copy(
        appLimits = old.appLimits + rule,
        updatedAtMillis = now
    )
    store.saveRules(next)

    // 直接执行一次封禁（不等下一分钟）
    val ok = try {
        TickEngine.forceTestLock(app, pkg, rule.id)
    } catch (e: Exception) {
        false
    }

    // 立刻把临时规则删掉：不能让测试规则留在用户表里
    val after = store.loadRules() ?: next
    store.saveRules(after.copy(
        appLimits = after.appLimits.filterNot { it.id == rule.id },
        updatedAtMillis = System.currentTimeMillis()
    ))
    return ok
}


/**
 * 管控总开关（0.4.4 补）。
 * 0.4.3 的提交说明里写了 MasterSwitchCard，但代码里其实没加——
 * 用户装机后「总开关没看到」就是这么来的。
 */
@Composable
fun MasterSwitchCard(
    settings: io.github.luhong166.routineguard.executor.data.Settings,
    onSettingsChange: (io.github.luhong166.routineguard.executor.data.Settings) -> Unit
) {
    Card(
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            Modifier.padding(20.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(Modifier.weight(1f)) {
                Text("管控总开关", fontSize = 15.sp, fontWeight = FontWeight.Medium)
                Spacer(Modifier.height(4.dp))
                Text(
                    if (settings.enabled) "开着：按规则采样、判定、封禁"
                    else "已关：暂停管控（不采样不判定不封禁；已封的仍按原规则解封）",
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Switch(
                checked = settings.enabled,
                onCheckedChange = { on ->
                    onSettingsChange(settings.copy(enabled = on, updatedAtMillis = System.currentTimeMillis()))
                }
            )
        }
    }
}
