package io.github.luhong166.routineguard.executor.rule

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * 计时账本。**自己记的账，不依赖系统统计。**
 *
 * 为什么不直接用 UsageStats 的 totalTimeInForeground：
 * ① 它按时间窗滑动统计，同一段历史会随查询窗口变化，**不是可靠的累计值**；
 * ② 荣耀会丢事件（日志里实测到 `drop event`），丢一段就少算一段，等于白送时间；
 * ③ 它只告诉你"用了多久"，不告诉你"这一轮连续用了多久"——单次上限判不了。
 *
 * 所以本 App 自己按 tick 累计：
 * - 每次 tick（约每分钟）采一次前台，若还是同一个包，就把距上次 tick 的间隔加进这一轮；
 * - 切到别的包，就把上一轮的连续时长收进账本、这一轮从零开始；
 * - 一天跨零点要清日累计，否则昨天的量会算到今天头上。
 *
 * 只存必要字段：够判定用，剩下的从这些能算出来。存太多反而容易写出不一致的账。
 */
@Serializable
data class Ledger(
    /** 账本对应的日期，形如 2026-12-17。跨日直接换新账本，不做清零操作。 */
    @SerialName("day") val day: String,

    /** 当日各包累计前台秒数 */
    @SerialName("dailySeconds") val dailySeconds: Map<String, Long> = emptyMap(),

    /** 当日各分组累计秒数（组内合计） */
    @SerialName("groupSeconds") val groupSeconds: Map<String, Long> = emptyMap(),

    /** 当前这一轮：正在前台的包，以及这一轮已连续多久（秒） */
    @SerialName("currentPackage") val currentPackage: String? = null,
    @SerialName("currentStreakSeconds") val currentStreakSeconds: Long = 0,

    /** 本轮开始时的时间戳（毫秒），用于"单次上限"与排障对齐 */
    @SerialName("currentSinceMillis") val currentSinceMillis: Long = 0,

    /** 最后一个 tick 的时间戳（毫秒）。两次 tick 的差值就是这次要加的秒数。 */
    @SerialName("lastTickMillis") val lastTickMillis: Long = 0,

    /** 当日午夜门禁积分（分数越低门禁越早）；null 表示今天还没算过 */
    @SerialName("curfewScore") val curfewScore: Int? = null
)

/** 账本的运算。纯函数，不碰 IO、不碰系统，方便日后写测试。 */
object LedgerMath {

    /**
     * 处理一次 tick。
     *
     * @param ledger 旧账本
     * @param today 今天的日期串（YYYY-MM-DD），与账本里的不同则视为跨日、换新账本
     * @param foreground 这次采到的前台包名；null 表示没读到（权限掉了或事件全丢）
     * @param nowMillis 这次 tick 的时间戳
     * @param groupOf 包名 → 它属于哪些分组 id。由规则表现算后传入，账本不认识规则。
     */
    fun onTick(
        ledger: Ledger,
        today: String,
        foreground: String?,
        nowMillis: Long,
        groupOf: (String) -> Set<String>,
        sinceMillis: Long? = null
    ): Ledger {
        // 跨日：直接换新账本。不清零——清零要逐个键删，写错一处就留了脏数据，
        // 换新对象天然干净，也省得处理"昨天没跑完的轮次"。
        if (ledger.day != today) {
            return Ledger(day = today, lastTickMillis = nowMillis)
        }

        // 单价间隔：两次 tick 差多少秒。封顶 10 分钟——
        // 设备休眠、服务被杀、用户手动停过，都可能让间隔变成几个小时；
        // 不设上限会把"睡觉那八小时"算成前台时间，直接把额度吃光。
        val elapsedSeconds = if (ledger.lastTickMillis == 0L) 0L else {
            ((nowMillis - ledger.lastTickMillis) / 1000).coerceIn(0, 600)
        }

        // 没采到前台（权限掉了/事件丢了）：不动累计，只更新时间戳。
        // 宁可少算也不瞎算——少算顶多松一点，瞎算会冤枉用户。
        if (foreground == null) {
            return ledger.copy(lastTickMillis = nowMillis)
        }

        val sameAsBefore = foreground == ledger.currentPackage

        // 0.4.8：切过来时用系统事件里的切换时刻（sinceMillis）当起点，
        // 不再拿本轮 tick 时刻凑——连用时长从真正切进来的那一秒算起，更准。
        // 钳在 [上次 tick, 现在] 之间：切得早的（或旧事件）不会把隔夜时间算进来。
        val floor = if (ledger.lastTickMillis == 0L) nowMillis else ledger.lastTickMillis
        val switchAt = (sinceMillis ?: nowMillis).coerceIn(floor, nowMillis)
        val addedSeconds = if (sameAsBefore) elapsedSeconds
        else ((nowMillis - switchAt) / 1000).coerceIn(0, 600)

        val newStreak = if (sameAsBefore) ledger.currentStreakSeconds + elapsedSeconds else addedSeconds
        val newSince = if (sameAsBefore) ledger.currentSinceMillis else switchAt

        // 这一轮的量累进当日总量：还在本包就加 elapsedSeconds，刚切过来就加
        // 「从切换那一刻到现在的秒数」（addedSeconds，钳过 0～600）。
        val daily = ledger.dailySeconds + (foreground to ((ledger.dailySeconds[foreground] ?: 0L) + addedSeconds))

        val groups = ledger.groupSeconds.toMutableMap().apply {
            groupOf(foreground).forEach { gid ->
                this[gid] = (this[gid] ?: 0L) + addedSeconds
            }
        }

        return ledger.copy(
            dailySeconds = daily,
            groupSeconds = groups,
            currentPackage = foreground,
            currentStreakSeconds = newStreak,
            currentSinceMillis = newSince,
            lastTickMillis = nowMillis
        )
    }

