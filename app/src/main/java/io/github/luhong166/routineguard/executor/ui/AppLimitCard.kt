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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.luhong166.routineguard.executor.rule.AppLimitRule
import io.github.luhong166.routineguard.executor.rule.LedgerMath
import io.github.luhong166.routineguard.executor.rule.RuleTable

/**
 * 单应用限时卡（0.4.5 新增）。
 *
 * 用户 2026-12-18 22:4x：单个应用的规则原来拆在「建规则」卡（中间）和「规则列表」卡（最底下），
 * 而分组规则的设置与列表都在同一张卡里——「干脆把单个应用的规则和设置单个应用规则的页面也放一起吧」。
 * 所以照 GroupRulesCard 的样子重做：一张卡里上面是表单，下面是已有规则列表。
 */
@Composable
fun AppLimitRulesCard(
    rules: RuleTable,
    apps: List<AppCatalog.Entry>,
    nameOf: Map<String, String>,
    onRulesChange: (RuleTable) -> Unit,
    onNeedApps: () -> Unit
) {
    var pkg by remember { mutableStateOf("") }
    var pickedLabel by remember { mutableStateOf("") }
    var singleMin by remember { mutableStateOf("") }
    var dailyMin by remember { mutableStateOf("") }
    var showPicker by remember { mutableStateOf(false) }

    Card(
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(Modifier.padding(20.dp)) {
            Text("单应用限时", fontSize = 15.sp, fontWeight = FontWeight.Medium)
            Spacer(Modifier.height(4.dp))
            Text(
                "一个应用单次能连用多久、一天最多用多久",
                fontSize = 12.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.height(12.dp))

            OutlinedButton(
                onClick = { onNeedApps(); showPicker = true },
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
                    onRulesChange(
                        rules.copy(
                            appLimits = rules.appLimits + rule,
                            updatedAtMillis = System.currentTimeMillis()
                        )
                    )
                    pkg = ""; pickedLabel = ""; singleMin = ""; dailyMin = ""
                }
            ) { Text("加进去") }
        }

        if (rules.appLimits.isNotEmpty()) {
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            rules.appLimits.forEachIndexed { i, r ->
                Row(
                    Modifier.padding(horizontal = 20.dp, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(Modifier.weight(1f)) {
                        // 应用名 + 包名一起显示（用户 2026-12-17 21:5x 要求）
                        val pkgs = r.packages.toList()
                        Text(
                            pkgs.joinToString("、") { nameOf[it] ?: it }.ifBlank { "—" },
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
                        onRulesChange(
                            rules.copy(
                                appLimits = rules.appLimits.filterNot { it.id == r.id },
                                updatedAtMillis = System.currentTimeMillis()
                            )
                        )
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

    if (showPicker) {
        AppPickerDialog(
            apps = apps,
            onPick = { entry ->
                pkg = entry.packageName
                pickedLabel = entry.label
                showPicker = false
            },
            onDismiss = { showPicker = false }
        )
    }
}
