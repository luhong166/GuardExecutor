package io.github.luhong166.routineguard.executor.ui

import android.app.Application
import android.content.Context
import android.content.pm.PackageManager
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Divider
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.luhong166.routineguard.executor.exec.ShieldExecutor
import io.github.luhong166.routineguard.executor.shizuku.ShizukuHelper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * 第一版测试页：只做一件事——验证「真能封住一个应用」。
 *
 * 页面顺序按使用者的思路排：先看 Shizuku 通没通 → 拿到权限 → 探活确认身份 →
 * 选一个应用冻结 → 看执行记录。任何一步卡住，下面的记录都会留着原因。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ShieldScreen(app: Application, onBack: (() -> Unit)? = null) {
    val context = LocalContext.current

    var state by remember { mutableStateOf(ShizukuHelper.state()) }
    var version by remember { mutableStateOf(ShizukuHelper.serviceVersion()) }
    var records by remember { mutableStateOf(ShieldExecutor.historySnapshot()) }

    // 选中的应用：包名 + 显示名
    var selectedPkg by remember { mutableStateOf<String?>(null) }
    var selectedLabel by remember { mutableStateOf("") }
    var manualPkg by remember { mutableStateOf("") }

    // 打开页面时先 init 一次（MainActivity 也会调，幂等）
    LaunchedEffect(Unit) {
        ShizukuHelper.init(app)
        state = ShizukuHelper.state()
        version = ShizukuHelper.serviceVersion()
    }

    // 状态观察者：Shizuku 连上/断开、权限结果回来都会触发刷新
    DisposableEffect(Unit) {
        val onChange: () -> Unit = {
            state = ShizukuHelper.state()
            version = ShizukuHelper.serviceVersion()
        }
        ShizukuHelper.observe(onChange)
        val onRecord: (ShieldExecutor.Record) -> Unit = {
            records = ShieldExecutor.historySnapshot()
            state = ShizukuHelper.state()
        }
        ShieldExecutor.observe(onRecord)
        onDispose {
            ShizukuHelper.removeObserver(onChange)
            ShieldExecutor.removeObserver(onRecord)
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            // 避开通知栏与导航栏（背景仍铺满，只是内容不压进去）
            .windowInsetsPadding(WindowInsets.safeDrawing)
            .padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Spacer(Modifier.height(4.dp))

        // 返回引导页
        if (onBack != null) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                TextButton(
                    onClick = onBack,
                    contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 0.dp, vertical = 0.dp)
                ) { Text("← 权限页") }
            }
        }

        StateCard(state, version) {
            // 点击：未运行时提示去开 Shizuku；有权限时探活；没权限时申请
            when {
                state == ShizukuHelper.State.NOT_RUNNING -> Unit
                state == ShizukuHelper.State.NO_PERMISSION -> ShizukuHelper.requestPermission()
                else -> ShieldExecutor.probe()
            }
        }

        ActionRow(
            enabled = state == ShizukuHelper.State.GRANTED,
            onProbe = { ShieldExecutor.probe() },
            onUnsuspendAll = { ShieldExecutor.unsuspendAll() },
            onListSuspended = { ShieldExecutor.listSuspended() },
        )

        ManualInput(
            value = manualPkg,
            onValueChange = { manualPkg = it.trim() },
            enabled = state == ShizukuHelper.State.GRANTED,
            onSuspend = {
                selectedPkg = manualPkg
                selectedLabel = manualPkg
                ShieldExecutor.suspend(manualPkg)
            },
            onUnsuspend = {
                selectedPkg = manualPkg
                selectedLabel = manualPkg
                ShieldExecutor.unsuspend(manualPkg)
            }
        )

        SelectedPanel(
            pkg = selectedPkg,
            label = selectedLabel,
            enabled = state == ShizukuHelper.State.GRANTED,
            onSuspend = { selectedPkg?.let { ShieldExecutor.suspend(it) } },
            onUnsuspend = { selectedPkg?.let { ShieldExecutor.unsuspend(it) } },
            onQuery = { selectedPkg?.let { ShieldExecutor.querySuspended(it) } }
        )

        // 执行记录：最近 50 条，越新越靠上
        Text(
            "执行记录（最近 ${records.size} 条）",
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold
        )
        if (records.isEmpty()) {
            Text("还没有执行过命令", fontSize = 13.sp, color = Color.Gray)
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                items(records.reversed(), key = { it.id }) { rec ->
                    RecordRow(rec)
                }
                item { Spacer(Modifier.height(12.dp)) }
            }
        }
    }
}

@Composable
private fun StateCard(state: ShizukuHelper.State, version: Int, onTap: () -> Unit) {
    val (title, desc, color) = when (state) {
        ShizukuHelper.State.NOT_RUNNING ->
            Triple(
                "Shizuku 未运行",
                "先启动 Shizuku（手机上的 Shizuku App）。启动后这里会自动刷新。",
                Color(0xFFC62828)
            )
        ShizukuHelper.State.NO_PERMISSION ->
            Triple(
                "有 Shizuku，未授权",
                "点这里申请。Shizuku 会弹一个授权框，点「允许」。",
                Color(0xFFEF6C00)
            )
        ShizukuHelper.State.GRANTED ->
            Triple(
                "Shizuku 已连接",
                "服务版本 v$version，本应用已获授权。点这里探一次身份（应看到 uid=2000(shell)）。",
                Color(0xFF2E7D32)
            )
    }
    Card(
        onClick = onTap,
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = color.copy(alpha = 0.10f)),
        shape = RoundedCornerShape(10.dp)
    ) {
        Column(Modifier.padding(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier
                        .size(10.dp)
                        .background(color, RoundedCornerShape(5.dp))
                )
                Spacer(Modifier.width(8.dp))
                Text(title, fontWeight = FontWeight.SemiBold, color = color)
            }
            Spacer(Modifier.height(4.dp))
            Text(desc, fontSize = 13.sp, color = Color.DarkGray)
        }
    }
}

