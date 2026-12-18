package com.hayeco.flipspaces.streamout

import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.MediaFormat
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.net.wifi.WifiManager
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.util.Log
import com.hayeco.flipspaces.R
import com.hayeco.flipspaces.TrackpadActivity
import com.hayeco.flipspaces.streamlink.P2pLink
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/**
 * 1.6.66: 一加 11 串流主机后台保活前台服务。
 * 持有 [StreamOut] 与 [P2pLink] 生命周期，避免切去触控板 ([TrackpadActivity]) 或按返回键时串流中断。
 * 若启用无线音频，严格按照 Android 14+ 规范先 `startForeground(..., MEDIA_PROJECTION)` 再获取 `MediaProjection`。
 */
class StreamOutService : Service(), StreamOut.Listener {

    private var streamOut: StreamOut? = null
    private var p2pLink: P2pLink? = null
    private var wifiLock: WifiManager.WifiLock? = null
    private var wakeLock: PowerManager.WakeLock? = null
    private var savedMusicVolume: Int? = null

    private fun applyAntiLeakSpeakerVolume(enable: Boolean) {
        if (!enable) {
            restoreSpeakerVolume()
            return
        }
        runCatching {
            val am = getSystemService(android.media.AudioManager::class.java) ?: return
            if (savedMusicVolume == null) {
                savedMusicVolume = am.getStreamVolume(android.media.AudioManager.STREAM_MUSIC)
            }
            val minAudibleStep = maxOf(2, am.getStreamMaxVolume(android.media.AudioManager.STREAM_MUSIC) / 6)
                .coerceAtMost(am.getStreamMaxVolume(android.media.AudioManager.STREAM_MUSIC).coerceAtLeast(1))
            am.setStreamVolume(android.media.AudioManager.STREAM_MUSIC, minAudibleStep, 0)
        }.onFailure { Log.w(TAG, "Anti-leak volume adjust skipped: ${it.message}") }
    }

    private fun restoreSpeakerVolume() {
        val prev = savedMusicVolume ?: return
        savedMusicVolume = null
        runCatching {
            val am = getSystemService(android.media.AudioManager::class.java) ?: return
            am.setStreamVolume(android.media.AudioManager.STREAM_MUSIC, prev, 0)
        }.onFailure { Log.w(TAG, "Restore speaker volume skipped: ${it.message}") }
    }

