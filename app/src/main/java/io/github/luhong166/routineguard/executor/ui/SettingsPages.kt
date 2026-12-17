package io.github.luhong166.routineguard.executor.ui

import android.app.Application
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
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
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
import io.github.luhong166.routineguard.executor.BuildConfig
import io.github.luhong166.routineguard.executor.data.AiNotifier
import io.github.luhong166.routineguard.executor.data.Settings
import io.github.luhong166.routineguard.executor.rule.RuleStore
import io.github.luhong166.routineguard.executor.rule.TickEngine
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 发送给 AI 的通知。
 *
 * 两个东西：**管理员**（谁收通知）与**日报**（何时发）。
 *
 * 用户 2026-12-17 21:3x 定了两条：
 * ① 管理员可以不设，不设就是测试模式——写明这一点，别让人不知道不设会怎样；
 * ② 超额通知、冷静期拦截通知、外部解锁通知这三类**不给开关**（设了管理员就发）。
 *    所以这一页里只出现「管理员」与「日报」，不给那三个开关——
 *    给了开关，用户关掉就「不知道」，这条管控就白设了。
 */
@Composable
fun AiNotifySettings(app: Application) {
    val store = remember { RuleStore(app) }
    var settings by remember { mutableStateOf(store.loadSettings()) }

    fun update(new: Settings) {
        settings = new.copy(updatedAtMillis = System.currentTimeMillis())
        store.saveSettings(settings)
    }

    // ---- 管理员 ----
    var adminInput by remember { mutableStateOf(settings.adminName) }
    var channelInput by remember { mutableStateOf(settings.adminChannel) }

    Card(
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(Modifier.padding(20.dp)) {
            Text("管理员", fontSize = 15.sp, fontWeight = FontWeight.Medium)
            Spacer(Modifier.height(4.dp))
            Text(
                "管理这个 APP 的 AI。不设置就是测试模式——不会发任何通知，适合试用期间。",
                fontSize = 12.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.height(10.dp))

            OutlinedTextField(
                value = adminInput,
                onValueChange = { adminInput = it },
                label = { Text("管理员名称，如 汐") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(Modifier.height(8.dp))
            OutlinedTextField(
                value = channelInput,
                onValueChange = { channelInput = it },
                label = { Text("通道标识（可空）") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(Modifier.height(10.dp))

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = {
                    update(settings.copy(adminName = adminInput.trim(), adminChannel = channelInput.trim()))
                }) { Text("保存") }
                OutlinedButton(onClick = {
                    adminInput = ""; channelInput = ""
                    update(settings.copy(adminName = "", adminChannel = ""))
                }) { Text("清空") }
            }

            Spacer(Modifier.height(8.dp))
            Text(
                if (settings.testMode) "当前：测试模式（不发通知）"
                else "当前：已设管理员「${settings.adminName}」，通知会发到 /sdcard/OperitGuard/notify.json",
                fontSize = 12.sp,
                color = if (settings.testMode) MaterialTheme.colorScheme.onSurfaceVariant else GuardColors.granted
            )
        }
    }

    Spacer(Modifier.height(12.dp))

    // ---- 日报 ----
    var timeInput by remember { mutableStateOf(settings.dailyReportTime) }

    Card(
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(Modifier.padding(20.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("日报", fontSize = 15.sp, fontWeight = FontWeight.Medium)
                    Text(
                        "每天这个时间把今天的战绩发给管理员；周日附带一周汇总",
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Switch(
                    checked = settings.dailyReportEnabled,
                    onCheckedChange = { update(settings.copy(dailyReportEnabled = it)) }
                )
            }

            if (settings.dailyReportEnabled) {
                Spacer(Modifier.height(12.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = timeInput,
                        onValueChange = { v -> timeInput = v.filter { it.isDigit() || it == ':' }.take(5) },
                        label = { Text("触发时间 HH:mm") },
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                    Button(onClick = {
                        if (isValidClock(timeInput)) {
                            update(settings.copy(dailyReportTime = timeInput))
                        }
                    }) { Text("改") }
                }
                if (!isValidClock(timeInput)) {
                    Spacer(Modifier.height(4.dp))
                    Text("格式要写成 HH:mm，如 22:00", fontSize = 11.sp, color = GuardColors.blocked)
                }
            }
        }
    }

    Spacer(Modifier.height(12.dp))

    // ---- 说明：哪些通知不给开关 ----
    Card(
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(Modifier.padding(20.dp)) {
            Text("始终发送的通知", fontSize = 13.sp, fontWeight = FontWeight.Medium)
            Spacer(Modifier.height(6.dp))
            Text(
                "设了管理员后，下面三类会一直发，不给关闭开关：\n" +
                    "· 超额通知\n· 冷静期拦截通知\n· 被外部解锁通知",
                fontSize = 12.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                lineHeight = 18.sp
            )
            Spacer(Modifier.height(4.dp))
            Text(
                "理由：设了管理员就不是测试了，这几条该让你知道。",
                fontSize = 11.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

private fun isValidClock(s: String): Boolean {
    val parts = s.split(":")
    if (parts.size != 2) return false
    val h = parts[0].toIntOrNull() ?: return false
    val m = parts[1].toIntOrNull() ?: return false
    return h in 0..23 && m in 0..59
}

/** 数据页：导出设置与统计。 */
@Composable
fun DataSettings(app: Application) {
    val store = remember { RuleStore(app) }

    Card(
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(Modifier.padding(20.dp)) {
            Text("导出", fontSize = 15.sp, fontWeight = FontWeight.Medium)
            Spacer(Modifier.height(4.dp))
            Text(
                "把规则、设置、今日战绩与事件日志写成一份 JSON，存到 /sdcard/OperitGuard/export.json",
                fontSize = 12.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.height(10.dp))
            Button(onClick = { exportAll(app, store) }) { Text("导出到文件") }
            Spacer(Modifier.height(8.dp))
            Text(
                "导出的文件不含任何联网能力；本 App 没有联网权限。",
                fontSize = 11.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

private fun exportAll(app: Application, store: RuleStore) {
    runCatching {
        val dir = java.io.File("/sdcard/OperitGuard")
        if (!dir.exists()) dir.mkdirs()
        val out = java.io.File(dir, "export.json")
        val json = kotlinx.serialization.json.Json { prettyPrint = true; encodeDefaults = true }
        val obj = buildString {
            append("{\n")
            append("\"exportedAt\": ").append(System.currentTimeMillis()).append(",\n")
            append("\"rules\": ").append(json.encodeToString(
                io.github.luhong166.routineguard.executor.rule.RuleTable.serializer(),
                store.loadRules() ?: io.github.luhong166.routineguard.executor.rule.RuleTable()
            )).append(",\n")
            append("\"settings\": ").append(json.encodeToString(
                io.github.luhong166.routineguard.executor.data.Settings.serializer(),
                store.loadSettings()
            )).append(",\n")
            append("\"stats\": ").append(json.encodeToString(
                io.github.luhong166.routineguard.executor.data.DailyStats.serializer(),
                store.loadStats() ?: io.github.luhong166.routineguard.executor.data.DailyStats(
                    day = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())
                )
            )).append(",\n")
            append("\"events\": ").append(
                io.github.luhong166.routineguard.executor.data.EventLogCodec.encode(store.loadEvents())
            ).append("\n")
            append("}\n")
        }
        out.writeText(obj, Charsets.UTF_8)
    }
}

/** 指南页：APP 与插件的介绍。 */
@Composable
fun GuideSettings() {
    Card(
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(Modifier.padding(20.dp)) {
            Text("这个 APP 是什么", fontSize = 15.sp, fontWeight = FontWeight.Medium)
            Spacer(Modifier.height(6.dp))
            Text(
                "管控执行器：按你设的规则，在应用用超时或到了睡觉时间时把它冻结，第二天自动解。" +
                    "它每分钟读一次当前前台是哪个应用，按规则判定，用 Shizuku 的 shell 身份执行冻结。",
                fontSize = 12.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                lineHeight = 18.sp
            )
            Spacer(Modifier.height(12.dp))
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            Spacer(Modifier.height(12.dp))
            Text("四类规则", fontSize = 15.sp, fontWeight = FontWeight.Medium)
            Spacer(Modifier.height(6.dp))
            Text(
                "· 单应用限时：某个应用单次能连用多久、当天累计多久\n" +
                    "· 分组共用额度：一组应用共享一个日上限，刷完一个换另一个也绕不过去\n" +
                    "· 夜间门禁：到点后名单里的应用一律封住，第二天自动解\n" +
                    "· 冻结白名单：这几个应用永不被封（系统应用自动豁免，不显示）",
                fontSize = 12.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                lineHeight = 18.sp
            )
            Spacer(Modifier.height(12.dp))
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            Spacer(Modifier.height(12.dp))
            Text("插件", fontSize = 15.sp, fontWeight = FontWeight.Medium)
            Spacer(Modifier.height(6.dp))
            Text(
                "配套的 Operit 插件是「作息与限时管控」（com.operit.routine_guard）。" +
                    "插件提供面板与 AI 工具，真正的执行在本 APP 里。",
                fontSize = 12.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                lineHeight = 18.sp
            )
        }
    }
}

/** 声明页：人话版与正经版，并写明无联网。 */
@Composable
fun DeclarationSettings() {
    Card(
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(Modifier.padding(20.dp)) {
            Text("人话版", fontSize = 15.sp, fontWeight = FontWeight.Medium)
            Spacer(Modifier.height(6.dp))
            Text(
                "这个 APP 不联网。它不知道你是谁，也不把任何东西传出去。" +
                    "它只做一件事：按你设的规则，把你用超时的应用冻住。" +
                    "数据全在你自己手机里，卸载就没了。",
                fontSize = 12.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                lineHeight = 18.sp
            )
            Spacer(Modifier.height(14.dp))
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            Spacer(Modifier.height(14.dp))
            Text("正经版", fontSize = 15.sp, fontWeight = FontWeight.Medium)
            Spacer(Modifier.height(6.dp))
            Text(
                "本应用不申请 INTERNET 权限，无任何网络访问能力。\n" +
                    "所有规则、计时账本、战绩与事件日志均存于应用私有目录（/data/data/" +
                    "io.github.luhong166.routineguard.executor/files/），" +
                    "以及 /sdcard/OperitGuard/ 下的交换文件。\n" +
                    "应用使用 Android 的 UsageStats 接口采样前台包名，仅在本地用于判定。\n" +
                    "应用通过 Shizuku 授权以 shell 身份执行 pm suspend/unsuspend，不收集、不上传任何数据。\n" +
                    "卸载应用将清除其私有目录下的全部数据。",
                fontSize = 12.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                lineHeight = 18.sp
            )
        }
    }
}

/** 关于页。 */
@Composable
fun AboutSettings() {
    Card(
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(Modifier.padding(20.dp)) {
            Text("管控执行器", fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(4.dp))
            Text("版本 ${BuildConfig.VERSION_NAME}", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(12.dp))
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            Spacer(Modifier.height(12.dp))
            Text(
                "https://github.com/luhong166/GuardExecutor",
                fontSize = 13.sp,
                color = MaterialTheme.colorScheme.primary
            )
            Spacer(Modifier.height(10.dp))
            Text(
                "更新检查：本 APP 不联网，无法自行检查更新。请到上面的仓库看最新版本。",
                fontSize = 12.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}
