package io.github.luhong166.routineguard.executor.sample

import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Context
import android.os.SystemClock

/**
 * 前台应用采样。整套管控的「眼睛」。
 *
 * 为什么不用 ActivityManager.getRunningTasks：Android 5 起就对第三方封了，
 * 拿到的只有自己。UsageStats 是唯一还开着的正式通道，代价是需要「使用情况访问权限」。
 *
 * 采法有两条路，各有毛病，这里都留着：
 * ① **事件流（queryEvents）**——精确到毫秒，能看出「几点几分切换到谁」。缺点是只覆盖
 *    一个时间窗，跨窗口要自己续，且部分 ROM（含荣耀）对事件有丢弃（实测日志里有 drop event）。
 * ② **统计快照（queryUsageStats）**——给的是「某段时间内谁在前台多久」，没有精确时刻。
 *    优点是稳，不受事件丢失影响。
 *
 * 判定「此刻前台是谁」用事件流更准，所以主路径走 ①；拿不到时退回 ②。
 */
object ForegroundSampler {

    /** 一次采样结果。resumed 是「刚切到前台的那个」，不要与「此刻在前台」混淆。 */
    data class Sample(
        /** 此刻在最前台的包名；查不到为 null（例如停留在桌面，桌面本身也是包名，会返回） */
        val packageName: String?,
        /** 这次是哪个来源给出的：EVENTS / STATS / NONE，排障时有用 */
        val source: Source,
        /** 事件流里最后一条 RESUME 的时刻（毫秒时间戳），无则 null */
        val resumedAtMillis: Long?,
        /** 采样发起时刻，用于对齐日志 */
        val sampledAtMillis: Long
    )

    enum class Source { EVENTS, STATS, NONE }

    /**
     * 取当前前台应用。
     *
     * 时间窗取「最近 90 秒」而不是只看最后一瞬：切换到桌面、切回、通知栏下拉这些动作
     * 都会产生短暂的空窗，窗口太窄会取不到。90 秒足够覆盖，又不至于把上一轮的事捞进来。
     *
     * @param context 任意 Context，内部取 ApplicationContext，不持有引用
     */
    fun sample(context: Context, windowMillis: Long = 90_000L): Sample {
        val app = context.applicationContext
        val usm = app.getSystemService(Context.USAGE_STATS_SERVICE) as? UsageStatsManager
            ?: return Sample(null, Source.NONE, null, SystemClock.elapsedRealtime())

        val now = System.currentTimeMillis()

        // ---- 主路径：事件流 ----
        runCatching {
            val events = usm.queryEvents(now - windowMillis, now)
            val e = UsageEvents.Event()
            var lastResumedPkg: String? = null
            var lastResumedAt: Long? = null
            var lastAnyPkg: String? = null

            while (events.hasNextEvent()) {
                events.getNextEvent(e)
                // RESUMED = 该 Activity 成为前台；MOVE_TO_FOREGROUND 是旧常量，一并认
                when (e.eventType) {
                    UsageEvents.Event.ACTIVITY_RESUMED,
                    @Suppress("DEPRECATION") UsageEvents.Event.MOVE_TO_FOREGROUND -> {
                        lastResumedPkg = e.packageName
                        lastResumedAt = e.timeStamp
                        lastAnyPkg = e.packageName
                    }
                    UsageEvents.Event.ACTIVITY_PAUSED,
                    @Suppress("DEPRECATION") UsageEvents.Event.MOVE_TO_BACKGROUND -> {
                        // 只记录，不用它清 lastResumed：切到桌面时上一个 App 会 PAUSED，
                        // 但桌面自己也有一条 RESUMED，顺序上桌面在后，故以最后一条 RESUMED 为准
                    }
                }
            }

            if (lastResumedPkg != null) {
                return Sample(lastResumedPkg, Source.EVENTS, lastResumedAt, SystemClock.elapsedRealtime())
            }
            // 事件流一条都没有，落到统计快照
        }

        // ---- 备用路径：统计快照 ----
        runCatching {
            val stats = usm.queryUsageStats(
                UsageStatsManager.INTERVAL_BEST,
                now - windowMillis,
                now
            )
            // 取 lastTimeUsed 最大的那个：它最近一次进前台
            val top = stats?.maxByOrNull { it.lastTimeUsed }
            if (top != null && top.lastTimeUsed > 0) {
                return Sample(top.packageName, Source.STATS, top.lastTimeUsed, SystemClock.elapsedRealtime())
            }
        }

        return Sample(null, Source.NONE, null, SystemClock.elapsedRealtime())
    }

    /**
     * 取「最近一段时间内每个应用在前台待了多久」，给计时用另一种视角。
     *
     * 注意：这是 UsageStats 的累计值，会随着时间窗滑动而变化，**不是本 App 自己的账本**。
     * 真正的计时账本由 App 自己按 tick 累加（见后续 TickAccount），这里只作交叉校验与兜底。
     */
    fun foregroundTotals(context: Context, windowMillis: Long): Map<String, Long> {
        val app = context.applicationContext
        val usm = app.getSystemService(Context.USAGE_STATS_SERVICE) as? UsageStatsManager
            ?: return emptyMap()
        val now = System.currentTimeMillis()
        val stats = usm.queryUsageStats(UsageStatsManager.INTERVAL_BEST, now - windowMillis, now)
            ?: return emptyMap()
        return stats.associate { it.packageName to it.totalTimeInForeground }
            .filterValues { it > 0 }
    }
}
