package io.github.luhong166.routineguard.executor.rule

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * 封禁状态：**自己封了谁、为什么封、什么时候该放。**
 *
 * 这一层是 0.2.0 漏掉的。0.2.0 只写「该封就 suspend」，没有「该放就 unsuspend」，
 * 后果很硬：额度用完那天把抖音冻了，第二天额度重置了它还是冻着——用户点开就是
 * 「应用已暂停」，而且 App 侧没有任何入口能解。这不能留到用户踩上再补。
 *
 * 为什么不把封禁名单塞进 Ledger：
 * 账本是「用了多久」的计量，封禁是「现在某个包的可用性状态」，两者生命周期不同
 * （账本跨日照旧换新、封禁要跨日照旧保留，直到满足解封条件）。混在一起，
 * 跨日换账本那一刻封禁记录就会被一起清掉，等于把「封了没解」的事实抹了。
 *
 * 为什么不把封禁名单塞进 RuleTable：
 * 规则是用户编辑的意图，封禁是系统当前的状态。用户改规则时不该连带改动状态，
 * 状态也不该出现在规则编辑界面里被误改。
 */
@Serializable
data class SuspensionState(
    /** 包名 → 该包的封禁记录 */
    @SerialName("items") val items: Map<String, SuspensionRecord> = emptyMap()
) {
    fun has(pkg: String): Boolean = items.containsKey(pkg)
    fun get(pkg: String): SuspensionRecord? = items[pkg]
    fun plus(rec: SuspensionRecord): SuspensionState = copy(items = items + (rec.pkg to rec))
    fun minus(pkg: String): SuspensionState = copy(items = items - pkg)
    fun packages(): Set<String> = items.keys
}

/**
 * 一条封禁记录。
 *
 * @param kind 封禁类别，决定解封方式（见 [BlockKind]）
 * @param sinceMillis 封禁时刻
 * @param earliestReleaseMillis **最早可能解封的时刻**。到点不等于一定解，
 *   到点后还要按当前规则与账本重判一次（见 [SuspensionMath.shouldRelease]）。
 *   这样设计的理由：规则随时可能被用户改宽，到点就无条件解会与规则冲突。
 * @param streakAtSuspend 封禁时这一轮的连用时长。留着是为了让「单次上限」的解封
 *   判断能说清依据——被封的包不在前台，账本里的 streak 早已归零，不能再拿它判断。
 */
@Serializable
data class SuspensionRecord(
    @SerialName("pkg") val pkg: String,
    @SerialName("ruleId") val ruleId: String,
    @SerialName("ruleLabel") val ruleLabel: String,
    @SerialName("kind") val kind: BlockKind,
    @SerialName("sinceMillis") val sinceMillis: Long,
    @SerialName("earliestReleaseMillis") val earliestReleaseMillis: Long,
    @SerialName("streakAtSuspend") val streakAtSuspend: Long = 0,
    @SerialName("reason") val reason: String = ""
)

/** 封禁类别。存成枚举，序列化用名字，凭据是稳定标识不是序号。 */
@Serializable
enum class BlockKind {
    /** 单次连用超限。冷却一段时间后自动解。 */
    SINGLE,

    /** 当日累计超限。跨日换账本后解，当日不解。 */
    DAILY,

    /** 分组共用额度超限。同 DAILY。 */
    GROUP,

    /** 夜间门禁。过了门禁时段（跨日）后解。 */
    CURFEW
}

/**
 * 解封判定。纯函数，与 [LedgerMath.evaluate] 分开写：
 * 判封看的是「正在前台的那个包」，判解看的是「已经封了的那个包」——
 * 后者不在前台，不能复用前者的入参，必须单独一条路径。
 */
object SuspensionMath {

    /** 单次封禁的最短冷却。再短就失去「放下它歇一会儿」的意义。 */
    private const val MIN_COOLDOWN_SECONDS = 300L

    /** 单次封禁的冷却上限。给太长等于当日封死，与单次规则的语义不符。 */
    private const val MAX_COOLDOWN_SECONDS = 3600L

    /**
     * 单次类封禁的冷却时长：与单次上限 1:1，钳在 [5 分钟, 1 小时]。
     *
     * 为什么 1:1：单次上限的含义是「一次最多能连用多久」，歇同样长才谈得上「歇过」。
     * 若冷却远短于上限（比如 1 分钟），用户滑一下就能接着连用，单次规则等于虚设。
     * 若冷却远长于上限，又变成事实上的当日封禁，越权了。
     */
    fun cooldownSeconds(singleMaxSeconds: Long?): Long {
        val basis = singleMaxSeconds ?: MIN_COOLDOWN_SECONDS
        return basis.coerceIn(MIN_COOLDOWN_SECONDS, MAX_COOLDOWN_SECONDS)
    }

