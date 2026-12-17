package io.github.luhong166.routineguard.executor.data

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * 今日战绩：一天之内的几项计数。
 *
 * 为什么单独一份、不并进 Ledger：
 * Ledger 记的是「用了多久」，是判定用的计量；战绩记的是「拦了几次、改了几次」，
 * 是给人看的。两者跨日都要清零，但清零点与用途不同——Ledger 换对象是因为计量要干净，
 * 战绩换对象是因为「今日」这个概念本身变了。分开存，各自演化不牵连。
 *
 * 关于「跨日清零」的实现：照 Ledger 的做法，**跨日直接换新对象**，不逐键清零。
 */
@Serializable
data class DailyStats(
    /** 这份战绩对应的日期 YYYY-MM-DD */
    @SerialName("day") val day: String,

    /** 冷静期（单次上限）触发的拦截次数 */
    @SerialName("cooldownBlocks") val cooldownBlocks: Int = 0,

    /** 日额度 / 分组额度 / 门禁触发的拦截次数 */
    @SerialName("quotaBlocks") val quotaBlocks: Int = 0,

    /** 拦截后被发现「已不在封禁中」且不是本 App 解的次数 —— 即被外部解锁 */
    @SerialName("externalUnlocks") val externalUnlocks: Int = 0,

    /** 用户在 App 内修改规则的次数 */
    @SerialName("ruleEdits") val ruleEdits: Int = 0,

    /** 今日已被封禁过的应用（去重），用于「已达当日限额上限的应用数量」 */
    @SerialName("blockedPackages") val blockedPackages: Set<String> = emptySet()
) {
    val totalBlocks: Int get() = cooldownBlocks + quotaBlocks
}

object DailyStatsStore {
    private val json = Json { ignoreUnknownKeys = true; prettyPrint = true; encodeDefaults = true }

    fun encode(s: DailyStats): String = json.encodeToString(DailyStats.serializer(), s)

    fun decode(text: String): DailyStats? = runCatching {
        json.decodeFromString(DailyStats.serializer(), text)
    }.getOrNull()
}
