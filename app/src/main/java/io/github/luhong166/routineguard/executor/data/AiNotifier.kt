package io.github.luhong166.routineguard.executor.data

import android.content.Context
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File

/**
 * 给 AI 的通知。
 *
 * ## 怎么送到 AI 手里（这是本文件最要紧的事）
 *
 * 本 App **不联网**（用户明令：声明页要写明无联网）。
 * 那么「通知 AI」就只能走**本地文件**：App 把通知写进一个约定的 JSON 文件，
 * 由 Operit 侧的插件/工作流去读。这与 README 里那条「`/sdcard/OperitGuard/`
 * 五文件交换层」是同一套思路，只是这里先做通知这一块。
 *
 * 为什么不直接调 Operit 的接口：跨应用调私有接口没有稳定契约，
 * 而且那要申请一堆别的权限。落文件是唯一不依赖对方实现细节的路。
 *
 * ## 路径
 *
 * `/sdcard/OperitGuard/notify.json`（追加式数组，最多留最近 [CAP] 条）。
 * 选在公共存储是因为 Operit 的插件（跑在宿主里）读得到私有目录之外的位置；
 * 放 App 私有目录它读不到。
 *
 * ## 什么时候不发
 *
 * `Settings.adminName` 为空 = 测试模式，**一条都不发**（用户 2026-12-17 21:3x 定的：
 * 「不设置用于测试」）。这不是省事，是让人在测试期不被自己的通知淹了。
 *
 * ## 哪些不发开关
 *
 * 超额通知、冷静期拦截通知、被外部解锁通知这三类**不给开关**（用户明确要求）。
 * 设了管理员就意味着不是测试了，这几条就该放心发。
 */
object AiNotifier {

    /** 通知类别。 */
    @Serializable
    enum class Kind {
        /** 某应用超额（单次或当日） */
        QUOTA_EXCEEDED,

        /** 冷静期拦截（单次上限触发） */
        COOLDOWN_BLOCK,

        /** 拦截被外部解锁（App 封了，但有人用别的方式解了） */
        EXTERNAL_UNLOCK,

        /** 日报 */
        DAILY_REPORT,

        /** 周报（周日附带） */
        WEEKLY_REPORT
    }

    @Serializable
    data class Notice(
        @SerialName("at") val at: Long,
        @SerialName("kind") val kind: Kind,
        @SerialName("pkg") val pkg: String? = null,
        @SerialName("title") val title: String = "",
        @SerialName("body") val body: String = ""
    )

    private const val CAP = 100
    private val json = Json { ignoreUnknownKeys = true; prettyPrint = true; encodeDefaults = true }

    /** 通知文件。用公共目录，Operit 插件读得到。 */
    private fun file(context: Context): File {
        val dir = File("/sdcard/OperitGuard")
        if (!dir.exists()) dir.mkdirs()
        return File(dir, "notify.json")
    }

    /**
     * 发一条通知。
     *
     * @return true 已写入；false 未发（测试模式 / 写失败）
     */
    fun send(context: Context, settings: Settings, notice: Notice): Boolean {
        if (settings.testMode) return false
        return try {
            val f = file(context)
            val old = if (f.exists()) {
                runCatching {
                    json.decodeFromString(
                        kotlinx.serialization.builtins.ListSerializer(Notice.serializer()),
                        f.readText(Charsets.UTF_8)
                    )
                }.getOrNull() ?: emptyList()
            } else emptyList()
            val next = (old + notice).takeLast(CAP)
            f.writeText(
                json.encodeToString(
                    kotlinx.serialization.builtins.ListSerializer(Notice.serializer()),
                    next
                ),
                Charsets.UTF_8
            )
            true
        } catch (e: Exception) {
            false
        }
    }

    /** 读回全部通知（给调试与导出用）。 */
    fun readAll(context: Context): List<Notice> = try {
        val f = file(context)
        if (!f.exists()) emptyList()
        else json.decodeFromString(
            kotlinx.serialization.builtins.ListSerializer(Notice.serializer()),
            f.readText(Charsets.UTF_8)
        )
    } catch (e: Exception) {
        emptyList()
    }

    /** 清空通知（设置页的「清空通知」用）。 */
    fun clear(context: Context) {
        runCatching { file(context).delete() }
    }
}