    /** 明天零点（本地时区）的毫秒时间戳。日额度与门禁的解封点都用它。 */
    fun nextMidnightMillis(nowMillis: Long): Long {
        val cal = java.util.Calendar.getInstance().apply { timeInMillis = nowMillis }
        cal.add(java.util.Calendar.DAY_OF_MONTH, 1)
        cal.set(java.util.Calendar.HOUR_OF_DAY, 0)
        cal.set(java.util.Calendar.MINUTE, 0)
        cal.set(java.util.Calendar.SECOND, 0)
        cal.set(java.util.Calendar.MILLISECOND, 0)
        return cal.timeInMillis
    }

    /** 解封判定的结果。带原因，方便界面与日志说清「为什么放/为什么不放」。 */
    sealed class Release {
        /** 可以解封了。 */
        data class Yes(val reason: String) : Release()

        /** 还要继续封着，附理由与最早可解的时刻。 */
        data class No(val reason: String, val untilMillis: Long?) : Release()
    }

    /**
     * 这个被封的包现在该不该放。
     *
     * 判序（逐条都写成显式的，宁可多几行也不合并成一个布尔表达式——
     * 出问题时这里是最需要一眼看懂的地方）：
     *
     * 1. **规则已经不在了**：用户删了规则或关了规则 → 立即解，不能拿一条不存在的规则关着人。
     * 2. **在场模式开着**：用户明确声明「我知道自己在干什么」 → 全部解。
     * 3. **跨日了**：额度类与门禁类的天然解封点 → 解。
     * 4. **未到最早解封时刻**：继续封。
     * 5. **到了最早解封时刻**：按当前规则再判一次，不再该封就解；还该封就继续封着，
     *    并把下一次检查点顺延（避免每分钟都白判一次）。
     */
    fun shouldRelease(
        rec: SuspensionRecord,
        table: RuleTable,
        ledger: Ledger,
        today: String,
        nowMillis: Long
    ): Release {
        val presenceUntil = table.presenceUntilMillis
        if (presenceUntil != null && nowMillis < presenceUntil) {
            return Release.Yes("在场模式中，全部解除")
        }

        if (!ruleStillApplies(rec, table)) {
            return Release.Yes("规则已删除或已停用")
        }

        if (ledger.day != today) {
            return Release.Yes("已跨日，额度与门禁重新开始")
        }

        if (nowMillis < rec.earliestReleaseMillis) {
            return Release.No("冷却中", rec.earliestReleaseMillis)
        }

        // 到点了，按当前规则再判一次。此时该包不在前台，
        // 用 evaluatePackage 而不是 evaluate，避免依赖 ledger.currentPackage。
        val stillBlocked = LedgerMath.evaluatePackage(table, ledger, rec.pkg, nowMillis)
        return if (stillBlocked is Decision.Block) {
            Release.No(stillBlocked.reason, nextCheckpoint(rec.kind, nowMillis))
        } else {
            Release.Yes("已满足解封条件")
        }
    }

    /**
     * 这条记录对应的规则是否还在、还启用。
     *
     * 门禁特殊：它没有独立 id 集合，规则整体在就算在。
     * 若用户把该包从门禁名单里删掉了，那也等于规则不再管它，应立即解。
     * 但门禁记录只在门禁时段才会产生，跨日就解了，故这里只做粗判：
     * 门禁规则存在且该包仍在名单，才算「还在管」。
     */
    private fun ruleStillApplies(rec: SuspensionRecord, table: RuleTable): Boolean = when (rec.kind) {
        BlockKind.SINGLE, BlockKind.DAILY ->
            table.appLimits.any { it.id == rec.ruleId && it.enabled && rec.pkg in it.packages }

        BlockKind.GROUP ->
            table.groups.any { it.id == rec.ruleId && it.enabled && rec.pkg in it.packages }

        BlockKind.CURFEW -> {
            val c = table.curfew
            c != null && c.enabled && rec.pkg in c.packages
        }
    }

    /** 再判一次仍该封时，下一次检查放在何时。日额类直接等明天，省得白跑。 */
    private fun nextCheckpoint(kind: BlockKind, nowMillis: Long): Long = when (kind) {
        BlockKind.SINGLE -> nowMillis + 60_000L
        else -> nextMidnightMillis(nowMillis)
    }
}