    /**
     * 本 App 自己的判断：这个包今天还能不能用。
     *
     * 判定顺序与优先级：
     * 1. **在场模式**：开着就一律放行，这是用户主动声明的豁免。
     * 2. **单应用 / 分组**：取更严的那条。两者并存时不互相覆盖，谁先到点就按谁算。
     * 3. **夜间门禁**：单独判，与额度无关，两个条件任一超限都封。
     *
     * 为什么不把三类规则合成一个"最严"的统一分数：
     * 它们的"解封"条件不同——额度类等明天清零，门禁类等过了那个点。
     * 合成一个数就说不清"什么时候能再用"，提示语也就写不准。
     */
    fun evaluate(
        table: RuleTable,
        ledger: Ledger,
        nowMillis: Long
    ): Decision {
        // 在场模式：整段直接放行
        val presenceUntil = table.presenceUntilMillis
        if (presenceUntil != null && nowMillis < presenceUntil) {
            return Decision.Allow(reason = "在场模式中，到 ${formatClock(presenceUntil)} 前不计时")
        }

        val current = ledger.currentPackage ?: return Decision.Allow(reason = "当前没有前台应用")
        return evaluatePackage(table, ledger, current, nowMillis, streakSeconds = ledger.currentStreakSeconds)
    }

    /**
     * 判某个包现在该不该封。**不依赖「它是不是前台」。**
     *
     * 为什么要单独开这个入口：解封判定时，被封的包早就不在前台了，
     * 账本里的 `currentPackage` 是别的包、`currentStreakSeconds` 也已归零。
     * 直接复用 [evaluate] 会得出「正在用别的 App → 放行 → 解封」，
     * 那就等于一被封、用户切到桌面就被解，封禁形同虚设。
     *
     * @param streakSeconds 这个包的连用时长。前台判封时传账本里的值（可能为 0，表示刚切进来）；
     *   解封判定时按「它已不在前台」传 0——单次类封禁的冷却已由 `earliestReleaseMillis` 保证。
     */
    fun evaluatePackage(
        table: RuleTable,
        ledger: Ledger,
        pkg: String,
        nowMillis: Long,
        streakSeconds: Long = 0
    ): Decision {
        val presenceUntil = table.presenceUntilMillis
        if (presenceUntil != null && nowMillis < presenceUntil) {
            return Decision.Allow(reason = "在场模式中，到 ${formatClock(presenceUntil)} 前不计时")
        }

        // 单应用限时
        for (rule in table.appLimits) {
            if (!rule.enabled || pkg !in rule.packages) continue

            rule.singleMaxSeconds?.let { max ->
                if (streakSeconds >= max) {
                    return Decision.Block(
                        packageName = pkg,
                        ruleId = rule.id,
                        ruleLabel = rule.label.ifBlank { "单应用限时" },
                        kind = BlockKind.SINGLE,
                        reason = "单次已连用 ${humanDuration(streakSeconds)}，上限 ${humanDuration(max)}",
                        resumeHint = "放下它一段时间，或明天再用"
                    )
                }
            }

            val used = ledger.dailySeconds[pkg] ?: 0L
            if (used >= rule.dailyMaxSeconds) {
                return Decision.Block(
                    packageName = pkg,
                    ruleId = rule.id,
                    ruleLabel = rule.label.ifBlank { "单应用限时" },
                    kind = BlockKind.DAILY,
                    reason = "今天已累计 ${humanDuration(used)}，上限 ${humanDuration(rule.dailyMaxSeconds)}",
                    resumeHint = "明天零点后恢复"
                )
            }
        }

        // 分组共用额度：组内谁用都算在一起
        for (group in table.groups) {
            if (!group.enabled || pkg !in group.packages) continue
            val used = ledger.groupSeconds[group.id] ?: 0L
            if (used >= group.dailyMaxSeconds) {
                return Decision.Block(
                    packageName = pkg,
                    ruleId = group.id,
                    ruleLabel = group.name.ifBlank { "分组额度" },
                    kind = BlockKind.GROUP,
                    reason = "本组今天已共用 ${humanDuration(used)}，上限 ${humanDuration(group.dailyMaxSeconds)}",
                    resumeHint = "明天零点后恢复"
                )
            }
        }

        // 夜间门禁
        val curfew = table.curfew
        if (curfew != null && curfew.enabled && pkg in curfew.packages) {
            val start = curfewStartMillis(curfew, ledger.curfewScore ?: curfew.threshold, nowMillis)
            if (start != null && nowMillis >= start) {
                return Decision.Block(
                    packageName = pkg,
                    ruleId = curfew.id,
                    ruleLabel = "夜间门禁",
                    kind = BlockKind.CURFEW,
                    reason = "已到门禁时间 ${formatClock(start)}",
                    resumeHint = "明早再开"
                )
            }
        }

        return Decision.Allow(reason = null)
    }

