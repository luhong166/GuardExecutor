package io.github.luhong166.routineguard.executor.data

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * 一条事件。控制台的「日志」与「今日战绩」都从它派生。
 *
 * 为什么要有事件日志而不是只看计数：
 * 用户问「为什么刚才那个应用被锁了」时，计数答不了——
 * 需要知道**哪一刻、哪个应用、哪条规则、结果如何**。
 * 计数是给「今日战绩」那几个数字用的，日志是给追问用的，两者互补。
 *
 * 只存最近 N 条（见 [EventLog]），不做归档——这是运行日志，不是审计存档。
 */
@Serializable
data class GuardEvent(
    /** 发生时刻 */
    @SerialName("at") val at: Long,
    /** 类别 */
    @SerialName("kind") val kind: Kind,
    /** 涉及包名，可为空（如规则编辑） */
    @SerialName("pkg") val pkg: String? = null,
    /** 一句话说明 */
    @SerialName("text") val text: String = ""
) {
    @Serializable
    enum class Kind {
        /** 封禁了一个应用 */
        BLOCK,

        /** 解封了一个应用 */
        RELEASE,

        /** 判定该封但执行失败 / 权限缺失 */
        FAIL,

        /** 用户修改了规则 */
        RULE_EDIT,

        /** 检测到外部解锁（被封的包不在封禁中且不是本 App 解的） */
        EXTERNAL_UNLOCK,

        /** 内核启动 / 停止 */
        SERVICE,

        /** 通知发送（日报、拦截通知等） */
        NOTIFY,

        /** 前台切换到另一个应用（0.4.8） */
        SWITCH
    }
}

/** 事件日志的编解码与容量控制。 */
object EventLogCodec {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    /** 最多保留条数。太多会让日志文件无限长大，控制台的日志页也翻不完。 */
    const val CAP = 600

    fun encode(list: List<GuardEvent>): String =
        json.encodeToString(kotlinx.serialization.builtins.ListSerializer(GuardEvent.serializer()), list)

    fun decode(text: String): List<GuardEvent>? = runCatching {
        json.decodeFromString(
            kotlinx.serialization.builtins.ListSerializer(GuardEvent.serializer()),
            text
        )
    }.getOrNull()

    /** 追加并裁剪到 [CAP]。新条目放最后（时间序），超出从头部丢。 */
    fun append(old: List<GuardEvent>, e: GuardEvent): List<GuardEvent> {
        val next = old + e
        return if (next.size > CAP) next.takeLast(CAP) else next
    }
}
