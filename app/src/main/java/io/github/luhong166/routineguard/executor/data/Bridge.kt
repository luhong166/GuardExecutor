package io.github.luhong166.routineguard.executor.data

import android.content.Context
import io.github.luhong166.routineguard.executor.rule.RuleTable
import io.github.luhong166.routineguard.executor.rule.SuspensionState
import io.github.luhong166.routineguard.executor.rule.TickEngine
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 桥接层：把 App 的状态写到 /sdcard/OperitGuard/，供 Operit 插件读（0.4.6 新增）。
 *
 * 只写不读：单一事实来源仍在 App 私有目录，这里只是给插件看的镜像。
 * 文件名固定五个：status.json（心跳+当前状态）、rules.json（规则表镜像）。
 * 另两份（cmd.json / result.json）留给插件下命令，App 侧尚未实现，不在本轮。
 *
 * 为什么放公共目录：插件跑在 Operit 宿主里，读不到 App 私有目录。
 */
object Bridge {

    private const val DIR = "/sdcard/OperitGuard"

    private fun dir(): File = File(DIR).apply { if (!exists()) mkdirs() }

    /** 最近一次写失败的原因；写成功一次就清空。同进程里控制台直接读它。 */
    @Volatile
    var lastError: String = ""
        private set

    private fun write(name: String, text: String) {
        try {
            val target = File(dir(), name)
            val tmp = File(dir(), "$name.tmp")
            tmp.writeText(text, Charsets.UTF_8)
            if (target.exists()) target.delete()
            if (!tmp.renameTo(target)) {
                target.writeText(text, Charsets.UTF_8)
                tmp.delete()
            }
            lastError = ""
        } catch (t: Throwable) {
            // 不再静默吞：0.4.6 就是吞了，才看不出「没生成文件」是权限被拒
            lastError = "${t.javaClass.simpleName}: ${t.message ?: ""}"
        }
    }

    /** 每轮 tick 之后调：写 status.json（含心跳时间戳）。 */
    fun writeStatus(context: Context, round: TickEngine.Round, suspension: SuspensionState) {
        runCatching {
            val settings = io.github.luhong166.routineguard.executor.rule.RuleStore(context.applicationContext).loadSettings()
            val o = JSONObject()
            o.put("at", round.atMillis)
            o.put("heartbeatAt", System.currentTimeMillis())
            o.put("enabled", settings.enabled)
            o.put("foreground", round.foreground ?: JSONObject.NULL)
            val d = round.decision
            if (d is io.github.luhong166.routineguard.executor.rule.Decision.Block) {
                o.put("decision", "block")
                o.put("ruleLabel", d.ruleLabel)
                o.put("reason", d.reason)
            } else {
                o.put("decision", "allow")
                o.put("ruleLabel", JSONObject.NULL)
                o.put("reason", (d as? io.github.luhong166.routineguard.executor.rule.Decision.Allow)?.reason ?: JSONObject.NULL)
            }
            o.put("executed", round.executed)
            o.put("problem", round.problem ?: JSONObject.NULL)

            val sus = JSONArray()
            suspension.items.values.forEach { r ->
                val s = JSONObject()
                s.put("pkg", r.pkg)
                s.put("ruleLabel", r.ruleLabel)
                s.put("kind", r.kind.name)
                s.put("sinceMillis", r.sinceMillis)
                s.put("earliestReleaseMillis", r.earliestReleaseMillis)
                s.put("reason", r.reason)
                sus.put(s)
            }
            o.put("suspended", sus)

            val daily = JSONObject()
            round.stats.let { st ->
                daily.put("cooldownBlocks", st.cooldownBlocks)
                daily.put("quotaBlocks", st.quotaBlocks)
                daily.put("externalUnlocks", st.externalUnlocks)
                daily.put("ruleEdits", st.ruleEdits)
            }
            o.put("stats", daily)

            write("status.json", o.toString(2))
        }
    }

    /** 规则表改动后调：把 rules.json 镜像到公共目录。 */
    fun writeRules(table: RuleTable) {
        runCatching {
            val text = io.github.luhong166.routineguard.executor.rule.RuleJson.encode(table)
            write("rules.json", text)
        }
    }

    /** 心跳时间（毫秒），供界面/插件判活；没有文件返回 0。 */
    fun lastHeartbeat(): Long = runCatching {
        val f = File(dir(), "status.json")
        if (!f.exists()) return 0L
        JSONObject(f.readText(Charsets.UTF_8)).optLong("heartbeatAt", 0L)
    }.getOrDefault(0L)
}
