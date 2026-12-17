package io.github.luhong166.routineguard.executor

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/** 精确闹钟每分钟唤醒后触发（骨架版：仅收下，下一步接内核判定） */
class TickAlarmReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        // TODO: 接 RuleEngine 判定
    }
}
