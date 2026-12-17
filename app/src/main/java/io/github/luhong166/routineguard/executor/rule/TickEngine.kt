package io.github.luhong166.routineguard.executor.rule

import android.content.Context
import io.github.luhong166.routineguard.executor.exec.ShieldExecutor
import io.github.luhong166.routineguard.executor.sample.ForegroundSampler
import io.github.luhong166.routineguard.executor.shizuku.ShizukuHelper
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * 每分钟 tick 的完整一轮：**解封 → 采样 → 记账 → 判定 → 封禁 → 落盘**。
 *
 * 这是整个内核的单一入口。Service 只管按时把它叫醒，不掺业务逻辑；
 * 这样将来换触发方式（精确闹钟 / WorkManager / 手动测试页）都只改调用方，不动这里。
 *
 * 几个刻意的选择：
 *
 * ① **先解后封**。顺序不能反：若先封后解，同一轮里刚封的包可能立刻被「规则已改」的解封
 *    判据放掉，出现「封了又解又封」的抖动。先解时解的是上一轮的旧记录，与本轮新封不相干。
 * ② **串行**：用一个锁包住整轮。两轮并发跑会让同一分钟被记两次账，额度平白少一半。
 * ③ **失败不吞**：任何一步异常都要落到事件里。用户以后问「为什么没封」「为什么打不开」，
 *    查的就是这条；如果异常被静默 catch 掉，就永远查不出。
 * ④ **不主动写通知文案**：状态文案由 Service 从本轮结果里读，引擎只管事实。
 */
object TickEngine {

    /** 一轮的结果，供 Service 与界面读取。 */
    data class Round(
        /** 采样到的前台包名 */
        val foreground: String?,
        /** 采样来源 */
        val source: ForegroundSampler.Source,
        /** 本轮的判定 */
        val decision: Decision,
        /** 本轮是否真的执行了封禁 */
        val executed: Boolean,
        /** 本轮解封了哪些包（按解封原因归类） */
        val released: List<ReleaseLog>,
        /** 本轮遇到的问题（权限缺失、执行失败等），null 表示干净 */
        val problem: String?,
        /** 本轮结束时刻 */
        val atMillis: Long,
        /** 本轮之后仍在封禁中的包快照，供界面直接显示，不必再读盘 */
        val suspendedNow: List<SuspensionRecord>
    )

    /** 一条解封记录。 */
    data class ReleaseLog(val pkg: String, val reason: String)

    /** 最近一轮，供界面与通知读。volatile：可能被不同线程读。 */
    @Volatile
    var lastRound: Round? = null
        private set

    private val lock = Any()
    private val dayFormat = SimpleDateFormat("yyyy-MM-dd", Locale.US)

    /** shell 命令等结果的超时。`pm suspend` 正常几百毫秒，超过这个数说明卡住了。 */
    private const val SHELL_TIMEOUT_SECONDS = 15L

