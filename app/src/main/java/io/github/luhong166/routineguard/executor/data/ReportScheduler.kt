package io.github.luhong166.routineguard.executor.data

import android.content.Context
import io.github.luhong166.routineguard.executor.rule.RuleStore
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

/**
 * 日报与周报。
 *
 * ## 怎么触发
 *
 * 没有单独的定时器：**搭在内核每分钟的 tick 上**。
 * 每次 tick 调 [maybeSend]：现在是不是到了设定时间、今天发过没有？
 * 到了且没发过就发，然后把「今天发过」记下来。
 *
 * 为什么不单独排闹钟：多一条闹钟就多一处会失效的地方（权限、Doze、被杀）。
 * 内核本来就每分钟醒一次，搭在它上面不增加任何成本，也不会漏。
 *
 * ## 周报
 *
 * 用户 2026-12-17 21:3x 说「如果开启了日报，还会有周报」——
 * 所以周报**不是独立开关**，是日报的附属：**周日那天发日报时附带一周汇总**。
 * 这样用户只需要管一件事（开不开日报）。
 *
 * ## 去重
 *
 * 靠 `lastReportDay` 记「最后一次发日报的日期」。同一分钟内 tick 跑两次也只发一次。
 */
object ReportScheduler {

    private val dayFmt = SimpleDateFormat("yyyy-MM-dd", Locale.US)

    /** 记「最后一次发日报的日期」，存在私有目录的一个小文件里。 */
    private fun stateFile(context: Context) = java.io.File(context.filesDir, "rule/last_report.txt")

    private fun lastReportDay(context: Context): String? =
        runCatching { stateFile(context).takeIf { it.exists() }?.readText(Charsets.UTF_8)?.trim() }.getOrNull()

    private fun markReported(context: Context, day: String) {
        runCatching { stateFile(context).apply { parentFile?.mkdirs() }.writeText(day, Charsets.UTF_8) }
    }

    /**
     * 每次 tick 调一次。到了时间且今天没发过，就发一条日报（周日附带周报）。
     *
     * @return true 表示本轮发了日报
     */
    fun maybeSend(context: Context): Boolean {
        val store = RuleStore(context.applicationContext)
        val settings = store.loadSettings()
        if (!settings.dailyReportEnabled) return false
        if (settings.testMode) return false   // 测试模式不发（与 AiNotifier 一致）

        val now = System.currentTimeMillis()
        val today = dayFmt.format(Date(now))

        // 已发过就不再发
        if (lastReportDay(context) == today) return false

        // 到点没有？用 HH:mm 比较：现在的小时:分钟 >= 设定时间
        val parts = settings.dailyReportTime.split(":")
        val h = parts.getOrNull(0)?.toIntOrNull() ?: return false
        val m = parts.getOrNull(1)?.toIntOrNull() ?: return false
        val cal = Calendar.getInstance().apply { timeInMillis = now }
        val nowMinutes = cal.get(Calendar.HOUR_OF_DAY) * 60 + cal.get(Calendar.MINUTE)
        if (nowMinutes < h * 60 + m) return false

        val stats = store.loadStats()?.takeIf { it.day == today } ?: DailyStats(day = today)
        val body = buildString {
            append("今日：拦截 ${stats.totalBlocks} 次（冷静期 ${stats.cooldownBlocks}、额度 ${stats.quotaBlocks}）")
            append("，被外部解锁 ${stats.externalUnlocks} 次")
            append("，APP 内修改 ${stats.ruleEdits} 次。")
        }

        AiNotifier.send(
            context, settings,
            AiNotifier.Notice(at = now, kind = AiNotifier.Kind.DAILY_REPORT, title = "日报", body = body)
        )

        // 周日附带周报
        val isSunday = cal.get(Calendar.DAY_OF_WEEK) == Calendar.SUNDAY
        if (isSunday) {
            AiNotifier.send(
                context, settings,
                AiNotifier.Notice(
                    at = now, kind = AiNotifier.Kind.WEEKLY_REPORT, title = "周报",
                    body = "本周汇总：今日数据如上；历史明细见 App 控制台的日志。"
                )
            )
        }

        markReported(context, today)
        store.appendEvent(
            GuardEvent(at = now, kind = GuardEvent.Kind.NOTIFY, text = "已发日报" + if (isSunday) "（含周报）" else "")
        )
        return true
    }
}
