package io.github.luhong166.routineguard.executor

import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
import io.github.luhong166.routineguard.executor.rule.Decision
import io.github.luhong166.routineguard.executor.rule.TickEngine

/**
 * 管控内核前台服务。
 *
 * **为什么是前台服务**：每分钟要读一次前台应用、要执行 `pm suspend`，
 * 后台服务在荣耀这类 ROM 上几分钟就被清。前台服务带常驻通知，是唯一能长期活着的形态。
 *
 * **两套计时，各管一段**（这一点改过一版，原因写在下面）：
 *
 * ① **进程存活期间用内部循环**（`Handler.postDelayed` 每 60 秒），计时准、成本低。
 * ② **闹钟只作兜底与唤醒**：进程被杀后靠它重建，屏幕熄灭进入 Doze 时靠它唤醒 CPU。
 *
 * 为什么不只靠闹钟（0.3.1 及以前的写法）：`setExactAndAllowWhileIdle` 在 Doze 下
 * 被系统限制成**每 15 分钟才允许一次**。也就是说只靠闹钟，熄屏后计时精度会掉到 15 分钟，
 * 记账就会粗到没法用（间隔封顶 600 秒，15 分钟一次等于每次都被截到 10 分钟，平白少算）。
 * 而 `setAlarmClock` 虽然不受该限制，但会在状态栏常驻一个闹钟图标——为了计时而逼用户
 * 天天看一个闹钟图标，代价不对等。故：活着时自己数，睡着时才靠闹钟叫醒。
 *
 * **前台服务类型用 `specialUse` 不用 `dataSync`**（0.3.2 改）：
 * - `dataSync` 在 Android 15（targetSdk 35）被限制为**每天最多 6 小时**，超时系统强制停服务。
 *   一个要全天跑的内核挂 `dataSync`，等于每 6 小时静默死一次，而用户看不出为什么。
 * - 语义上也不对：本服务不同步任何数据，它做的是「采样 + 判定 + 封禁」。
 * - `specialUse` 是官方留给「其他无法归类用途」的类型，且 Android 15 允许它从
 *   `BOOT_COMPLETED` 启动（`dataSync` 等类型从开机广播启动会被系统拒掉）。
 */
class TickService : Service() {

    /**
     * 后台线程 + 它的 Handler。
     *
     * 【为什么不能用主线程 Looper——0.4.1 发现的死锁】
     * `TickEngine.tick` 里执行封禁时调 `runShell`，它是 `CountDownLatch.await(15s)` 阻塞等待；
     * 而 `ShieldExecutor` 的回调是 `main.post { ... }`（见 ShieldExecutor.post）。
     * 如果 tick 跑在主线程，主线程被 await 卡住 → 那个 post 永远轮不到 →
     * latch 永远不 countDown → 白等 15 秒超时，`executed` 永远是 false，
     * 而且主线程被卡 15 秒可能 ANR。
     * 把循环挪到独立 HandlerThread 上，主线程空着，回调就能回来。
     */
    private val workerThread = android.os.HandlerThread("guard-tick").apply {
        start()
    }
    private val handler = Handler(workerThread.looper)
    private var looping = false

    /**
     * 真正跑 tick 的线程（0.4.4 新增）。
     *
     * 【为什么与 handler 分开】0.4.3 里 nudge 与 loop 都把 runRound 直接 post 到
     * handler 线程，而 runRound 可能卡 20 秒（ShieldExecutor.runBlocking 的
     * future.get）——一卡就把循环调度与后续 nudge 全堵在队列里，通知栏时间戳
     * 看着就「停住」了。拆成单线程 executor 后：调度照走，轮次串行
     * （TickEngine 自己有锁，不会并发记账）。
     */
    private val roundExec = java.util.concurrent.Executors.newSingleThreadExecutor { r ->
        Thread(r, "guard-round").apply { isDaemon = true }
    }

    private fun dispatchRound() {
        runCatching { roundExec.execute { runRound() } }
    }

    /** 内部循环体。跑一轮，然后排 60 秒后再跑。 */
    private val loop = object : Runnable {
        override fun run() {
            if (!looping) return
            dispatchRound()
            // 固定间隔排下一次：不用「跑完再等 60 秒」，否则每轮的执行耗时会累积成漂移。
            // 以锚点为基准算下一次的绝对时刻，让长期平均间隔稳定在 60 秒。
            //
            // 【踩过的坑】这里的时间基准必须是 uptimeMillis，不是 elapsedRealtime。
            // `Handler.postAtTime` 的第三个参数就是 uptimeMillis 基准；elapsedRealtime
            // 把设备休眠的时间也算进去了，比 uptimeMillis 大（差值就是累计休眠时长）。
            // 拿 elapsedRealtime 的数当 uptimeMillis 传进去，等于要求「等手机睡过的那
            // 几小时之后再来」——循环就再也不会按点跑。第一版就是这么写的，
            // 结果 tick 只在用户点开 App 时跑一次，采样永远采到管控执行器自己。
            val now = SystemClock.uptimeMillis()
            val next = lastAnchor + INTERVAL_MILLIS
            lastAnchor = if (next > now) next else now + INTERVAL_MILLIS
            handler.postAtTime(this, lastAnchor)
        }
    }

