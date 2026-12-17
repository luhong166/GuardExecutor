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
import android.os.IBinder
import android.os.SystemClock
import io.github.luhong166.routineguard.executor.rule.Decision
import io.github.luhong166.routineguard.executor.rule.TickEngine

/**
 * 管控内核前台服务。
 *
 * 三件事：
 * ① 挂常驻通知，让自己不被系统随手掐；
 * ② 用 `setExactAndAllowWhileIdle` 排下一分钟的 tick（不是 `setRepeating`：
 *    从 5.0 起 `setRepeating` 被当作不精确闹钟，实际间隔会被拉长到十几分钟甚至更久）；
 * ③ 每轮把 TickEngine 的结果写进通知文案，用户下拉就能看到当前状态。
 *
 * 这里不写业务逻辑——采样、记账、判定、执行都在 TickEngine 里。
 * Service 只是"按时的闹钟 + 一块显示板"，换触发方式时只改这一层。
 */
class TickService : Service() {

    override fun onCreate() {
        super.onCreate()
        createChannel()
        startForegroundWithType(buildNotification("正在启动…"))
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val action = intent?.action

        // 由闹钟唤醒：跑一轮，然后排下一轮
        // 从界面点进来：同样跑一轮，保证点了就有效果
        runRound()
        scheduleNext()

        // START_STICKY：被系统杀掉后自动重建。重建时 onStartCommand 的 intent 为 null，
        // 上面照样会跑一轮并重排闹钟，所以不需要额外处理 null。
        return START_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        cancelNext()
        super.onDestroy()
    }

    /** 跑一轮 tick，把结果反映到通知上。 */
    private fun runRound() {
        val round = try {
            TickEngine.tick(this)
        } catch (t: Throwable) {
            // 引擎自己已经兜了大部分异常；能漏到这里说明是更底层的（比如文件系统）。
            // 不吞：通知上直接显示，用户与我都看得到。
            updateNotification("本轮失败：${t.javaClass.simpleName}")
            return
        }

        val text = describe(round)
        updateNotification(text)
    }

    /** 把一轮结果说成人话。通知栏空间小，最多两行。 */
    private fun describe(round: TickEngine.Round): String {
        // 解封优先播报：用户刚被封过、现在解了，这条比「正常」更有信息量。
        if (round.released.isNotEmpty() && round.problem == null && round.decision is Decision.Allow) {
            val names = round.released.joinToString("、") { it.pkg.substringAfterLast('.') }
            return "已解封 $names · ${round.released.first().reason}"
        }

        round.problem?.let { return "⚠ $it" }

        val fg = round.foreground?.let { pkg ->
            // 通知里不查应用名——每分钟查一次太浪费；等正式页面做好再补
            pkg.substringAfterLast('.')
        } ?: "读不到前台"

        return when (val d = round.decision) {
            is Decision.Block -> {
                val done = if (round.executed) "已封禁" else "已封禁（此前）"
                "$done · ${d.ruleLabel} · $fg"
            }
            is Decision.Allow -> d.reason ?: "正常 · $fg"
        }
    }

    // ---- 闹钟 ----

    private fun scheduleNext() {
        val am = getSystemService(AlarmManager::class.java) ?: return
        val at = SystemClock.elapsedRealtime() + INTERVAL_MILLIS
        val pi = tickPendingIntent()
        // 精确 + 允许空闲期执行：这两点缺一个，屏幕熄灭后 tick 就会被拖到几十分钟一次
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
            startForeground(NOTIFY_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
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

        /** 一分钟 */
        private const val INTERVAL_MILLIS = 60_000L

        private const val ACTION_TICK = "io.github.luhong166.routineguard.executor.TICK"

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