    /**
     * 算今天的门禁实际起点。
     *
     * 积分制：分数达到阈值是基准时间，每差一档提前 `penaltyUnitMinutes` 分钟；
     * `escalating` 打开时提前量逐档加大（1 档提前 1 份、2 档提前 1+2 份、3 档 1+2+3 份）。
     *
     * @param score 今天的得分，与 `threshold` 的差值决定提前几档
     * @return 门禁起点的毫秒时间戳；算不出（格式错）返回 null
     */
    fun curfewStartMillis(curfew: CurfewRule, score: Int, nowMillis: Long): Long? {
        val base = parseClockToMillisToday(curfew.baseTime, nowMillis) ?: return null
        // 分数达标或在阈值之上 → 不提前
        val stageCount = (curfew.threshold - score).coerceAtLeast(0)
        if (stageCount == 0) return base

        val units = if (curfew.escalating) {
            // 递增：1+2+…+stageCount
            stageCount * (stageCount + 1) / 2
        } else {
            stageCount
        }
        return base - units.toLong() * curfew.penaltyUnitMinutes * 60_000L
    }

    /** 把 "HH:mm" 解释成"今天的那一时刻"的毫秒时间戳。 */
    fun parseClockToMillisToday(hhmm: String, nowMillis: Long): Long? {
        val parts = hhmm.split(":")
        if (parts.size != 2) return null
        val h = parts[0].toIntOrNull() ?: return null
        val m = parts[1].toIntOrNull() ?: return null
        if (h !in 0..23 || m !in 0..59) return null

        val cal = java.util.Calendar.getInstance().apply { timeInMillis = nowMillis }
        cal.set(java.util.Calendar.HOUR_OF_DAY, h)
        cal.set(java.util.Calendar.MINUTE, m)
        cal.set(java.util.Calendar.SECOND, 0)
        cal.set(java.util.Calendar.MILLISECOND, 0)
        return cal.timeInMillis
    }

    fun formatClock(millis: Long): String {
        val cal = java.util.Calendar.getInstance().apply { timeInMillis = millis }
        return String.format(
            "%02d:%02d",
            cal.get(java.util.Calendar.HOUR_OF_DAY),
            cal.get(java.util.Calendar.MINUTE)
        )
    }

    /** 秒数说成人话。给界面与日志用，不要出现 "3720 秒" 这种。 */
    fun humanDuration(seconds: Long): String = when {
        seconds < 60 -> "${seconds} 秒"
        seconds < 3600 -> "${seconds / 60} 分钟"
        else -> {
            val h = seconds / 3600
            val m = (seconds % 3600) / 60
            if (m == 0L) "${h} 小时" else "${h} 小时 ${m} 分"
        }
    }
}

/** 判定结果。Allow 也要带原因——界面上"为什么没封"用户同样会问。 */
sealed class Decision {
    /** 放行。reason 为 null 表示正常放行、无特殊原因。 */
    data class Allow(val reason: String?) : Decision()

    /**
     * 该封。字段都填满，是为了将来一致地写事件日志与界面提示。
     *
     * `ruleId` 与 `kind` 是给**解封**用的：封了之后要记住「是被哪条规则按什么名义封的」，
     * 才能在规则被删、被改宽、或冷却到点时正确解掉。只存 ruleLabel 不够——
     * 那是给人看的文字，用户改名后就对不上了。
     */
    data class Block(
        val packageName: String,
        val ruleId: String,
        val ruleLabel: String,
        val kind: BlockKind,
        val reason: String,
        val resumeHint: String
    ) : Decision()
}