    /** 循环的锚点（`uptimeMillis` 毫秒，与 postAtTime 同基准）。 */
    private var lastAnchor = 0L

    override fun onCreate() {
        super.onCreate()
        instance = this
        createChannel()
        startForegroundWithType(buildNotification("正在启动…"))
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // 先把常驻通知挂上——无论从哪条通道进来（开机广播、界面启动、闹钟唤醒），
        // 这一步都必须做，否则服务会被系统当成后台服务清掉。
        updateNotification("正在运行…")

        // 立刻跑一轮，点了就有反馈，不必等满一分钟。
        // 注意：**必须 post 到 worker 线程**，不能在 onStartCommand 里直接调——
        // onStartCommand 跑在主线程，而 runRound 里的 runShell 会阻塞等待
        // ShieldExecutor 的主线程回调，直接调就是死锁（见 handler 注释）。
        dispatchRound()

        if (!looping) {
            looping = true
            // 锚点同样用 uptimeMillis（与 postAtTime 同基准，见 loop 里的说明）
            lastAnchor = SystemClock.uptimeMillis() + INTERVAL_MILLIS
            handler.postAtTime(loop, lastAnchor)
        }

        // 闹钟兜底：即使进程被杀或进入 Doze，也能被叫回来重建这个服务
        scheduleNext()

        // START_STICKY：被系统杀掉后自动重建。重建时 onStartCommand 的 intent 为 null，
        // 上面照样会跑一轮并重排闹钟，所以不需要额外处理 null。
        return START_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        looping = false
        handler.removeCallbacks(loop)
        roundExec.shutdownNow()
        workerThread.quitSafely()
        cancelNext()
        if (instance === this) instance = null
        super.onDestroy()
    }

    /** 跑一轮 tick，把结果反映到通知上。 */
    private fun runRound() {
        try {
            val round = try {
                TickEngine.tick(this)
            } catch (t: Throwable) {
                // 引擎自己已经兜了大部分异常；能漏到这里说明是更底层的（比如文件系统）。
                // 不吞：通知上直接显示，用户与我都看得到。
                updateNotification("本轮失败：${t.javaClass.simpleName}")
                scheduleNext()
                return
            }

            // 0.4.6：镜像状态到 /sdcard/OperitGuard/status.json（供 Operit 插件读）
            runCatching {
                io.github.luhong166.routineguard.executor.data.Bridge.writeStatus(
                    this, round,
                    io.github.luhong166.routineguard.executor.rule.RuleStore(this).loadSuspension()
                )
            }

            // 日报搭在 tick 上：到了设定时间且今天没发过就发。失败不影响 tick。
            runCatching { io.github.luhong166.routineguard.executor.data.ReportScheduler.maybeSend(this) }

            val text = try { describe(round) } catch (t: Throwable) { "本轮文案失败：${t.javaClass.simpleName}" }
            updateNotification(text)

            // 每轮结束都重排一次闹钟（0.4.3 加）：
            // 以前只在 onStartCommand 里排，等于「下一分钟」全押在闹钟自己叫醒自己这条链上。
            // 现在循环每跑一轮就顺手把闹钟续上，链断了也能被重新接上。
            scheduleNext()
        } catch (t: Throwable) {
            // 兜底：任何漏网异常都不能把 round 线程带走（0.4.4）。
        }
    }

    /** 把一轮结果说成人话。通知栏空间小，最多两行。 */
    private fun describe(round: TickEngine.Round): String {
        // 每行末尾带上本轮的采样时刻 HH:mm:ss。
        // 为什么要带：用户要判断「内核到底有没有在每分钟跑」，光看文字内容看不出来
        // （内容可能一模一样）。带上时刻，一眼就知道它动没动。
        val stamp = java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.getDefault())
            .format(java.util.Date(round.atMillis))

        // 解封优先播报：用户刚被封过、现在解了，这条比「正常」更有信息量。
        if (round.released.isNotEmpty() && round.problem == null && round.decision is Decision.Allow) {
            val names = round.released.joinToString("、") { it.pkg.substringAfterLast('.') }
            return "已解封 $names · ${round.released.first().reason} · $stamp"
        }

        round.problem?.let { return "⚠ $it · $stamp" }