@Composable
private fun ActionRow(
    enabled: Boolean,
    onProbe: () -> Unit,
    onUnsuspendAll: () -> Unit,
    onListSuspended: () -> Unit
) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedButton(onClick = onProbe, enabled = enabled) { Text("探活") }
        OutlinedButton(onClick = onUnsuspendAll, enabled = enabled) { Text("全部解冻") }
        OutlinedButton(onClick = onListSuspended, enabled = enabled) { Text("列出已封") }
    }
}

@Composable
private fun ManualInput(
    value: String,
    onValueChange: (String) -> Unit,
    enabled: Boolean,
    onSuspend: () -> Unit,
    onUnsuspend: () -> Unit
) {
    Column {
        OutlinedTextField(
            value = value,
            onValueChange = onValueChange,
            label = { Text("包名（如 com.ss.android.ugc.aweme）") },
            singleLine = true,
            enabled = enabled,
            modifier = Modifier.fillMaxWidth(),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done)
        )
        Spacer(Modifier.height(6.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(
                onClick = onSuspend,
                enabled = enabled && value.isNotBlank()
            ) { Text("冻结这个") }
            OutlinedButton(
                onClick = onUnsuspend,
                enabled = enabled && value.isNotBlank()
            ) { Text("解冻这个") }
        }
    }
}

@Composable
private fun SelectedPanel(
    pkg: String?,
    label: String,
    enabled: Boolean,
    onSuspend: () -> Unit,
    onUnsuspend: () -> Unit,
    onQuery: () -> Unit
) {
    if (pkg.isNullOrBlank()) return
    Card(shape = RoundedCornerShape(10.dp), modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp)) {
            Text("当前目标", fontSize = 12.sp, color = Color.Gray)
            Text(label.ifBlank { pkg }, fontWeight = FontWeight.SemiBold)
            if (label.isNotBlank() && label != pkg) {
                Text(pkg, fontSize = 12.sp, color = Color.Gray)
            }
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = onSuspend, enabled = enabled) { Text("冻结") }
                OutlinedButton(onClick = onUnsuspend, enabled = enabled) { Text("解冻") }
                TextButton(onClick = onQuery, enabled = enabled) { Text("查状态") }
            }
        }
    }
}

@Composable
private fun RecordRow(rec: ShieldExecutor.Record) {
    val ok = rec.result.ok
    val color = if (ok) Color(0xFF2E7D32) else Color(0xFFC62828)
    val context = LocalContext.current
    Column(
        Modifier
            .fillMaxWidth()
            .background(color.copy(alpha = 0.06f), RoundedCornerShape(8.dp))
            .padding(horizontal = 10.dp, vertical = 6.dp)
    ) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(
                text = "${rec.action}${rec.target?.let { " · $it" } ?: ""}",
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium,
                color = color,
                modifier = Modifier.weight(1f)
            )
            Text(if (ok) "成功" else "失败", fontSize = 13.sp, color = color)
        }
        val detail = buildString {
            if (rec.result.stdout.isNotBlank()) append(rec.result.stdout.trim().take(300))
            if (rec.result.failure != null) {
                if (isNotEmpty()) append('\n')
                append("原因：").append(rec.result.failure)
            }
            if (rec.result.stderr.isNotBlank()) {
                if (isNotEmpty()) append('\n')
                append(rec.result.stderr.trim().take(200))
            }
            if (isEmpty()) append("exit=").append(rec.result.exitCode)
        }
        Spacer(Modifier.height(2.dp))
        // 输出可选择 + 可复制：屏幕识别靠不住（s0 认成 sO、AN00 认成 ANO0）
        SelectionContainer {
            Text(detail, fontSize = 11.sp, color = Color.DarkGray)
        }

        // 复制按钮：整条记录（含完整 stdout，不截断）
        TextButton(
            onClick = {
                val cm = context.getSystemService(android.content.Context.CLIPBOARD_SERVICE)
                        as android.content.ClipboardManager
                cm.setPrimaryClip(android.content.ClipData.newPlainText("guard-record", rec.toText()))
            },
            contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 0.dp, vertical = 0.dp),
            modifier = Modifier.height(26.dp)
        ) {
            Text("复制", fontSize = 11.sp)
        }
    }
}

/** 取已装应用的清单，供以后做规则页选应用用（当前页暂只用手填包名，先把链路跑通）。 */
suspend fun listLauncherApps(context: Context): List<Pair<String, String>> = withContext(Dispatchers.IO) {
    val pm = context.packageManager
    val intent = android.content.Intent(android.content.Intent.ACTION_MAIN)
        .addCategory(android.content.Intent.CATEGORY_LAUNCHER)
    val resolved = pm.queryIntentActivities(intent, PackageManager.MATCH_ALL)
    resolved.map { it.activityInfo.packageName to it.loadLabel(pm).toString() }
        .distinctBy { it.first }
        .sortedBy { it.second }
}
