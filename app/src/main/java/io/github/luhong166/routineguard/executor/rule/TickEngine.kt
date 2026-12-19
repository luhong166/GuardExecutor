package io.github.luhong166.routineguard.executor.rule

import android.content.Context
import io.github.luhong166.routineguard.executor.data.AiNotifier
import io.github.luhong166.routineguard.executor.data.DailyStats
import io.github.luhong166.routineguard.executor.data.FreezeGuard
import io.github.luhong166.routineguard.executor.data.GuardEvent
import io.github.luhong166.routineguard.executor.exec.ShieldExecutor
import io.github.luhong166.routineguard.executor.sample.ForegroundSampler
import io.github.luhong166.routineguard.executor.shizuku.ShizukuHelper
import io.github.luhong166.routineguard.executor.shizuku.ShellExecutor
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
        val suspendedNow: List<SuspensionRecord>,

        /** 本轮之后的今日战绩快照，供控制台直接显示 */
        val stats: DailyStats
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
        val settings = store.loadSettings()

        // 今日战绩：跨日换新对象（与 Ledger 同样的做法，不逐键清零）
        var stats = store.loadStats()?.takeIf { it.day == today } ?: DailyStats(day = today)

        // ---- 0. 解封（必须排在封禁之前，理由见类注释 ①）----
        if (suspension.items.isNotEmpty()) {
            if (ShizukuHelper.state() != ShizukuHelper.State.GRANTED) {
                // 拿不到 shell 就解不了。但也不能就这么放着不管——
                // 至少要把「该解而没解」的原因说出来，否则用户点开 App 只会看到"已暂停"，
                // 既不知道为什么，也不知道找谁。
                problem = (problem?.plus("；") ?: "") + "Shizuku 未授权，${suspension.items.size} 个封禁未能检查解封"
            } else {
                for (rec in suspension.items.values.toList()) {
                    // ---- 外部解锁检测 ----
                    // 封禁记录还在，但系统里这个包其实已经不在暂停状态了——
                    // 说明有人在 App 之外把它解了（设置里恢复、shell 手敲、重装等）。
                    // 这不是我们要的解封，必须记下来：它是「管控被绕过」的证据，
                    // 也是用户会问「我明明没解开怎么不锁了」的答案。
                    val stillSuspended = runCatching { ShellExecutor.isSuspended(rec.pkg) }.getOrNull()
                    if (stillSuspended == false) {
                        suspension = suspension.minus(rec.pkg)
                        stats = stats.copy(externalUnlocks = stats.externalUnlocks + 1)
                        store.appendEvent(
                            GuardEvent(
                                at = now, kind = GuardEvent.Kind.EXTERNAL_UNLOCK, pkg = rec.pkg,
                                text = "「${rec.ruleLabel}」封禁被外部解除（非本 App 操作）"
                            )
                        )
                        AiNotifier.send(
                            app, settings,
                            AiNotifier.Notice(
                                at = now, kind = AiNotifier.Kind.EXTERNAL_UNLOCK, pkg = rec.pkg,
                                title = "封禁被外部解除",
                                body = "${rec.pkg} 的「${rec.ruleLabel}」封禁被外部解除，不是本 App 解开的。"
                            )
                        )
                        continue
                    }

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
                            val ok = ShieldExecutor.unsuspendBlocking(rec.pkg).ok
                            if (ok) {
                                suspension = suspension.minus(rec.pkg)
                                released += ReleaseLog(rec.pkg, verdict.reason)
                                store.appendEvent(
                                    GuardEvent(
                                        at = now, kind = GuardEvent.Kind.RELEASE, pkg = rec.pkg,
                                        text = "已解封：${verdict.reason}"
                                    )
                                )
                            } else {
                                problem = (problem?.plus("；") ?: "") + "解封失败：${rec.pkg}"
                            }
                        }
                    }
                }
            }
        }

        // ---- 总开关（0.4.3 新增）----
        // 关掉后：不采样、不记账、不判定、不封禁；但上面的解封照跑——
        // 总开关是「暂停管控」，不是「把已经锁住的应用永远锁死」。
        if (!settings.enabled) {
            runCatching { store.saveSuspension(suspension) }
            val round = Round(
                foreground = null,
                source = ForegroundSampler.Source.NONE,
                decision = Decision.Allow(reason = "总开关已关，暂停管控"),
                executed = false,
                released = released,
                problem = problem,
                atMillis = now,
                suspendedNow = suspension.items.values.toList(),
                stats = stats
            )
            lastRound = round
            return round
        }

        // ---- 1. 采样（0.4.8：增量事件流 + 切换写日志）----
        // 权限没给时采样一定拿不到东西。不在这里做权限判断，只如实记录——
        // 判定逻辑不该依赖权限状态，它只认"读到什么"。
        val cursor = store.loadCursor()
        val scan = runCatching { ForegroundSampler.scanSince(app, cursor) }.getOrElse {
            problem = (problem?.plus("；") ?: "") + "采样异常：${it.message}"
            ForegroundSampler.Scan(emptyList(), null, ForegroundSampler.Source.NONE, null, cursor)
        }
        val sample = ForegroundSampler.Sample(
            scan.foreground, scan.source, scan.resumedAtMillis, now
        )
        runCatching { store.saveCursor(scan.cursorMillis) }
        // 把新发现的切换写进事件日志（一次最多 30 条，防补扫刷屏）
        scan.switches.takeLast(30).forEach { sw ->
            val label = runCatching {
                val pm = app.packageManager
                pm.getApplicationLabel(pm.getApplicationInfo(sw.pkg, 0)).toString()
            }.getOrDefault(sw.pkg)
            store.appendEvent(
                GuardEvent(
                    at = sw.atMillis,
                    kind = GuardEvent.Kind.SWITCH,
                    pkg = sw.pkg,
                    text = "切到「$label」"
                )
            )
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
            LedgerMath.onTick(oldLedger, today, sample.packageName, now, groupOf, sample.resumedAtMillis)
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
            // 白名单 / 系统应用 / 自己：一律不封。
            // 用户 2026-12-17 21:3x 点名要的四个（Shizuku 两个包、Operit1、Operit2）
            // 是强制白名单；系统应用是判定层直接豁免（界面上不显示，但照样生效）。
            if (FreezeGuard.isExempt(app, decision.packageName, settings)) {
                // 不封，也不记「失败」——这不是出错，是本来就不该封。
                // 但仍然把判定结果放在 Round 里，让界面能显示「命中了规则但被白名单放过」。
            } else if (suspension.has(decision.packageName)) {
                // 已经封着的不必重复封。重复 pm suspend 虽然幂等，但会白刷一条执行记录，
                // 而且记录里看不出「这是第一次封还是第四十次」。
                executed = false
            } else if (ShizukuHelper.state() != ShizukuHelper.State.GRANTED) {
                // Shizuku 没授权时不执行，但把原因记下来——
                // 否则用户只会看到"它说要封却没封"，查不出为什么。
                problem = (problem?.plus("；") ?: "") + "Shizuku 未授权，跳过执行"
                store.appendEvent(
                    GuardEvent(
                        at = now, kind = GuardEvent.Kind.FAIL, pkg = decision.packageName,
                        text = "Shizuku 未授权，${decision.ruleLabel} 未能封禁"
                    )
                )
            } else {
                val ok = ShieldExecutor.suspendBlocking(decision.packageName).ok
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

                    // ---- 战绩计数 ----
                    // 冷静期（单次上限）与额度类分开计：用户要看的是「今天被拦了几次」，
                    // 但分开能看出是「一用就超」还是「用到没量了」。
                    stats = if (decision.kind == BlockKind.SINGLE) {
                        stats.copy(
                            cooldownBlocks = stats.cooldownBlocks + 1,
                            blockedPackages = stats.blockedPackages + decision.packageName
                        )
                    } else {
                        stats.copy(
                            quotaBlocks = stats.quotaBlocks + 1,
                            blockedPackages = stats.blockedPackages + decision.packageName
                        )
                    }

                    store.appendEvent(
                        GuardEvent(
                            at = now, kind = GuardEvent.Kind.BLOCK, pkg = decision.packageName,
                            text = "${decision.ruleLabel}：${decision.reason}"
                        )
                    )

                    // ---- AI 通知（超额 / 冷静期拦截，不给开关）----
                    // 用户 2026-12-17 21:3x 明确：这两类不给设置入口，
                    // 设了管理员就该发；测试模式（未设管理员）由 AiNotifier 自己拦。
                    AiNotifier.send(
                        app, settings,
                        AiNotifier.Notice(
                            at = now,
                            kind = if (decision.kind == BlockKind.SINGLE) AiNotifier.Kind.COOLDOWN_BLOCK
                            else AiNotifier.Kind.QUOTA_EXCEEDED,
                            pkg = decision.packageName,
                            title = decision.ruleLabel,
                            body = decision.reason
                        )
                    )
                } else {
                    problem = (problem?.plus("；") ?: "") + "封禁未成功：${decision.packageName}"
                    store.appendEvent(
                        GuardEvent(
                            at = now, kind = GuardEvent.Kind.FAIL, pkg = decision.packageName,
                            text = "封禁未成功：${decision.ruleLabel}"
                        )
                    )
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
        runCatching { store.saveStats(stats) }.onFailure {
            problem = (problem?.plus("；") ?: "") + "战绩落盘失败：${it.message}"
        }

        val round = Round(
            foreground = sample.packageName,
            source = sample.source,
            decision = decision,
            executed = executed,
            released = released,
            problem = problem,
            atMillis = now,
            suspendedNow = suspension.items.values.toList(),
            stats = stats
        )
        lastRound = round
        round
    }

    /**
     * 阻塞地跑一条 shell 动作并等结果（旧版）。
     *
     * 【已弃用】旧版靠 `ShieldExecutor` 的 main.post 回调 + CountDownLatch 等结果，
     * 调用方在主线程时必死锁（0.4.2 的「只能锁不能解」）。现统一改用
     * `ShieldExecutor.suspendBlocking / unsuspendBlocking`（Future 等 worker，不依赖主线程）。
     * 这里保留说明，不留死代码。
     */

    /** 给界面用：读出当前账本的当日累计，不清零、不修改。 */
    fun peekLedger(context: Context): Ledger =
        RuleStore(context.applicationContext).loadLedger() ?: Ledger(day = dayFormat.format(Date()))

    /** 给界面用：当前仍在封禁中的包。 */
    fun peekSuspension(context: Context): SuspensionState =
        RuleStore(context.applicationContext).loadSuspension()

    /** 给界面用：今日战绩。跨日返回空战绩，不写盘。 */
    fun peekStats(context: Context): DailyStats {
        val today = dayFormat.format(Date())
        return RuleStore(context.applicationContext).loadStats()?.takeIf { it.day == today }
            ?: DailyStats(day = today)
    }

    /**
     * 记一次「App 内修改规则」。
     *
     * 为什么要单独记：用户要看「今天在 App 里改了几次」——改得多说明规则设得不顺手，
     * 或者说明他在跟自己讨价还价。这个数字本身就是一条有用的信息。
     * 由所有改规则的入口调它（规则页、设置页）。
     */
    fun recordRuleEdit(context: Context, what: String) {
        val app = context.applicationContext
        val store = RuleStore(app)
        val today = dayFormat.format(Date())
        val stats = store.loadStats()?.takeIf { it.day == today } ?: DailyStats(day = today)
        store.saveStats(stats.copy(ruleEdits = stats.ruleEdits + 1))
        store.appendEvent(
            GuardEvent(at = System.currentTimeMillis(), kind = GuardEvent.Kind.RULE_EDIT, text = what)
        )
    }

    /**
     * 测试锁定：立刻封一个包，并登记为「冷静期」封禁，10 秒后自动解。
     *
     * 与 [forceRelease] 一样是**直通通道**，但它走的是同一套 [ShieldExecutor.suspend]，
     * 只是跳过了「等下一分钟」这一段——测试要的是点了立刻见效。
     * 之所以还要登记进 suspension：这样它会被正常的解封循环接管，10 秒后自动解，
     * 不会留一个「封了没人管」的包。
     */
    fun forceTestLock(context: Context, pkg: String, ruleId: String): Boolean = synchronized(lock) {
        val app = context.applicationContext
        val store = RuleStore(app)
        if (ShizukuHelper.state() != ShizukuHelper.State.GRANTED) return false
        if (store.loadSuspension().has(pkg)) return true

        val ok = ShieldExecutor.suspendBlocking(pkg).ok
        if (!ok) return false

        val now = System.currentTimeMillis()
        val state = store.loadSuspension().plus(
            SuspensionRecord(
                pkg = pkg,
                ruleId = ruleId,
                ruleLabel = "测试锁定",
                kind = BlockKind.SINGLE,
                sinceMillis = now,
                // 10 秒后即可解：测试要能马上看到「自动解」这一步，
                // 不能等 5 分钟冷却（那是正式规则的最小冷却）。
                earliestReleaseMillis = now + 10_000L,
                reason = "测试单次锁定"
            )
        )
        store.saveSuspension(state)
        true
    }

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

        val ok = ShieldExecutor.unsuspendBlocking(pkg).ok
        if (ok) store.saveSuspension(state.minus(pkg))
        ok
    }
}
