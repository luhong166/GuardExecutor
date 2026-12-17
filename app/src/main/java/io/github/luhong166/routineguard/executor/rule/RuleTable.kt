package io.github.luhong166.routineguard.executor.rule

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * 规则表的数据模型。整套管控「该不该封」全靠这份结构。
 *
 * 三类规则，各管各的，可以并存：
 * ① **单应用限时**：某个 App 单次能连用多久、当天累计多久；
 * ② **分组共用额度**：一组 App（比如短视频那几家）共享一个日额度，谁先耗完都算数；
 * ③ **夜间门禁**：过点之后该睡，按积分制阶梯提前锁机。
 *
 * 设计上的几条取舍：
 * - **额度单位统一用秒**，不用分钟。分钟做单位时"1 分钟"这种边界容易在累计时反复取整导致漂移。
 * - **包名一律放集合（Set）**，不用 List。查"这个包受不管"是热点操作，每分钟都要跑一遍。
 * - **每条规则带 `id`**，改规则、删规则都靠它定位，不靠下标（下标会随增删变化）。
 * - **分组与单应用不互相覆盖**：同一个包既可以在某条单应用规则里、又在某个分组里，
 *   判定时取更严的那条。这条是刻意的——不然用户建了个分组，之前设的单应用限时就失效了，
 *   那种"我明明设过怎么不管了"最难查。
 */
@Serializable
data class RuleTable(
    /** 规则表版本，未来改结构时用来做迁移 */
    @SerialName("version") val version: Int = 1,

    /** 单应用限时 */
    @SerialName("appLimits") val appLimits: List<AppLimitRule> = emptyList(),

    /** 分组共用额度 */
    @SerialName("groups") val groups: List<GroupRule> = emptyList(),

    /** 夜间门禁 */
    @SerialName("curfew") val curfew: CurfewRule? = null,

    /** 在场模式：开启时不计时、不锁，用于"我知道自己在干什么"的临时豁免 */
    @SerialName("presenceUntilMillis") val presenceUntilMillis: Long? = null,

    /** 规则表最后修改时间，用于与插件侧对账 */
    @SerialName("updatedAtMillis") val updatedAtMillis: Long = 0
)

/** 单应用限时规则：某个 App 单次与当天的上限。 */
@Serializable
data class AppLimitRule(
    /** 稳定 id，增删改靠它定位 */
    @SerialName("id") val id: String,
    /** 受管包名集合 */
    @SerialName("packages") val packages: Set<String>,
    /** 单次上限（秒）；null 表示不限单次 */
    @SerialName("singleMaxSeconds") val singleMaxSeconds: Long? = null,
    /** 当日累计上限（秒） */
    @SerialName("dailyMaxSeconds") val dailyMaxSeconds: Long,
    /** 是否启用 */
    @SerialName("enabled") val enabled: Boolean = true,
    /** 给人看的备注，比如"抖音" */
    @SerialName("label") val label: String = ""
)

/** 分组规则：一组 App 共享一个日额度。 */
@Serializable
data class GroupRule(
    @SerialName("id") val id: String,
    /** 分组名，如"短视频" */
    @SerialName("name") val name: String,
    /** 组内包名集合 */
    @SerialName("packages") val packages: Set<String>,
    /** 组内合计日上限（秒） */
    @SerialName("dailyMaxSeconds") val dailyMaxSeconds: Long,
    @SerialName("enabled") val enabled: Boolean = true
)

/**
 * 夜间门禁规则。
 *
 * 积分制的意思：每天按表现记分，分数越低门禁越早。这里存的是规则本身，
 * 分数不存规则里——分数是每天变的运行状态，属于账本，不属于规则表。
 */
@Serializable
data class CurfewRule(
    @SerialName("id") val id: String = "curfew",
    @SerialName("enabled") val enabled: Boolean = true,
    /** 门禁基准时间，HH:mm，如 "00:00" */
    @SerialName("baseTime") val baseTime: String = "00:00",
    /** 门禁名单：过点后这些包不许用 */
    @SerialName("packages") val packages: Set<String> = emptySet(),
    /** 按时睡觉的缓冲分钟：过了基准时间还能再用多久 */
    @SerialName("bufferMinutes") val bufferMinutes: Int = 10,
    /** 每阶段需要的分数 */
    @SerialName("threshold") val threshold: Int = 3,
    /** 每阶段提前多少分钟 */
    @SerialName("penaltyUnitMinutes") val penaltyUnitMinutes: Int = 30,
    /** 是否递增：每阶段提前量逐级加大 */
    @SerialName("escalating") val escalating: Boolean = true
)

/** JSON 编解码。单例复用，避免每处各建一个。 */
object RuleJson {
    val json = Json {
        // 规则表里字段会随版本增删，忽略未知字段比报错好——否则旧版本读到新版规则直接崩
        ignoreUnknownKeys = true
        prettyPrint = true
        encodeDefaults = true
    }

    fun encode(table: RuleTable): String = json.encodeToString(RuleTable.serializer(), table)

    /** 解析失败返回 null，由调用方决定当作"没有规则"还是保留旧表——不在这里静默兜底。 */
    fun decode(text: String): RuleTable? = runCatching {
        json.decodeFromString(RuleTable.serializer(), text)
    }.getOrNull()
}