    /**
     * 跑一轮。
     */
    fun tick(context: Context): Round = synchronized(lock) {
        val app = context.applicationContext
        val store = RuleStore(app)
        val now = System.currentTimeMillis()
        val today = dayFormat.format(Date(now))

        var problem: String? = null
        val released = mutableListOf<ReleaseLog>()

        val rules = store.loadRules() ?: RuleTable()
        val oldLedger = store.loadLedger() ?: Ledger(day = today)
        var suspension = store.loadSuspension()

        // ---- 0. 解封（必须排在封禁之前，理由见类注释 ①）----
        if (suspension.items.isNotEmpty()) {
            if (ShizukuHelper.state() != ShizukuHelper.State.GRANTED) {
                // 拿不到 shell 就解不了。但也不能就这么放着不管——
                // 至少要把「该解而没解」的原因说出来，否则用户点开 App 只会看到"已暂停"，
                // 既不知道为什么，也不知道找谁。
                problem = (problem?.plus("；") ?: "") + "Shizuku 未授权，${suspension.items.size} 个封禁未能检查解封"
            } else {
                for (rec in suspension.items.values.toList()) {
                    val verdict = runCatching {
                        SuspensionMath.shouldRelease(rec, rules, oldLedger, today, now)
                    }.getOrElse {
                        problem = (problem?.plus("；") ?: "") + "解封判定异常：${it.message}"
                        return@getOrElse SuspensionMath.Release.No("判定异常，暂不解", null)
                    }

                    when (verdict) {
                        is SuspensionMath.Release.No -> {
                            // 还该封着。若最早解封时刻已过但重判仍该封，就把检查点顺延，
                            // 免得每分钟都白跑一次（尤其日额类，本来就要等到明天）。
                            val next = verdict.untilMillis
                            if (next != null && next > rec.earliestReleaseMillis) {
                                suspension = suspension.plus(rec.copy(earliestReleaseMillis = next))
                            }
                        }

                        is SuspensionMath.Release.Yes -> {
                            val ok = runShell { ShieldExecutor.unsuspend(rec.pkg, it) }
                            if (ok) {
                                suspension = suspension.minus(rec.pkg)
                                released += ReleaseLog(rec.pkg, verdict.reason)
                            } else {
                                problem = (problem?.plus("；") ?: "") + "解封失败：${rec.pkg}"
                            }
                        }
                    }
                }
            }
        }

        // ---- 1. 采样 ----
        // 权限没给时采样一定拿不到东西。不在这里做权限判断，只如实记录——
        // 判定逻辑不该依赖权限状态，它只认"读到什么"。
        val sample = runCatching { ForegroundSampler.sample(app) }.getOrElse {
            problem = (problem?.plus("；") ?: "") + "采样异常：${it.message}"
            ForegroundSampler.Sample(null, ForegroundSampler.Source.NONE, null, now)
        }

        // ---- 2. 记账 ----
        // 包名 → 所属分组。账本本身不认识规则，边界在这里交叉。
        val groupOf: (String) -> Set<String> = { pkg ->
            rules.groups.asSequence()
                .filter { it.enabled && pkg in it.packages }
                .map { it.id }
                .toSet()
        }

        val newLedger = try {
            LedgerMath.onTick(oldLedger, today, sample.packageName, now, groupOf)
        } catch (e: Exception) {
            problem = (problem?.plus("；") ?: "") + "记账异常：${e.message}"
            oldLedger
        }

        // ---- 3. 判定 ----
        val decision = runCatching { LedgerMath.evaluate(rules, newLedger, now) }.getOrElse {
            problem = (problem?.plus("；") ?: "") + "判定异常：${it.message}"
            Decision.Allow(reason = null)
        }

        // ---- 4. 封禁 ----
        var executed = false
        if (decision is Decision.Block) {
            // 已经封着的不必重复封。重复 pm suspend 虽然幂等，但会白刷一条执行记录，
            // 而且记录里看不出「这是第一次封还是第四十次」。
            if (suspension.has(decision.packageName)) {
                executed = false
            } else if (ShizukuHelper.state() != ShizukuHelper.State.GRANTED) {
                // Shizuku 没授权时不执行，但把原因记下来——
                // 否则用户只会看到"它说要封却没封"，查不出为什么。
                problem = (problem?.plus("；") ?: "") + "Shizuku 未授权，跳过执行"
            } else {
                val ok = runShell { ShieldExecutor.suspend(decision.packageName, it) }
                executed = ok
                if (ok) {
                    val earliest = when (decision.kind) {
                        BlockKind.SINGLE -> {
                            // 单次封禁的冷却与「单次上限」1:1，钳在 5 分钟～1 小时。
                            // 只有单应用规则会产生 SINGLE，分组类没有单次概念。
                            val singleMax = rules.appLimits
                                .firstOrNull { it.id == decision.ruleId }
                                ?.singleMaxSeconds
                            now + SuspensionMath.cooldownSeconds(singleMax) * 1000L
                        }
                        // 日额类与门禁类的最早解封点都是明天零点：
                        // 额度明天清零、门禁过点即失效，两者都在跨日时自然解除。
                        else -> SuspensionMath.nextMidnightMillis(now)
                    }
                    suspension = suspension.plus(
                        SuspensionRecord(
                            pkg = decision.packageName,
                            ruleId = decision.ruleId,
                            ruleLabel = decision.ruleLabel,
                            kind = decision.kind,
                            sinceMillis = now,
                            earliestReleaseMillis = earliest,
                            streakAtSuspend = newLedger.currentStreakSeconds,
                            reason = decision.reason
                        )
                    )
                } else {
                    problem = (problem?.plus("；") ?: "") + "封禁未成功：${decision.packageName}"
                }
            }
        }

        // ---- 5. 落盘 ----
        // 账本每轮必存：丢了这一轮，下一轮的时间差会被算进累计，等于凭空多记。
        runCatching { store.saveLedger(newLedger) }.onFailure {
            problem = (problem?.plus("；") ?: "") + "账本落盘失败：${it.message}"
        }
        runCatching { store.saveSuspension(suspension) }.onFailure {
            problem = (problem?.plus("；") ?: "") + "封禁状态落盘失败：${it.message}"
        }

        val round = Round(
            foreground = sample.packageName,
            source = sample.source,
            decision = decision,
            executed = executed,
            released = released,
            problem = problem,
            atMillis = now,
            suspendedNow = suspension.items.values.toList()
        )
        lastRound = round
        round
    }

    /**
     * 阻塞地跑一条 shell 动作并等结果。
     *
     * 为什么要等：`ShieldExecutor` 是异步队列（回调在主线程），不等就拿不到成败，
     * 那 `Round.executed` 就是编的。`pm` 正常几百毫秒，超时说明卡住，
     * 宁可记"未成功"也不让 tick 一直挂着。
     */
    private fun runShell(action: ((ShieldExecutor.Record) -> Unit) -> Unit): Boolean {
        val latch = CountDownLatch(1)
        var ok = false
        return try {
            action { rec ->
                ok = rec.result.ok
                latch.countDown()
            }
            if (latch.await(SHELL_TIMEOUT_SECONDS, TimeUnit.SECONDS)) ok else false
        } catch (e: Exception) {
            false
        }
    }

    /** 给界面用：读出当前账本的当日累计，不清零、不修改。 */
    fun peekLedger(context: Context): Ledger =
        RuleStore(context.applicationContext).loadLedger() ?: Ledger(day = dayFormat.format(Date()))

    /** 给界面用：当前仍在封禁中的包。 */
    fun peekSuspension(context: Context): SuspensionState =
        RuleStore(context.applicationContext).loadSuspension()

    /**
     * 用户手动强制解封一个包。
     *
     * 这是**应急出口**，不是常规通道：常规通道是每轮自动解封。
     * 但没有这个口子，一旦自动解封出任何问题，用户就只能卸载 App 才能恢复，
     * 那等于把用户关在门外。宁可给一个可能被滥用的手动解，也不能让 App 成为死锁。
     */
    fun forceRelease(context: Context, pkg: String): Boolean = synchronized(lock) {
        val app = context.applicationContext
        val store = RuleStore(app)
        val state = store.loadSuspension()
        if (!state.has(pkg)) return true
        if (ShizukuHelper.state() != ShizukuHelper.State.GRANTED) return false

        val ok = runShell { ShieldExecutor.unsuspend(pkg, it) }
        if (ok) store.saveSuspension(state.minus(pkg))
        ok
    }
}
