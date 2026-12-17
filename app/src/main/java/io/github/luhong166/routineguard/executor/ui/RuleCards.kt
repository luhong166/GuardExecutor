package io.github.luhong166.routineguard.executor.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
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
import io.github.luhong166.routineguard.executor.rule.CurfewRule
import io.github.luhong166.routineguard.executor.rule.GroupRule
import io.github.luhong166.routineguard.executor.rule.LedgerMath
import io.github.luhong166.routineguard.executor.rule.RuleTable

/**
 * 分组规则卡：一组应用共享一个日额度。
 *
 * 为什么分组是必要功能，不是附加功能：
 * 短视频那几家（抖音、快手、小红书…）用户并不真的在意「单看某一家用了多久」，
 * 在意的是「刷视频这件事总共花了多少」。只给单应用限时，用户得挨个设一遍，
 * 而且总量还是管不住——刷完抖音换快手就绕过去了。分组才是管得住的那一层。
 */
@Composable
fun GroupRulesCard(
    rules: RuleTable,
    apps: List<AppCatalog.Entry>,
    nameOf: Map<String, String>,
    onRulesChange: (RuleTable) -> Unit,
    onNeedApps: () -> Unit
) {
    var groupName by remember { mutableStateOf("") }
    var picked by remember { mutableStateOf<List<AppCatalog.Entry>>(emptyList()) }
    var dailyMin by remember { mutableStateOf("") }
    var showPicker by remember { mutableStateOf(false) }

    Card(
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(Modifier.padding(20.dp)) {
            Text("分组共用额度", fontSize = 15.sp, fontWeight = FontWeight.Medium)
            Spacer(Modifier.height(4.dp))
            Text(
                "一组应用共享一个日上限，刷完一个换另一个也绕不过去",
                fontSize = 12.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.height(12.dp))

            OutlinedTextField(
                value = groupName,
                onValueChange = { groupName = it },
                label = { Text("分组名，如 短视频") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(Modifier.height(8.dp))

            OutlinedButton(
                onClick = { onNeedApps(); showPicker = true },
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    if (picked.isEmpty()) "选应用（可多选）"
                    else "已选 ${picked.size} 个 · 换一批"
                )
            }
            if (picked.isNotEmpty()) {
                Spacer(Modifier.height(4.dp))
                Text(
                    picked.joinToString("、") { it.label },
                    fontSize = 11.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            Spacer(Modifier.height(8.dp))
            OutlinedTextField(
                value = dailyMin,
                onValueChange = { dailyMin = it.filter { c -> c.isDigit() } },
                label = { Text("本组当日上限（分钟）") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(Modifier.height(10.dp))
            Button(
                enabled = picked.isNotEmpty() && dailyMin.toLongOrNull()?.let { it > 0 } == true,
                onClick = {
                    val g = GroupRule(
                        id = "group-" + System.currentTimeMillis(),
                        name = groupName.ifBlank { picked.joinToString("、") { it.label }.take(12) },
                        packages = picked.map { it.packageName }.toSet(),
                        dailyMaxSeconds = (dailyMin.toLongOrNull() ?: 0L) * 60
                    )
                    onRulesChange(
                        rules.copy(
                            groups = rules.groups + g,
                            updatedAtMillis = System.currentTimeMillis()
                        )
                    )
                    groupName = ""; picked = emptyList(); dailyMin = ""
                }
            ) { Text("加进去") }
        }

        if (rules.groups.isNotEmpty()) {
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            rules.groups.forEachIndexed { i, g ->
                Row(
                    Modifier.padding(horizontal = 20.dp, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(g.name, fontSize = 14.sp)
                        Text(
                            "${g.packages.size} 个应用 · 当日共 ${LedgerMath.humanDuration(g.dailyMaxSeconds)}",
                            fontSize = 12.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        // 应用名 + 包名都写（用户 2026-12-17 21:5x 要求）
                        val pkgs = g.packages.toList()
                        Text(
                            pkgs.joinToString("、") { p ->
                                "${nameOf[p] ?: p}（$p）"
                            },
                            fontSize = 11.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    TextButton(onClick = {
                        onRulesChange(
                            rules.copy(
                                groups = rules.groups.filterNot { it.id == g.id },
                                updatedAtMillis = System.currentTimeMillis()
                            )
                        )
                    }) { Text("删", color = GuardColors.blocked) }
                }
                if (i != rules.groups.lastIndex) {
                    HorizontalDivider(
                        color = MaterialTheme.colorScheme.outlineVariant,
                        modifier = Modifier.padding(horizontal = 20.dp)
                    )
                }
            }
        }
    }

    if (showPicker) {
        AppPickerDialog(
            apps = apps,
            multiSelect = true,
            initialSelected = picked.map { it.packageName }.toSet(),
            onPickMany = { list -> picked = list; showPicker = false },
            onDismiss = { showPicker = false }
        )
    }
}

/**
 * 夜间门禁卡。
 *
 * 界面上刻意**只暴露两个真正需要用户决定的量**：几点该睡（`baseTime`）、
 * 谁在门禁名单里。阈值、每档提前多少分钟、是否递增这些留着模型里的默认值，
 * 不给界面。理由：用户想的是「我几点要睡」，不是「我要设一个三档递增的积分制」。
 * 把机制摊到界面上，用户反而不知道该填什么。等真需要可调时再开。
 */
@Composable
fun CurfewCard(
    rules: RuleTable,
    apps: List<AppCatalog.Entry>,
    nameOf: Map<String, String>,
    onRulesChange: (RuleTable) -> Unit,
    onNeedApps: () -> Unit
) {
    val curfew = rules.curfew
    var showPicker by remember { mutableStateOf(false) }
    var editingTime by remember(curfew?.baseTime) { mutableStateOf(curfew?.baseTime ?: "23:30") }

    Card(
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(Modifier.padding(20.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("夜间门禁", fontSize = 15.sp, fontWeight = FontWeight.Medium)
                    Text(
                        "到点后名单里的应用一律封住，第二天自动解",
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Switch(
                    checked = curfew?.enabled == true,
                    onCheckedChange = { on ->
                        val base = curfew ?: CurfewRule()
                        onRulesChange(
                            rules.copy(
                                curfew = base.copy(enabled = on),
                                updatedAtMillis = System.currentTimeMillis()
                            )
                        )
                    }
                )
            }

            if (curfew != null && curfew.enabled) {
                Spacer(Modifier.height(12.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = editingTime,
                        onValueChange = { v ->
                            // 只允许输入数字与冒号，避免一堆无法解析的串进到规则里
                            editingTime = v.filter { it.isDigit() || it == ':' }.take(5)
                        },
                        label = { Text("几点开始封 (HH:mm)") },
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                    Button(onClick = {
                        if (LedgerMath.parseClockToMillisToday(editingTime, System.currentTimeMillis()) != null) {
                            onRulesChange(
                                rules.copy(
                                    curfew = curfew.copy(baseTime = editingTime),
                                    updatedAtMillis = System.currentTimeMillis()
                                )
                            )
                        }
                    }) { Text("改") }
                }
                if (LedgerMath.parseClockToMillisToday(editingTime, System.currentTimeMillis()) == null) {
                    Spacer(Modifier.height(4.dp))
                    Text("时间格式要写成 HH:mm，如 23:30", fontSize = 11.sp, color = GuardColors.blocked)
                }

                Spacer(Modifier.height(10.dp))
                OutlinedButton(
                    onClick = { onNeedApps(); showPicker = true },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        if (curfew.packages.isEmpty()) "选门禁名单"
                        else "门禁名单 ${curfew.packages.size} 个 · 改"
                    )
                }
                if (curfew.packages.isNotEmpty()) {
                    Spacer(Modifier.height(4.dp))
                    Text(
                        curfew.packages.joinToString("、") { p ->
                            "${nameOf[p] ?: p}（$p）"
                        },
                        fontSize = 11.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }

    if (showPicker) {
        AppPickerDialog(
            apps = apps,
            multiSelect = true,
            initialSelected = curfew?.packages ?: emptySet(),
            onPickMany = { list ->
                val base = curfew ?: CurfewRule(enabled = true)
                onRulesChange(
                    rules.copy(
                        curfew = base.copy(packages = list.map { it.packageName }.toSet()),
                        updatedAtMillis = System.currentTimeMillis()
                    )
                )
                showPicker = false
            },
            onDismiss = { showPicker = false }
        )
    }
}

/**
 * 在场模式卡：临时豁免。
 *
 * 这是**必须有的**，不是讨巧功能：没有它，用户想「今天我自己说了算」时只能卸载 App。
 * 有它就能开一段时间的豁免，到点自动恢复管控。到期时间点由用户选，不给无限期——
 * 无限期豁免等于没有管控，那这个 App 就没意义了。
 */
@Composable
fun PresenceCard(
    rules: RuleTable,
    onRulesChange: (RuleTable) -> Unit
) {
    val until = rules.presenceUntilMillis
    val now = System.currentTimeMillis()
    val active = until != null && now < until

    Card(
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(Modifier.padding(20.dp)) {
            Text("在场模式", fontSize = 15.sp, fontWeight = FontWeight.Medium)
            Spacer(Modifier.height(4.dp))
            if (active) {
                Text(
                    "生效中，到 ${LedgerMath.formatClock(until!!)} 前不计时也不封",
                    fontSize = 12.sp,
                    color = GuardColors.granted
                )
                Spacer(Modifier.height(8.dp))
                OutlinedButton(onClick = {
                    onRulesChange(
                        rules.copy(presenceUntilMillis = null, updatedAtMillis = System.currentTimeMillis())
                    )
                }) { Text("立刻结束豁免") }
            } else {
                Text(
                    "临时不计时、不封，适合你知道自己在干什么的时候",
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(30L, 60L, 120L).forEach { minutes ->
                        OutlinedButton(onClick = {
                            onRulesChange(
                                rules.copy(
                                    presenceUntilMillis = System.currentTimeMillis() + minutes * 60_000L,
                                    updatedAtMillis = System.currentTimeMillis()
                                )
                            )
                        }) { Text("${minutes} 分钟") }
                    }
                }
            }
        }
    }
}
