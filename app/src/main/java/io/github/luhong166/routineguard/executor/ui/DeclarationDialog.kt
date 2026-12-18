package io.github.luhong166.routineguard.executor.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties

/**
 * 使用前声明弹窗（0.4.4 补）。
 * 0.4.3 的提交说明里写了 DeclarationDialog，代码里没有——所以装机后「声明没弹」。
 *
 * 每次进入 App 都弹；勾「不再显示」并点确认才写 declarationSeen。
 * 正文用人话版五条 + 无联网说明；完整正经版仍在 设置 → 声明。
 */
@Composable
fun DeclarationDialog(
    onDismiss: () -> Unit,
    onDontShowAgain: () -> Unit
) {
    var dontShow by remember { mutableStateOf(false) }
    Dialog(
        onDismissRequest = { /* 必须点按钮，不点外面关 */ },
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth(0.92f)
                .background(MaterialTheme.colorScheme.surface, RoundedCornerShape(16.dp))
                .padding(20.dp)
        ) {
            Text("使用前请先看这份声明", fontSize = 17.sp, fontWeight = FontWeight.Medium)
            Spacer(Modifier.height(10.dp))
            Column(Modifier.heightIn(max = 340.dp).verticalScroll(rememberScrollState())) {
                Text(
                    "1. 本软件是个人设备管理工具，仅限设备所有者本人使用。因滥用、误操作造成的后果，由使用者自行承担。\n" +
                    "2. 请从官方渠道获取安装包。非官方渠道的副本可能被人改动过，此类版本与开发者无关。\n" +
                    "3. 本软件无广告、无收费、不上传任何数据。所有设置与记录只保存在您的设备本地；卸载或清除应用数据即可删除。\n" +
                    "4. 为实现不同等级的功能，本软件需获取相关权限（使用情况访问、通知、电池优化白名单、精确闹钟；更精细的管控需要 Shizuku）。权限只在本机使用，不用于采集或外传任何信息。\n" +
                    "5. 使用中出现系统异常、误操作锁死或数据异常，可在【关于】页面获取联系方式并反馈。",
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    lineHeight = 19.sp
                )
                Spacer(Modifier.height(10.dp))
                Text(
                    "【无联网说明】本应用未申请 INTERNET 权限，不具备任何网络访问能力。所有数据均在设备本地，不联网、不采集、不上传。",
                    fontSize = 12.sp,
                    color = GuardColors.granted,
                    lineHeight = 18.sp
                )
            }
            Spacer(Modifier.height(10.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Checkbox(checked = dontShow, onCheckedChange = { dontShow = it })
                Text("不再显示", fontSize = 13.sp)
            }
            Spacer(Modifier.height(8.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                Button(onClick = { if (dontShow) onDontShowAgain() else onDismiss() }) {
                    Text("我已知悉")
                }
            }
        }
    }
}