    private fun acquireLocks() {
        if (wifiLock == null) {
            runCatching {
                val wm = applicationContext.getSystemService(WifiManager::class.java)
                val lock = wm.createWifiLock(WifiManager.WIFI_MODE_FULL_LOW_LATENCY, "PocketXR:StreamOut")
                lock.setReferenceCounted(false)
                lock.acquire()
                wifiLock = lock
            }.onFailure { Log.w(TAG, "WifiLock acquire skipped: ${it.message}") }
        }
        if (wakeLock == null) {
            runCatching {
                val pm = getSystemService(PowerManager::class.java)
                val lock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "PocketXR:StreamOutWake")
                lock.setReferenceCounted(false)
                lock.acquire(8 * 60 * 60 * 1000L)
                wakeLock = lock
            }.onFailure { Log.w(TAG, "WakeLock acquire skipped: ${it.message}") }
        }
        _state.update { it.copy(wifiLockHeld = wifiLock?.isHeld == true) }
    }

    private fun releaseLocks() {
        runCatching { wifiLock?.takeIf { it.isHeld }?.release() }
        wifiLock = null
        runCatching { wakeLock?.takeIf { it.isHeld }?.release() }
        wakeLock = null
        _state.update { it.copy(wifiLockHeld = false) }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                stopAll()
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_P2P_JOIN -> {
                val fgOk = startForegroundCompat(withProjection = false, text = "正在建立 WiFi Direct 连接…")
                if (!fgOk) {
                    stopSelf()
                    return START_NOT_STICKY
                }
                startP2pJoinInternal()
                return START_NOT_STICKY
            }
            ACTION_START -> {
                val host = intent.getStringExtra(EXTRA_HOST).orEmpty().trim()
                if (host.isEmpty()) {
                    stopSelf()
                    return START_NOT_STICKY
                }
                val preferHevc = intent.getBooleanExtra(EXTRA_HEVC, true)
                val prefer10Bit = intent.getBooleanExtra(EXTRA_HEVC_10BIT, false)
                val enableFec = intent.getBooleanExtra(EXTRA_FEC, true)
                val wantAudio = intent.getBooleanExtra(EXTRA_AUDIO, false)
                val streamPrefs = getSharedPreferences(PREFS_NAME, MODE_PRIVATE)
                if (!streamPrefs.getBoolean(KEY_AUDIO_ANTI_LEAK_MIGRATED_260, false)) {
                    streamPrefs.edit()
                        .putBoolean(KEY_AUDIO_ANTI_LEAK, false)
                        .putBoolean(KEY_AUDIO_ANTI_LEAK_MIGRATED_260, true)
                        .apply()
                }
                val audioAntiLeak = intent.getBooleanExtra(
                    EXTRA_AUDIO_ANTI_LEAK,
                    streamPrefs.getBoolean(KEY_AUDIO_ANTI_LEAK, false),
                )
                val resMode = StreamOut.ResolutionMode.fromKey(intent.getStringExtra(EXTRA_RES_MODE))
                val qualityPreset = StreamOut.QualityPreset.fromKey(intent.getStringExtra(EXTRA_QUALITY))
                val targetFps = intent.getIntExtra(EXTRA_FPS, 60).coerceIn(30, 120)
                val ecoMode = intent.getBooleanExtra(EXTRA_ECO_MODE, streamPrefs.getBoolean(KEY_ECO_MODE, false))
                val projCode = intent.getIntExtra(EXTRA_PROJ_CODE, Activity.RESULT_CANCELED)
                val projData = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    intent.getParcelableExtra(EXTRA_PROJ_DATA, Intent::class.java)
                } else {
                    @Suppress("DEPRECATION")
                    intent.getParcelableExtra(EXTRA_PROJ_DATA)
                }

                val hasProjGrant = wantAudio && projCode == Activity.RESULT_OK && projData != null
                var fgWithProj = hasProjGrant
                val fgOk = startForegroundCompat(withProjection = hasProjGrant, text = "无线串流主机已启动 ($host)")
                if (!fgOk && hasProjGrant) {
                    // 回退纯 CONNECTED_DEVICE（仅画面），避免 ForegroundServiceSecurityException
                    fgWithProj = false
                    if (!startForegroundCompat(withProjection = false, text = "无线串流主机已启动（仅画面）")) {
                        appendLog("前台服务启动失败，请在系统设置中允许通知与前台权限")
                        stopSelf()
                        return START_NOT_STICKY
                    }
                    appendLog("媒体投屏前台权限受限，已自动回退为仅画面串流")
                } else if (!fgOk) {
                    appendLog("前台服务启动失败，请允许通知权限")
                    stopSelf()
                    return START_NOT_STICKY
                }

                var projection: MediaProjection? = null
                if (fgWithProj && projData != null) {
                    projection = runCatching {
                        val mpm = getSystemService(MediaProjectionManager::class.java)
                        mpm.getMediaProjection(projCode, projData)
                    }.onFailure {
                        appendLog("获取系统内录授权失败，已继续纯画面串流：${it.message}")
                    }.getOrNull()
                }

                startStreamInternal(host, preferHevc, prefer10Bit, resMode, qualityPreset, targetFps, enableFec, projection, audioAntiLeak, ecoMode)
                return START_NOT_STICKY
            }
        }
        return START_NOT_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        stopAll()
        super.onDestroy()
    }

    private fun startStreamInternal(
        host: String,
        preferHevc: Boolean,
        prefer10Bit: Boolean,
        resMode: StreamOut.ResolutionMode,
        qualityPreset: StreamOut.QualityPreset,
        targetFps: Int,
        enableFec: Boolean,
        projection: MediaProjection?,
        audioAntiLeak: Boolean = true,
        ecoMode: Boolean = false,
    ) {
        streamOut?.close(finishSpace = false)
        activeInstance = this
        acquireLocks()
        probeCodecsAsync()
        val headTrack = getSharedPreferences(PREFS_NAME, MODE_PRIVATE).getBoolean(KEY_HEAD_TRACKING, true)
        com.hayeco.flipspaces.spatial.SpaceStore(this).ecoPowerMode = ecoMode
        if (projection != null && audioAntiLeak) {
            applyAntiLeakSpeakerVolume(true)
        } else {
            restoreSpeakerVolume()
        }
        _state.update {
            it.copy(
                running = true,
                host = host,
                p2pNeedsAudioConfirm = false,
                resolutionMode = resMode,
                headTrackingEnabled = headTrack,
                audioAntiLeakEnabled = audioAntiLeak,
                ecoMode = ecoMode,
                stats = StreamOut.Stats(connected = false, targetFps = targetFps, fecOn = enableFec, audioOn = projection != null),
            )
        }
        appendLog(
            "connecting $host (${if (preferHevc) (if (!ecoMode && prefer10Bit) "HEVC 10bit" else "HEVC") else "AVC"}, " +
                "${resMode.label}, ${qualityPreset.label}, ${targetFps}fps, FEC=$enableFec, Audio=${projection != null}, Eco=$ecoMode)...",
        )
        val out = StreamOut(
            context = this,
            host = host,
            pairCode = PAIR_CODE,
            fps = targetFps,
            preferHevc = preferHevc,
            resolutionMode = resMode,
            qualityPreset = qualityPreset,
            enableFec = enableFec,
            prefer10Bit = prefer10Bit,
            mediaProjection = projection,
            autoReconnect = true,
            initialHeadTracking = headTrack,
            initialAudioAntiLeak = audioAntiLeak,
            initialEcoMode = ecoMode,
        ).also { it.listener = this }
        streamOut = out
        out.start()
    }

    private fun startP2pJoinInternal() {
        p2pLink?.close()
        val link = P2pLink(this)
        p2pLink = link
        link.setListener(object : P2pLink.Listener {
            override fun onReady(host: String) {
                val prefs = getSharedPreferences(PREFS_NAME, MODE_PRIVATE)
                prefs.edit().putString(KEY_HOST, host).apply()
                val wantAudio = prefs.getBoolean(KEY_AUDIO, false)
                if (wantAudio) {
                    _state.update {
                        it.copy(
                            p2pHost = host,
                            p2pNeedsAudioConfirm = true,
                            p2pState = "P2P 就绪 ($host)，已启用音频，待授权内录…",
                        )
                    }
                    appendLog("P2P ready: GO=$host (已勾选音频，需前台弹窗授权)")
                } else {
                    _state.update { it.copy(p2pHost = host, p2pNeedsAudioConfirm = false, p2pState = "P2P 就绪：$host") }
                    appendLog("P2P ready: GO=$host")
                    if (streamOut == null) {
                        val hevc = prefs.getBoolean(KEY_HEVC, true)
                        val hevc10 = prefs.getBoolean(KEY_HEVC_10BIT, false)
                        val fec = prefs.getBoolean(KEY_FEC, true)
                        val res = StreamOut.ResolutionMode.fromKey(prefs.getString(KEY_RES_MODE, null))
                        val qual = StreamOut.QualityPreset.fromKey(prefs.getString(KEY_QUALITY, null))
                        val fps = prefs.getInt(KEY_FPS, 60)
                        val antiLeak = prefs.getBoolean(KEY_AUDIO_ANTI_LEAK, true)
                        val ecoMode = prefs.getBoolean(KEY_ECO_MODE, false)
                        startStreamInternal(host, hevc, hevc10, res, qual, fps, fec, null, antiLeak, ecoMode)
                    }
                }
            }

            override fun onState(text: String) {
                _state.update { it.copy(p2pState = text) }
                appendLog("P2P: $text")
            }

            override fun onFailed(text: String) {
                _state.update { it.copy(p2pState = "失败：$text") }
                appendLog("P2P failed: $text")
            }
        })
        link.join()
    }

    private fun stopAll() {
        streamOut?.close(finishSpace = true)
        streamOut = null
        activeInstance = null
        p2pLink?.close()
        p2pLink = null
        restoreSpeakerVolume()
        releaseLocks()
        _state.update {
            it.copy(
                running = false,
                p2pState = "",
                p2pNeedsAudioConfirm = false,
                stats = StreamOut.Stats(connected = false),
            )
        }
        appendLog("stream stopped")
    }

    override fun onText(text: String) {
        appendLog(text)
    }

    override fun onError(text: String) {
        appendLog("失败：$text")
        restoreSpeakerVolume()
        _state.update { it.copy(running = false, stats = StreamOut.Stats(connected = false)) }
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onStats(stats: StreamOut.Stats) {
        _state.update { it.copy(stats = stats) }
        if (stats.connected) {
            val batSuffix = if (stats.peerBatteryPct in 0..100) " | 显示端 ${stats.peerBatteryPct}%" else ""
            val imuLabel = if (stats.poseDirect) "POSE" else "IMU"
            val audioLabel = if (stats.audioOn) " | ${stats.audioCodec.uppercase()}" else ""
            val summary = "${stats.width}x${stats.height} ${stats.codec.uppercase()} ${stats.fps}/${stats.targetFps}fps (${stats.renderPath}) | " +
                "${"%.1f".format(stats.bitrateMbps)}M$audioLabel | $imuLabel ${stats.imuPackets}$batSuffix"
            val nm = getSystemService(NotificationManager::class.java)
            nm.notify(NOTIFICATION_ID, buildNotification(summary))
        }
    }

    private fun startForegroundCompat(withProjection: Boolean, text: String): Boolean {
        val fgType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && withProjection) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE or ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
        } else {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE
        }
        return runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(NOTIFICATION_ID, buildNotification(text), fgType)
            } else {
                startForeground(NOTIFICATION_ID, buildNotification(text))
            }
        }.onFailure {
            Log.w(TAG, "startForeground($fgType) failed: ${it.message}")
        }.isSuccess
    }

    private fun buildNotification(text: String): Notification {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, "Pocket XR 无线串流", NotificationManager.IMPORTANCE_LOW).apply {
                setShowBadge(false)
                setSound(null, null)
                enableVibration(false)
            },
        )
        val openHost = PendingIntent.getActivity(
            this,
            10,
            Intent(this, OutHostActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val openPad = PendingIntent.getActivity(
            this,
            11,
            Intent(this, TrackpadActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val stopPending = PendingIntent.getService(
            this,
            12,
            Intent(this, StreamOutService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        return Notification.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle("Pocket XR 无线串流主机")
            .setContentText(text)
            .setContentIntent(openHost)
            .addAction(Notification.Action.Builder(null, "打开触控板", openPad).build())
            .addAction(Notification.Action.Builder(null, "停止串流", stopPending).build())
            .setCategory(Notification.CATEGORY_SERVICE)
            .setOnlyAlertOnce(true)
            .setOngoing(true)
            .build()
    }

    private fun appendLog(line: String) {
        _state.update { prev ->
            val updated = (prev.logs + line).takeLast(MAX_LOG_LINES)
            prev.copy(logs = updated)
        }
    }

    data class HostUiState(
        val running: Boolean = false,
        val host: String = "",
        val p2pHost: String = "",
        val p2pNeedsAudioConfirm: Boolean = false,
        val p2pState: String = "",
        val wifiLockHeld: Boolean = false,
        val hevc3dSupported: Boolean? = null,
        val hevc2dSupported: Boolean? = null,
        val hevc10BitSupported: Boolean? = null,
        val resolutionMode: StreamOut.ResolutionMode = StreamOut.ResolutionMode.AUTO,
        val headTrackingEnabled: Boolean = true,
        val audioAntiLeakEnabled: Boolean = true,
        val ecoMode: Boolean = false,
        val stats: StreamOut.Stats = StreamOut.Stats(connected = false),
        val logs: List<String> = listOf("状态：未连接"),
    )

    companion object {
        private const val TAG = "StreamOutService"
        private const val CHANNEL_ID = "stream_host"
        private const val NOTIFICATION_ID = 41
        private const val MAX_LOG_LINES = 80
        private const val PAIR_CODE = "PXRLINK"

        const val PREFS_NAME = "stream_prefs"
        const val KEY_HOST = "last_host"
        const val KEY_HEVC = "prefer_hevc"
        const val KEY_HEVC_10BIT = "prefer_hevc_10bit"
        const val KEY_AUDIO = "prefer_audio"
        const val KEY_FEC = "enable_fec"
        const val KEY_RES_MODE = "resolution_mode"
        const val KEY_QUALITY = "quality_preset"
        const val KEY_FPS = "target_fps"
        const val KEY_HEAD_TRACKING = "host_head_tracking"
        const val KEY_AUDIO_ANTI_LEAK = "audio_anti_leak"
        const val KEY_AUDIO_ANTI_LEAK_MIGRATED_260 = "audio_anti_leak_migrated_260"
        const val KEY_ECO_MODE = "eco_power_mode"

        private const val ACTION_START = "com.hayeco.flipspaces.streamout.START"
        private const val ACTION_STOP = "com.hayeco.flipspaces.streamout.STOP"
        private const val ACTION_P2P_JOIN = "com.hayeco.flipspaces.streamout.P2P_JOIN"

        private const val EXTRA_HOST = "host"
        private const val EXTRA_HEVC = "hevc"
        private const val EXTRA_HEVC_10BIT = "hevc_10bit"
        private const val EXTRA_FEC = "fec"
        private const val EXTRA_AUDIO = "audio"
        private const val EXTRA_AUDIO_ANTI_LEAK = "audio_anti_leak"
        private const val EXTRA_RES_MODE = "res_mode"
        private const val EXTRA_QUALITY = "quality"
        private const val EXTRA_FPS = "fps"
        private const val EXTRA_ECO_MODE = "eco_mode"
        private const val EXTRA_PROJ_CODE = "proj_code"
        private const val EXTRA_PROJ_DATA = "proj_data"

        private val _state = MutableStateFlow(HostUiState())
        val state: StateFlow<HostUiState> = _state.asStateFlow()
        @Volatile private var probeStarted = false
        @Volatile private var activeInstance: StreamOutService? = null

        fun setResolutionModeLive(mode: StreamOut.ResolutionMode) {
            _state.update { it.copy(resolutionMode = mode) }
            activeInstance?.streamOut?.setResolutionModeLive(mode)
        }

        fun setHeadTrackingLive(enabled: Boolean) {
            _state.update { it.copy(headTrackingEnabled = enabled) }
            activeInstance?.streamOut?.setHeadTrackingEnabled(enabled)
        }

        fun recenterLive() {
            activeInstance?.streamOut?.triggerRecenter()
        }

        fun refreshIdrLive() {
            activeInstance?.streamOut?.triggerRefreshIdr()
        }

        fun setAudioAntiLeakLive(enabled: Boolean) {
            _state.update { it.copy(audioAntiLeakEnabled = enabled) }
            activeInstance?.apply {
                streamOut?.setAudioAntiLeak(enabled)
                if (_state.value.stats.audioOn) {
                    applyAntiLeakSpeakerVolume(enabled)
                } else if (!enabled) {
                    restoreSpeakerVolume()
                }
            }
        }

        fun setEcoPowerModeLive(context: Context, enabled: Boolean) {
            com.hayeco.flipspaces.spatial.SpaceStore(context.applicationContext).ecoPowerMode = enabled
            _state.update { it.copy(ecoMode = enabled) }
            activeInstance?.streamOut?.setEcoPowerModeLive(enabled)
        }

        fun probeCodecsAsync() {
            if (probeStarted) return
            probeStarted = true
            Thread({
                val hevc3d = EncoderOut.supportsMime(MediaFormat.MIMETYPE_VIDEO_HEVC, 3840, 1080)
                val hevc2d = EncoderOut.supportsMime(MediaFormat.MIMETYPE_VIDEO_HEVC, 1920, 1080)
                val hevc10 = EncoderOut.supportsHevc10Bit(3840, 1080)
                _state.update { it.copy(hevc3dSupported = hevc3d, hevc2dSupported = hevc2d, hevc10BitSupported = hevc10) }
            }, "stream-codec-probe").start()
        }

        fun startStream(
            context: Context,
            host: String,
            preferHevc: Boolean,
            enableFec: Boolean,
            resMode: StreamOut.ResolutionMode,
            qualityPreset: StreamOut.QualityPreset = StreamOut.QualityPreset.BALANCED,
            fps: Int = 60,
            wantAudio: Boolean,
            prefer10Bit: Boolean = false,
            projResultCode: Int = Activity.RESULT_CANCELED,
            projData: Intent? = null,
            audioAntiLeak: Boolean = false,
            ecoMode: Boolean = false,
        ) {
            val i = Intent(context, StreamOutService::class.java).apply {
                action = ACTION_START
                putExtra(EXTRA_HOST, host)
                putExtra(EXTRA_HEVC, preferHevc)
                putExtra(EXTRA_HEVC_10BIT, prefer10Bit)
                putExtra(EXTRA_FEC, enableFec)
                putExtra(EXTRA_AUDIO, wantAudio)
                putExtra(EXTRA_AUDIO_ANTI_LEAK, audioAntiLeak)
                putExtra(EXTRA_RES_MODE, resMode.key)
                putExtra(EXTRA_QUALITY, qualityPreset.key)
                putExtra(EXTRA_FPS, fps)
                putExtra(EXTRA_ECO_MODE, ecoMode)
                putExtra(EXTRA_PROJ_CODE, projResultCode)
                if (projData != null) putExtra(EXTRA_PROJ_DATA, projData)
            }
            context.startForegroundService(i)
        }

        fun startP2pJoin(context: Context) {
            val i = Intent(context, StreamOutService::class.java).apply { action = ACTION_P2P_JOIN }
            context.startForegroundService(i)
        }

        fun stopStream(context: Context) {
            val i = Intent(context, StreamOutService::class.java).apply { action = ACTION_STOP }
            runCatching { context.startService(i) }
        }
    }
}
