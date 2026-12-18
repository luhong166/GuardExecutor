package io.github.luhong166.routineguard.executor.ui

import android.app.Application
import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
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
import io.github.luhong166.routineguard.executor.rule.AppLimitRule
import io.github.luhong166.routineguard.executor.rule.BlockKind
import io.github.luhong166.routineguard.executor.rule.Decision
import io.github.luhong166.routineguard.executor.rule.LedgerMath
import io.github.luhong166.routineguard.executor.rule.RuleStore
import io.github.luhong166.routineguard.executor.rule.RuleTable
import io.github.luhong166.routineguard.executor.rule.TickEngine

/**
 * 规则页（试验版）。
 *
 * 这一轮的目标是**让规则引擎能被验证**，不是做成品界面。所以只放：
 * ① 一条单应用限时的快速设置（包名 + 单次分钟 + 当日分钟）；
 * ② 一个「立即跑一轮」按钮，直接调 TickEngine，立刻看到判定结果；
 * ③ 当前账本的当日累计（谁用了多久），人话显示；
 * ④ 已建规则列表。
 *
 * 为什么不在这里做完整表单：完整表单要选应用、建分组、调门禁，那是下一步的事。
 * 现在先把"规则→判定→执行"这条链跑通，能验证才有意义继续做。
 */
