package io.github.luhong166.routineguard.executor

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder

/**
 * 管控内核前台服务（骨架）。
 * 完整版要做：精确闹钟每分钟 tick、UsageStats 采样、规则判定、pm suspend 执行、心跳写 status.json。
 * 当前仅保持常驻与通知位，供工程先跑通。
 */
class TickService : Service() {

    override fun onCreate() {
        super.onCreate()
        createChannel()
        startForegroundWithType()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        return START_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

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

    private fun startForegroundWithType() {
        val notification: Notification = Notification.Builder(this, CHANNEL_ID)
            .setContentTitle("管控运行中")
            .setContentText("内核已启动（骨架版，尚未接管规则）")
            .setSmallIcon(android.R.drawable.ic_lock_lock)
            .setOngoing(true)
            .build()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(
                NOTIFY_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
            )
        } else {
            startForeground(NOTIFY_ID, notification)
        }
    }

    companion object {
        private const val CHANNEL_ID = "guard_core"
        private const val NOTIFY_ID = 1001
    }
}
