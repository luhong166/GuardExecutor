package io.github.luhong166.routineguard.executor.data

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * 应用设置。
 *
 * 与 RuleTable 分开存：规则是「管什么」，设置是「怎么管」——
 * 规则表用户会频繁改，设置几乎不动；混在一起每次改规则都要重写整份设置，
 * 而且设置里有管理员这类不该被规则编辑连带碰到的东西。
 *
 * 字段上的几条取舍：
 *
 * ① **管理员可以为空**。空 = 测试模式，不发任何 AI 通知。
 *    用户原话：「可以不设，并写明不设置用于测试」。
 *    这样设计的好处是「设了管理员」本身就是一个明确开关，不用再单独给个总开关。
 *
 * ② **超额、冷静期拦截、外部解锁这三类通知不给开关**（用户 2026-12-17 21:3x 明确）。
 *    理由：设了管理员就意味着不是测试了，这几条就该放心发；
 *    给开关等于让人给自己留一条「通知关掉就不知道」的路。
 *
 * ③ **日报有开关，且开日报才谈周报**（用户同一条里说的）。
 *    周报不是独立开关，是日报的附属：开了日报，到触发时间就发日报，
 *    且当天是周日时附带一周汇总。这样用户只需管一件事。
 */
@Serializable
data class Settings(
    /** 管理员：接收通知的 AI。null 或空串 = 未设置 = 测试模式，不发通知 */
    @SerialName("adminName") val adminName: String = "",

    /** 管理员通道的标识（例如插件 id 或会话 id），可为空 */
    @SerialName("adminChannel") val adminChannel: String = "",

    /** 日报开关 */
    @SerialName("dailyReportEnabled") val dailyReportEnabled: Boolean = false,

    /** 日报触发时间，HH:mm */
    @SerialName("dailyReportTime") val dailyReportTime: String = "22:00",

    /**
     * 冻结白名单：这些包**永不被封**。
     * 用户在 2026-12-17 21:3x 点名要加：Shizuku（两个包都要）、Operit1、Operit2。
     * 系统应用由 [SystemGuard] 在判定时自动豁免，不靠这份名单。
     */
    @SerialName("whitelist") val whitelist: Set<String> = emptySet(),

    /** 是否已看过「声明」页（首次进入引导用，不做强制） */
    @SerialName("declarationSeen") val declarationSeen: Boolean = false,

    /**
     * 管控总开关（0.4.3 新增）。
     * false = 暂停管控：不采样、不记账、不判定、不封禁；已封禁的仍按原规则解封。
     */
    @SerialName("enabled") val enabled: Boolean = true,

    /** 设置最后修改时刻 */
    @SerialName("updatedAtMillis") val updatedAtMillis: Long = 0
) {
    /** 是否处于测试模式（未设管理员） */
    val testMode: Boolean get() = adminName.isBlank()
}

object SettingsStore {
    private val json = Json { ignoreUnknownKeys = true; prettyPrint = true; encodeDefaults = true }

    fun encode(s: Settings): String = json.encodeToString(Settings.serializer(), s)

    fun decode(text: String): Settings? = runCatching {
        json.decodeFromString(Settings.serializer(), text)
    }.getOrNull()
}