        val fg = round.foreground?.let { pkg ->
            // 通知里不查应用名——每分钟查一次太浪费；等正式页面做好再补
            pkg.substringAfterLast('.')
        } ?: "读不到前台"

        return when (val d = round.decision) {
            is Decision.Block -> {
                val done = if (round.executed) "已封禁" else "已封禁（此前）"
                "$done · ${d.ruleLabel} · $fg · $stamp"
            }
            is Decision.Allow -> (d.reason ?: "正常 · $fg") + " · $stamp"
        }
    }

    // ---- 闹钟（只作兜底与唤醒）----

    private fun scheduleNext() {
        val am = getSystemService(AlarmManager::class.java) ?: return
        val at = SystemClock.elapsedRealtime() + INTERVAL_MILLIS
        val pi = tickPendingIntent()
        // 精确 + 允许空闲期执行：这两点缺一个，屏幕熄灭后就更叫不醒。
        // Doze 下这个接口实为 15 分钟一次——这不是缺陷，是系统的省电约定；
        // 精度靠上面的内部循环保证，闹钟只负责把进程叫回来。
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && !am.canScheduleExactAlarms()) {
            // 精确闹钟权限没给：退到不精确的，虽然会漂但总比不跑强。
            // 这件事必须让用户知道，所以写进通知——静默降级是最坑人的做法。
            am.setAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, at, pi)
        } else {
            am.setExactAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, at, pi)
        }
    }

    private fun cancelNext() {
        val am = getSystemService(AlarmManager::class.java) ?: return
        am.cancel(tickPendingIntent())
    }

    private fun tickPendingIntent(): PendingIntent =
        PendingIntent.getService(
            this,
            REQ_TICK,
            Intent(this, TickService::class.java).setAction(ACTION_TICK),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

    // ---- 通知 ----

    private fun createChannel() {
        val mgr = getSystemService(NotificationManager::class.java)
        if (mgr.getNotificationChannel(CHANNEL_ID) == null) {
            mgr.createNotificationChannel(
                NotificationChannel(
                    CHANNEL_ID,
                    "管控运行中",
                    NotificationManager.IMPORTANCE_LOW
                ).apply {
                    description = "管控内核常驻通知"
                    setShowBadge(false)
                }
            )
        }
    }

    private fun buildNotification(text: String): Notification {
        // 点击通知回到 App，用户点开就能看状态
        val open = PendingIntent.getActivity(
            this, 0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        return Notification.Builder(this, CHANNEL_ID)
            .setContentTitle("管控运行中")
            .setContentText(text)
            .setSmallIcon(android.R.drawable.ic_lock_lock)
            .setOngoing(true)
            .setContentIntent(open)
            .build()
    }

    private fun startForegroundWithType(notification: Notification) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            // specialUse：本服务不同步数据，做的是采样与封禁。
            // 用 dataSync 会在 Android 15 被限成每天 6 小时，等于定时自尽。
            startForeground(NOTIFY_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            startForeground(NOTIFY_ID, notification)
        }
    }

    private fun updateNotification(text: String) {
        val mgr = getSystemService(NotificationManager::class.java) ?: return
        runCatching { mgr.notify(NOTIFY_ID, buildNotification(text)) }
    }

    companion object {
        private const val CHANNEL_ID = "guard_core"
        private const val NOTIFY_ID = 1001
        private const val REQ_TICK = 2001

        /** 非无障碍模式下的轮询间隔（0.4.5：60 秒 → 15 秒，用户要求「15 秒甚至更短」） */
        private const val INTERVAL_MILLIS = 15_000L

        private const val ACTION_TICK = "io.github.luhong166.routineguard.executor.TICK"

        /** 正在跑的服务实例。切换监听催 tick 时直接用，不必再走 startService（后台启动受限）。 */
        @Volatile
        private var instance: TickService? = null

        /** 上一次被催的时刻（uptimeMillis），用于节流。 */
        @Volatile
        private var lastNudge = 0L

        /**
         * 催内核立刻跑一轮（切换应用时由无障碍服务调）。
         *
         * 节流 1.5 秒：窗口事件很密，不节流会把内核压垮。
         * 服务没在跑时退回 [start]——但那种情况下多半是总开关关了或用户手动停了。
         */
        fun nudge(context: Context) {
            val now = SystemClock.uptimeMillis()
            if (now - lastNudge < 1_500L) return
            lastNudge = now
            val svc = instance
            if (svc != null) {
                svc.handler.post { svc.runRound() }
            } else {
                runCatching { start(context) }
            }
        }

        /** 启动内核。从 Activity 或开机自启里调。 */
        fun start(context: Context) {
            val intent = Intent(context, TickService::class.java)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        }
    }
}
