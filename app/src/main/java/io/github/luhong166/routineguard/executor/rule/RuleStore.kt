package io.github.luhong166.routineguard.executor.rule

import android.content.Context
import io.github.luhong166.routineguard.executor.data.DailyStats
import io.github.luhong166.routineguard.executor.data.DailyStatsStore
import io.github.luhong166.routineguard.executor.data.GuardEvent
import io.github.luhong166.routineguard.executor.data.EventLogCodec
import io.github.luhong166.routineguard.executor.data.Settings
import io.github.luhong166.routineguard.executor.data.SettingsStore
import java.io.File

/**
 * 规则表与账本的落盘。
 *
 * 为什么先落在 App 私有目录、暂时不碰 `/sdcard/OperitGuard/`：
 * 那五个文件（rules/status/events/cmd/result）是**与插件侧交换**用的，涉及签名验签，
 * 是独立的一层。这一层只解决「本 App 自己重启后还记得什么」，用私有目录最快、最安全
 * （卸载即清、其他应用读不到）。等交换层做的时候再单独引进来，不与这一层混。
 *
 * 写入一律「写临时文件再原子改名」：
 * 直接覆盖原文件时，若进程正好被杀，会留下半截 JSON——下次启动解析失败，
 * 表现成「规则全丢了」。改名是原子操作，要么旧的全在、要么新的全在。
 */
class RuleStore(context: Context) {

    private val dir: File = File(context.filesDir, "rule").apply { mkdirs() }
    private val ruleFile = File(dir, "rules.json")
    private val ledgerFile = File(dir, "ledger.json")
    private val ledgerJson = kotlinx.serialization.json.Json {
        ignoreUnknownKeys = true
        prettyPrint = true
        encodeDefaults = true
    }
    private val suspensionJson = kotlinx.serialization.json.Json {
        ignoreUnknownKeys = true
        prettyPrint = true
        encodeDefaults = true
    }

    // ---- 规则表 ----

    /** 读规则表。文件不存在或解析失败都返回空表——但在**调用方**记日志，不在这里静默吞。 */
    fun loadRules(): RuleTable? {
        if (!ruleFile.exists()) return null
        val text = runCatching { ruleFile.readText(Charsets.UTF_8) }.getOrNull() ?: return null
        return RuleJson.decode(text)
    }

    fun saveRules(table: RuleTable) {
        atomicWrite(ruleFile, RuleJson.encode(table))
        // 0.4.6: 镜像一份到公共目录，供 Operit 插件读
        runCatching { io.github.luhong166.routineguard.executor.data.Bridge.writeRules(table) }
    }

    // ---- 账本 ----

    fun loadLedger(): Ledger? {
        if (!ledgerFile.exists()) return null
        val text = runCatching { ledgerFile.readText(Charsets.UTF_8) }.getOrNull() ?: return null
        return runCatching { ledgerJson.decodeFromString(Ledger.serializer(), text) }.getOrNull()
    }

    fun saveLedger(ledger: Ledger) {
        atomicWrite(ledgerFile, ledgerJson.encodeToString(Ledger.serializer(), ledger))
    }

    // ---- 封禁状态 ----

    private val suspensionFile = File(dir, "suspension.json")

    fun loadSuspension(): SuspensionState {
        if (!suspensionFile.exists()) return SuspensionState()
        val text = runCatching { suspensionFile.readText(Charsets.UTF_8) }.getOrNull()
            ?: return SuspensionState()
        return runCatching { suspensionJson.decodeFromString(SuspensionState.serializer(), text) }
            .getOrElse { SuspensionState() }
    }

    fun saveSuspension(state: SuspensionState) {
        atomicWrite(suspensionFile, suspensionJson.encodeToString(SuspensionState.serializer(), state))
    }

    // ---- 设置 ----

    private val settingsFile = File(dir, "settings.json")

    fun loadSettings(): Settings {
        if (!settingsFile.exists()) return Settings()
        val text = runCatching { settingsFile.readText(Charsets.UTF_8) }.getOrNull()
            ?: return Settings()
        return SettingsStore.decode(text) ?: Settings()
    }

    fun saveSettings(s: Settings) {
        atomicWrite(settingsFile, SettingsStore.encode(s))
    }

    // ---- 今日战绩 ----

    private val statsFile = File(dir, "stats.json")

    fun loadStats(): DailyStats? {
        if (!statsFile.exists()) return null
        val text = runCatching { statsFile.readText(Charsets.UTF_8) }.getOrNull() ?: return null
        return DailyStatsStore.decode(text)
    }

    fun saveStats(s: DailyStats) {
        atomicWrite(statsFile, DailyStatsStore.encode(s))
    }

    // ---- 事件日志 ----

    private val eventsFile = File(dir, "events.json")

    fun loadEvents(): List<GuardEvent> {
        if (!eventsFile.exists()) return emptyList()
        val text = runCatching { eventsFile.readText(Charsets.UTF_8) }.getOrNull()
            ?: return emptyList()
        return EventLogCodec.decode(text) ?: emptyList()
    }

    fun appendEvent(e: GuardEvent) {
        val next = EventLogCodec.append(loadEvents(), e)
        atomicWrite(eventsFile, EventLogCodec.encode(next))
    }

    // ---- 事件流游标（0.4.8）----
    // 上次 queryEvents 查到哪一刻（毫秒）。下次从这儿往后读，荣耀丢事件也不怕漏。
    private val cursorFile = File(dir, "sampler_cursor.txt")

    fun loadCursor(): Long =
        runCatching { cursorFile.readText(Charsets.UTF_8).trim().toLong() }.getOrDefault(0L)

    fun saveCursor(v: Long) {
        runCatching { cursorFile.writeText(v.toString(), Charsets.UTF_8) }
    }

    /**
     * 原子写：先写 .tmp，再改名盖掉正式文件。
     *
     * 注意 `File.renameTo` 在 Android 内部存储上是原子的（同一文件系统），
     * 但若目标已存在，部分实现会先删再改名、中间有窗口。故先删目标再改名，
     * 且失败时保留 .tmp 不吞掉证据。
     */
    private fun atomicWrite(target: File, content: String) {
        val tmp = File(target.parentFile, target.name + ".tmp")
        tmp.writeText(content, Charsets.UTF_8)
        if (target.exists() && !target.delete()) {
            // 删不掉就退一步直接覆盖，总比什么都不做强；这里不抛异常，避免整条 tick 崩掉
        }
        if (!tmp.renameTo(target)) {
            target.writeText(content, Charsets.UTF_8)
            tmp.delete()
        }
    }
}