@Composable
fun RuleScreen(app: Application, onBack: (() -> Unit)? = null) {
    val context = LocalContext.current
    val store = remember { RuleStore(app) }

    var rules by remember { mutableStateOf(store.loadRules() ?: RuleTable()) }
    var ledger by remember { mutableStateOf(TickEngine.peekLedger(app)) }
    var lastResult by remember { mutableStateOf<TickEngine.Round?>(TickEngine.lastRound) }
    var settings by remember { mutableStateOf(store.loadSettings()) }

    // 已装应用清单：只在需要选应用时加载一次，不每次重组都扫包（那是几十毫秒的 IO）
    var apps by remember { mutableStateOf<List<AppCatalog.Entry>?>(null) }
    var showPicker by remember { mutableStateOf(false) }
    val nameOf = remember(apps) { buildMap { apps?.forEach { put(it.packageName, it.label) } } }

    // 建规则用的小表单。选中应用后会把包名与名称一起填进来。
    var pkg by remember { mutableStateOf("") }
    var pickedLabel by remember { mutableStateOf("") }
    var singleMin by remember { mutableStateOf("") }
    var dailyMin by remember { mutableStateOf("") }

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
                if (onBack != null) {
                    TextButton(onClick = onBack, contentPadding = androidx.compose.foundation.layout.PaddingValues(0.dp)) {
                        Text("← 权限页")
                    }
                }
                Spacer(Modifier.weight(1f))
                Text(
                    "规则",
                    fontSize = 22.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onBackground
                )
            }

            Spacer(Modifier.height(12.dp))

            // ---- 总开关（0.4.4 补：0.4.3 的提交说明写了但代码里没有）----
            MasterSwitchCard(settings = settings) { new ->
                settings = new
                store.saveSettings(new)
            }

            Spacer(Modifier.height(12.dp))

            // ---- 测试单次应用锁定 ----
            // 用户 2026-12-17 21:3x 要的：不止我们验功能，也让用户自己验这个 App 管不管用。
            TestLockCard(app = app) {
                ledger = TickEngine.peekLedger(app)
                lastResult = TickEngine.lastRound
            }

            Spacer(Modifier.height(12.dp))

            // ---- 当前状态 ----
            Card(
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(Modifier.padding(20.dp)) {
                    Text("当前状态", fontSize = 15.sp, fontWeight = FontWeight.Medium)
                    Spacer(Modifier.height(8.dp))
                    Text(
                        "前台：" + (ledger.currentPackage?.let { nameOf[it] ?: it } ?: "—"),
                        fontSize = 13.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        "这一轮已连用：" + LedgerMath.humanDuration(ledger.currentStreakSeconds),
                        fontSize = 13.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        "本包今日累计：" + LedgerMath.humanDuration(
                            ledger.currentPackage?.let { ledger.dailySeconds[it] ?: 0L } ?: 0L
                        ),
                        fontSize = 13.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )

                    lastResult?.let { r ->
                        Spacer(Modifier.height(8.dp))
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                        Spacer(Modifier.height(8.dp))
                        val (txt, col) = when (val d = r.decision) {
                            is Decision.Block -> (describeBlock(d, r.executed) to GuardColors.blocked)
                            is Decision.Allow -> ((d.reason ?: "正常放行") to GuardColors.granted)
                        }
                        Text(txt, fontSize = 13.sp, color = col)
                        r.problem?.let {
                            Spacer(Modifier.height(4.dp))
                            Text("问题：$it", fontSize = 12.sp, color = GuardColors.blocked)
                        }
                        if (r.released.isNotEmpty()) {
                            Spacer(Modifier.height(4.dp))
                            r.released.forEach { s ->
                                Text(
                                    "已解封 ${s.pkg.substringAfterLast('.')} · ${s.reason}",
                                    fontSize = 12.sp,
                                    color = GuardColors.granted
                                )
                            }
                        }
                    }

                    Spacer(Modifier.height(10.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = {
                            TickEngine.tick(context)
                            ledger = TickEngine.peekLedger(app)
                            lastResult = TickEngine.lastRound
                        }) { Text("立即跑一轮") }
                        OutlinedButton(onClick = {
                            ledger = TickEngine.peekLedger(app)
                            lastResult = TickEngine.lastRound
                        }) { Text("刷新") }
                    }
                }
            }

            Spacer(Modifier.height(12.dp))

            // ---- 建规则 ----
            Card(
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(Modifier.padding(20.dp)) {
                    Text("加一条单应用限时", fontSize = 15.sp, fontWeight = FontWeight.Medium)
                    Spacer(Modifier.height(10.dp))
                    // 选应用，不是填包名。手打包名没人记得住，那是把门槛设在用户做不到的地方。
                    OutlinedButton(
                        onClick = {
                            if (apps == null) apps = AppCatalog.load(app)
                            showPicker = true
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            if (pkg.isNotBlank()) (pickedLabel.ifBlank { pkg }) + " · 换一个"
                            else "选应用"
                        )
                    }
                    if (pkg.isNotBlank()) {
                        Spacer(Modifier.height(4.dp))
                        Text(
                            pkg,
                            fontSize = 11.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Spacer(Modifier.height(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(
                            value = singleMin,
                            onValueChange = { singleMin = it.filter { c -> c.isDigit() } },
                            label = { Text("单次(分)") },
                            singleLine = true,
                            modifier = Modifier.weight(1f)
                        )
                        OutlinedTextField(
                            value = dailyMin,
                            onValueChange = { dailyMin = it.filter { c -> c.isDigit() } },
                            label = { Text("当日(分)") },
                            singleLine = true,
                            modifier = Modifier.weight(1f)
                        )
                    }
                    Spacer(Modifier.height(10.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            enabled = pkg.isNotBlank() && dailyMin.isNotBlank(),
                            onClick = {
                                val rule = AppLimitRule(
                                    id = "rule-" + System.currentTimeMillis(),
                                    packages = setOf(pkg),
                                    singleMaxSeconds = singleMin.toLongOrNull()?.times(60),
                                    dailyMaxSeconds = (dailyMin.toLongOrNull() ?: 0L) * 60,
                                    label = pickedLabel.ifBlank { pkg.substringAfterLast('.') }
                                )
                                rules = rules.copy(
                                    appLimits = rules.appLimits + rule,
                                    updatedAtMillis = System.currentTimeMillis()
                                )
                                store.saveRules(rules)
                                TickEngine.recordRuleEdit(app, "新增单应用限时：${pickedLabel.ifBlank { pkg }}")
                                pkg = ""; pickedLabel = ""; singleMin = ""; dailyMin = ""
                            }
                        ) { Text("加进去") }
                        OutlinedButton(onClick = {
                            // 立刻跑一轮，让新规则马上影响判定
                            TickEngine.tick(context)
                            ledger = TickEngine.peekLedger(app)
                            lastResult = TickEngine.lastRound
                        }) { Text("应用并跑一轮") }
                    }
                }
            }

            Spacer(Modifier.height(12.dp))

            // ---- 封禁名单 ----
            // 这一块是应急与透明性的合成：用户被封了某个 App 时，
            // 打开这个页就能看到「封了谁、为什么、什么时候自己会解」，
            // 以及一个手动解开的口子（不到万不得已不该用，但必须有）。
            val suspended = lastResult?.suspendedNow ?: TickEngine.peekSuspension(app).items.values.toList()
            if (suspended.isNotEmpty()) {
                Card(
                    shape = RoundedCornerShape(16.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column {
                        Box(Modifier.padding(20.dp)) {
                            Text("正在封禁", fontSize = 15.sp, fontWeight = FontWeight.Medium)
                        }
                        suspended.forEachIndexed { i, rec ->
                            Row(
                                Modifier.padding(horizontal = 20.dp, vertical = 14.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(Modifier.weight(1f)) {
                                    Text(rec.pkg.substringAfterLast('.'), fontSize = 14.sp)
                                    Text(
                                        rec.reason + " · 自动解封 " +
                                            LedgerMath.formatClock(rec.earliestReleaseMillis) +
                                            (if (rec.kind == BlockKind.SINGLE) "（冷却结束）" else "（跨日后）"),
                                        fontSize = 12.sp,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                    Text(
                                        "若跨日仍未解，下轮会再检查一次",
                                        fontSize = 11.sp,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                TextButton(onClick = {
                                    TickEngine.forceRelease(context, rec.pkg)
                                    lastResult = TickEngine.lastRound
                                    ledger = TickEngine.peekLedger(app)
                                }) { Text("解开", color = GuardColors.blocked) }
                            }
                            if (i != suspended.lastIndex) {
                                HorizontalDivider(
                                    color = MaterialTheme.colorScheme.outlineVariant,
                                    modifier = Modifier.padding(horizontal = 20.dp)
                                )
                            }
                        }
                    }
                }
                Spacer(Modifier.height(12.dp))
            }

            // ---- 冻结白名单 ----
            WhitelistCard(app = app, settings = settings) { new ->
                settings = new.copy(updatedAtMillis = System.currentTimeMillis())
                store.saveSettings(settings)
            }

            Spacer(Modifier.height(12.dp))

            // ---- 分组共用额度 ----
            GroupRulesCard(
                rules = rules,
                apps = apps ?: emptyList(),
                nameOf = nameOf,
                onRulesChange = { new -> rules = new; store.saveRules(new); TickEngine.recordRuleEdit(app, "修改分组规则") },
                onNeedApps = { if (apps == null) apps = AppCatalog.load(app) }
            )

            Spacer(Modifier.height(12.dp))

            // ---- 夜间门禁 ----
            CurfewCard(
                rules = rules,
                apps = apps ?: emptyList(),
                nameOf = nameOf,
                onRulesChange = { new -> rules = new; store.saveRules(new); TickEngine.recordRuleEdit(app, "修改夜间门禁") },
                onNeedApps = { if (apps == null) apps = AppCatalog.load(app) }
            )

            Spacer(Modifier.height(12.dp))

            // ---- 在场模式 ----
            PresenceCard(
                rules = rules,
                onRulesChange = { new -> rules = new; store.saveRules(new); TickEngine.recordRuleEdit(app, "修改在场模式") }
            )

            Spacer(Modifier.height(12.dp))

            // ---- 规则列表 ----
            Card(
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column {
                    if (rules.appLimits.isEmpty()) {
                        Box(Modifier.padding(20.dp)) {
                            Text("还没有规则", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    } else {
                        rules.appLimits.forEachIndexed { i, r ->
                            Row(
                                Modifier.padding(horizontal = 20.dp, vertical = 14.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(Modifier.weight(1f)) {
                                    // 应用名 + 包名一起显示：应用名给人看，包名给排障与核对用。
                                    // 用户 2026-12-17 21:5x 明确要求「都同时写上包名和应用名」。
                                    val pkgs = r.packages.toList()
                                    Text(
                                        pkgs.joinToString("、") { AppCatalog.labelOf(context, it) }
                                            .ifBlank { "—" },
                                        fontSize = 14.sp
                                    )
                                    Text(
                                        pkgs.joinToString("、"),
                                        fontSize = 11.sp,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                    Text(
                                        buildString {
                                            append("单次 ")
                                            append(r.singleMaxSeconds?.let { LedgerMath.humanDuration(it) } ?: "不限")
                                            append(" · 当日 ")
                                            append(LedgerMath.humanDuration(r.dailyMaxSeconds))
                                        },
                                        fontSize = 12.sp,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                TextButton(onClick = {
                                    rules = rules.copy(
                                        appLimits = rules.appLimits.filterNot { it.id == r.id },
                                        updatedAtMillis = System.currentTimeMillis()
                                    )
                                    store.saveRules(rules)
                                    TickEngine.recordRuleEdit(app, "删除单应用限时：${r.label}")
                                }) { Text("删", color = GuardColors.blocked) }
                            }
                            if (i != rules.appLimits.lastIndex) {
                                HorizontalDivider(
                                    color = MaterialTheme.colorScheme.outlineVariant,
                                    modifier = Modifier.padding(horizontal = 20.dp)
                                )
                            }
                        }
                    }
                }
            }

            Spacer(Modifier.height(24.dp))
        }

        // 选应用弹窗。apps 为空时先加载一次，之后复用同一份清单——
        // 每开一次都重扫会卡，且清单在一次会话里几乎不会变。
        if (showPicker) {
            AppPickerDialog(
                apps = apps ?: emptyList(),
                onPick = { entry ->
                    pkg = entry.packageName
                    pickedLabel = entry.label
                    showPicker = false
                },
                onDismiss = { showPicker = false }
            )
        }
    }
}

private fun describeBlock(d: Decision.Block, executed: Boolean): String = buildString {
    append("该封 · ")
    append(d.ruleLabel)
    append(" · ")
    append(d.reason)
    append(if (executed) "（已封禁）" else "（未执行）")
}
