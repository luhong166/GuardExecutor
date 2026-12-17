package io.github.luhong166.routineguard.executor.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties

/**
 * 选应用弹窗。
 *
 * 用 `Dialog` 而不是 `ModalBottomSheet`：`ModalBottomSheet` 在 Compose 里要配
 * `ExperimentalMaterial3Api`，且和软键盘的联动在各家 ROM 上表现不一（荣耀上出现过
 * 键盘弹出把列表顶出屏幕）。`Dialog` 更稳，搜索框在顶部、列表可滚，窄屏也不别扭。
 *
 * 两种用法同一份实现：
 * - 单选：`multiSelect = false`，点一下即回填并关闭；
 * - 多选：`multiSelect = true`，点击切换勾选，底部「确定」才回填。
 *   分组规则要一次选几个应用，单选实现无法复用，故做成同一套，不写两遍列表逻辑。
 *
 * @param apps 候选清单，由调用方一次加载好传进来（不要在这里每次重组都重新扫一遍包，
 *   那会卡——扫清单是几十毫秒级的 IO）。
 * @param initialSelected 多选模式下的初始已选集合。
 * @param onPick 单选：选中回调。多选模式下不会被调用。
 * @param onPickMany 多选：确定回调。
 * @param onDismiss 关闭。
 */
@Composable
fun AppPickerDialog(
    apps: List<AppCatalog.Entry>,
    onPick: (AppCatalog.Entry) -> Unit = {},
    onDismiss: () -> Unit,
    multiSelect: Boolean = false,
    initialSelected: Set<String> = emptySet(),
    onPickMany: (List<AppCatalog.Entry>) -> Unit = {}
) {
    var query by remember { mutableStateOf("") }
    var selected by remember(multiSelect) { mutableStateOf(initialSelected) }

    // 搜索同时匹配应用名与包名：用户可能只记得拼音名，也可能贴了包名过来。
    val filtered = remember(query, apps) {
        val q = query.trim()
        if (q.isEmpty()) apps
        else apps.filter {
            it.label.contains(q, ignoreCase = true) || it.packageName.contains(q, ignoreCase = true)
        }
    }

    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Column(
            modifier = Modifier
                .fillMaxWidth(0.92f)
                .background(MaterialTheme.colorScheme.surface, RoundedCornerShape(16.dp))
                .padding(vertical = 8.dp)
        ) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    if (multiSelect && selected.isNotEmpty()) "选应用（已选 ${selected.size}）" else "选应用",
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Medium
                )
                Spacer(Modifier.weight(1f))
                TextButton(onClick = onDismiss) { Text("取消") }
            }

            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                label = { Text("搜索应用名或包名") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp)
            )

            Spacer(Modifier.height(8.dp))
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

            if (filtered.isEmpty()) {
                Box(Modifier.fillMaxWidth().heightIn(min = 120.dp), contentAlignment = Alignment.Center) {
                    Text(
                        if (apps.isEmpty()) "读不到应用清单" else "没找到匹配的应用",
                        fontSize = 13.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            } else {
                LazyColumn(Modifier.fillMaxWidth().heightIn(max = 420.dp)) {
                    items(filtered, key = { it.packageName }) { entry ->
                        val checked = entry.packageName in selected
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .clickable {
                                    if (multiSelect) {
                                        selected = if (checked) selected - entry.packageName
                                        else selected + entry.packageName
                                    } else {
                                        onPick(entry)
                                    }
                                }
                                .padding(horizontal = 20.dp, vertical = 14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            if (multiSelect) {
                                // 自绘一个方框，不引 Material 的 Checkbox——
                                // 只为这一处引一个控件没必要，且勾选态配色还要跟主题对齐。
                                Box(
                                    Modifier
                                        .size(18.dp)
                                        .background(
                                            if (checked) MaterialTheme.colorScheme.primary
                                            else Color.Transparent,
                                            RoundedCornerShape(4.dp)
                                        )
                                )
                            }
                            Column(Modifier.weight(1f)) {
                                Text(entry.label, fontSize = 14.sp)
                                Text(
                                    entry.packageName,
                                    fontSize = 11.sp,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            if (entry.isSystem) {
                                Text(
                                    "系统",
                                    fontSize = 10.sp,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }
            }

            if (multiSelect) {
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Spacer(Modifier.weight(1f))
                    Button(
                        enabled = selected.isNotEmpty(),
                        onClick = {
                            onPickMany(apps.filter { it.packageName in selected })
                        }
                    ) { Text("确定") }
                }
            }
        }
    }
}
