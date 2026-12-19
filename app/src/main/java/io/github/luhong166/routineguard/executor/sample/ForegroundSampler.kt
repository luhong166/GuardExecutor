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

    /** 一次前台切换（0.4.8）：谁、什么时候。 */
    data class SwitchEvent(val atMillis: Long, val pkg: String)

    /**
     * 增量扫描的结果（0.4.8）。
     *
     * 为什么要有它：以前每次 tick 都去 queryEvents 里找「窗口内最后一条 RESUMED」，
     * 荣耀会丢事件，丢一条就读不到或者读成旧包——表现就是「有时可以有时不行」。
     * 改成从上次游标往后读：丢不了（只要游标往前推），每次只查一小段也便宜。
     */
    data class Scan(
        /** 新发现的切换（时间升序，已去重） */
        val switches: List<SwitchEvent>,
        /** 扫描后的当前前台 */
        val foreground: String?,
        val source: Source,
        /** 当前前台开始的时刻（系统事件里的时间戳） */
        val resumedAtMillis: Long?,
        /** 下次从哪个时刻查起 */
        val cursorMillis: Long
    )

    /**
     * 从 [cursorMillis] 起往后增量扫事件流。
     *
     * - 游标为 0 或太旧（超过 24 小时）：只回溯 24 小时取「最后一条 RESUMED」当基线，
     *   这一段不当作新切换去记日志（否则一装完就刷出一屏旧记录）。
     * - 读到 RESUMED 就更新 lastPkg/lastAt，连续同一个包只算一次切换。
     * - 整段没有 RESUMED（可能刚重启或权限掉了）：退回老的 [sample]。
     */
    fun scanSince(context: Context, cursorMillis: Long): Scan {
        val app = context.applicationContext
        val usm = app.getSystemService(Context.USAGE_STATS_SERVICE) as? UsageStatsManager
            ?: return Scan(emptyList(), null, Source.NONE, null, cursorMillis)
        val now = System.currentTimeMillis()
        val baseline = cursorMillis <= 0L || cursorMillis < now - FULL_WINDOW
        val from = if (baseline) now - FULL_WINDOW else cursorMillis

        val switches = mutableListOf<SwitchEvent>()
        var lastPkg: String? = null
        var lastAt: Long? = null

        runCatching {
            val events = usm.queryEvents(from, now)
            val e = UsageEvents.Event()
            while (events.hasNextEvent()) {
                events.getNextEvent(e)
                when (e.eventType) {
                    UsageEvents.Event.ACTIVITY_RESUMED,
                    @Suppress("DEPRECATION") UsageEvents.Event.MOVE_TO_FOREGROUND -> {
                        val pkg = e.packageName
                        if (!pkg.isNullOrEmpty()) {
                            if (pkg != lastPkg) {
                                if (!baseline) switches += SwitchEvent(e.timeStamp, pkg)
                                lastPkg = pkg
                            }
                            lastAt = e.timeStamp
                        }
                    }
                }
            }
        }

        if (lastPkg != null) {
            return Scan(switches, lastPkg, Source.EVENTS, lastAt, now - 1000L)
        }
        // 这一段一条 RESUMED 都没有：退回老路（也顺手把游标推到 now）
        val s = sample(app)
        return Scan(switches, s.packageName, s.source, s.resumedAtMillis, now - 1000L)
    }

    /** 最近窗口：绝大多数情况下够用，快。 */
    private const val RECENT_WINDOW = 10 * 60 * 1000L

    /** 全窗口：用户在一个应用里待久了，最近窗口里没有 RESUMED 时用它。 */
    private const val FULL_WINDOW = 24 * 60 * 60 * 1000L

    /**
     * 取当前前台应用。
     *
     * 【窗口为什么要开得很大——0.4.1 实测踩过的坑】
     * 原来窗口是「最近 90 秒」。但 `ACTIVITY_RESUMED` 只在**切换那一刻**产生一条，
     * 用户在一个应用里停留超过 90 秒之后，窗口内就**没有任何 RESUMED 事件**了。
     * 这时逻辑会回退到统计快照，而统计快照的 `lastTimeUsed` 语义不可靠
     * （有的 ROM 不更新它），于是取到的是很久以前的一条——表现就是
     * 「不管前台是哪个，通知栏始终显示管控执行器自己」。
     *
     * 所以窗口开到 24 小时：只在 RESUMED 里找最后一条，它天然就是「此刻在前台的那个」。
     * 24 小时是够的——超过 24 小时没切过应用不现实；真那样也还能落到 STATS 兜底。
     *
     * @param context 任意 Context，内部取 ApplicationContext，不持有引用
     */
    fun sample(context: Context, windowMillis: Long = RECENT_WINDOW): Sample {
        val app = context.applicationContext
        val usm = app.getSystemService(Context.USAGE_STATS_SERVICE) as? UsageStatsManager
            ?: return Sample(null, Source.NONE, null, SystemClock.elapsedRealtime())

        val now = System.currentTimeMillis()

        // ---- 主路径：事件流（两级窗口）----
        // 先看最近 10 分钟（绝大多数情况一条事件就够，快）；
        // 没有 RESUMED 就扩到 24 小时（用户在一个应用里待了很久时就是这个情形）。
        // 两级而不是直接 24 小时：24 小时的 queryEvents 可能几万条，每分钟跑一次太浪费。
        runCatching {
            for (window in listOf(windowMillis, FULL_WINDOW)) {
                val events = usm.queryEvents(now - window, now)
                val e = UsageEvents.Event()
                var lastResumedPkg: String? = null
                var lastResumedAt: Long? = null

                while (events.hasNextEvent()) {
                    events.getNextEvent(e)
                    // RESUMED = 该 Activity 成为前台；MOVE_TO_FOREGROUND 是旧常量，一并认
                    when (e.eventType) {
                        UsageEvents.Event.ACTIVITY_RESUMED,
                        @Suppress("DEPRECATION") UsageEvents.Event.MOVE_TO_FOREGROUND -> {
                            lastResumedPkg = e.packageName
                            lastResumedAt = e.timeStamp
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
                if (window == FULL_WINDOW) break   // 已经试到最大窗，别再重复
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
