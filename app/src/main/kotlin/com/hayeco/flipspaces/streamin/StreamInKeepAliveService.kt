package com.hayeco.flipspaces.streamin

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.wifi.WifiManager
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.util.Log
import com.hayeco.flipspaces.R

/**
 * 1.6.68: Edge S Pro（显示端）轻量后台保活服务。
 * - 持 `CONNECTED_DEVICE` 前台通知，防止切后台或熄屏口袋模式下被系统冻结断流；
 * - 持 `WIFI_MODE_FULL_LOW_LATENCY` 低延迟 WiFi 锁与 `PARTIAL_WAKE_LOCK`，消除 DTIM 省电导致的周期性延迟毛刺。
 */
class StreamInKeepAliveService : Service() {
    private var wifiLock: WifiManager.WifiLock? = null
    private var wakeLock: PowerManager.WakeLock? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            releaseLocks()
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            onStopRequested?.invoke()
            return START_NOT_STICKY
        }
        val started = runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(NOTIFICATION_ID, buildNotification(), ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE)
            } else {
                startForeground(NOTIFICATION_ID, buildNotification())
            }
        }.onFailure {
            Log.w(TAG, "StreamIn keep-alive startForeground failed: ${it.message}")
        }.isSuccess
        if (!started) {
            stopSelf()
            return START_NOT_STICKY
        }
        activeInstance = this
        acquireWakeLock()
        syncWifiLock()
        return START_NOT_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        if (activeInstance === this) activeInstance = null
        releaseLocks()
        super.onDestroy()
    }

    private fun acquireWakeLock() {
        if (wakeLock == null) {
            runCatching {
                val pm = getSystemService(PowerManager::class.java)
                val lock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "PocketXR:StreamInWake")
                lock.setReferenceCounted(false)
                lock.acquire(8 * 60 * 60 * 1000L)
                wakeLock = lock
            }.onFailure { Log.w(TAG, "WakeLock acquire skipped: ${it.message}") }
        }
    }

    private fun syncWifiLock() {
        if (streamingActive) {
            if (wifiLock == null) {
                runCatching {
                    val wm = applicationContext.getSystemService(WifiManager::class.java)
                    val lock = wm.createWifiLock(WifiManager.WIFI_MODE_FULL_LOW_LATENCY, "PocketXR:StreamIn")
                    lock.setReferenceCounted(false)
                    lock.acquire()
                    wifiLock = lock
                }.onFailure { Log.w(TAG, "WifiLock acquire skipped: ${it.message}") }
            }
        } else {
            runCatching { wifiLock?.takeIf { it.isHeld }?.release() }
            wifiLock = null
        }
    }

    private fun releaseLocks() {
        runCatching { wifiLock?.takeIf { it.isHeld }?.release() }
        wifiLock = null
        runCatching { wakeLock?.takeIf { it.isHeld }?.release() }
        wakeLock = null
    }

    private fun buildNotification(): Notification {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, "Pocket XR 无线串流显示", NotificationManager.IMPORTANCE_LOW).apply {
                setShowBadge(false)
                setSound(null, null)
                enableVibration(false)
            },
        )
        val openIntent = PendingIntent.getActivity(
            this,
            21,
            Intent(this, InDisplayActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val stopIntent = PendingIntent.getService(
            this,
            22,
            Intent(this, StreamInKeepAliveService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        return Notification.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle("Pocket XR 无线串流显示运行中")
            .setContentText("已锁定低延迟 WiFi 与眼镜 IMU 回传")
            .setContentIntent(openIntent)
            .addAction(Notification.Action.Builder(null, "停止", stopIntent).build())
            .setCategory(Notification.CATEGORY_SERVICE)
            .setOnlyAlertOnce(true)
            .setOngoing(true)
            .build()
    }

    companion object {
        private const val TAG = "StreamInKeepAlive"
        private const val CHANNEL_ID = "stream_display"
        private const val NOTIFICATION_ID = 42
        private const val ACTION_START = "com.hayeco.flipspaces.streamin.START"
        private const val ACTION_STOP = "com.hayeco.flipspaces.streamin.STOP"

        @Volatile
        var onStopRequested: (() -> Unit)? = null

        @Volatile
        private var activeInstance: StreamInKeepAliveService? = null

        @Volatile
        private var streamingActive: Boolean = false

        fun setStreamingActive(active: Boolean) {
            if (streamingActive == active) return
            streamingActive = active
            activeInstance?.syncWifiLock()
        }

        fun start(context: Context) {
            runCatching {
                context.startForegroundService(Intent(context, StreamInKeepAliveService::class.java).setAction(ACTION_START))
            }.onFailure {
                Log.w(TAG, "StreamInKeepAliveService.start failed: ${it.message}")
            }
        }

        fun stop(context: Context) {
            runCatching { context.stopService(Intent(context, StreamInKeepAliveService::class.java)) }
        }
    }
}
