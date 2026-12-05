package com.hayeco.flipspaces.streamout

import android.annotation.SuppressLint
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioPlaybackCaptureConfiguration
import android.media.AudioRecord
import android.media.projection.MediaProjection
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.util.Log
import com.hayeco.flipspaces.streamlink.Wire

/**
 * 1.6.66 / 1.6.68: 一加 11（计算端）的低延迟系统音频采集器。
 * - 跟随整个 [StreamOut] 会话保活，断线重连/切分辨率期间不断开内录（仅暂停 [sendingEnabled]），符合 Android 14+ MediaProjection 限制；
 * - 注册 [MediaProjection.Callback]，当系统收回授权时安全停止采集。
 */
class AudioOut(
    private val projection: MediaProjection,
    private val onAudio: (pcm: ByteArray, length: Int, ptsMs: Long) -> Unit,
    private val onError: (String) -> Unit = {},
) {
    @Volatile private var closed = false
    @Volatile var sendingEnabled: Boolean = true
    private var recorder: AudioRecord? = null
    private var worker: Thread? = null
    private var callbackRegistered = false

    private val projCallback = object : MediaProjection.Callback() {
        override fun onStop() {
            Log.i(TAG, "MediaProjection revoked by system; closing AudioOut")
            onError("系统内录授权已结束")
            close()
        }
    }

    @SuppressLint("MissingPermission")
    fun start(): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            onError("AudioPlaybackCapture requires Android 10+")
            return false
        }
        runCatching {
            projection.registerCallback(projCallback, Handler(Looper.getMainLooper()))
            callbackRegistered = true
        }

        val rec = runCatching {
            val captureCfg = AudioPlaybackCaptureConfiguration.Builder(projection)
                .addMatchingUsage(AudioAttributes.USAGE_MEDIA)
                .addMatchingUsage(AudioAttributes.USAGE_GAME)
                .addMatchingUsage(AudioAttributes.USAGE_UNKNOWN)
                .build()
            val fmt = AudioFormat.Builder()
                .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                .setSampleRate(Wire.AUDIO_SAMPLE_RATE)
                .setChannelMask(AudioFormat.CHANNEL_IN_STEREO)
                .build()
            val minBuf = AudioRecord.getMinBufferSize(
                Wire.AUDIO_SAMPLE_RATE,
                AudioFormat.CHANNEL_IN_STEREO,
                AudioFormat.ENCODING_PCM_16BIT,
            ).coerceAtLeast(Wire.AUDIO_FRAME_BYTES * 4)
            AudioRecord.Builder()
                .setAudioFormat(fmt)
                .setBufferSizeInBytes(minBuf * 2)
                .setAudioPlaybackCaptureConfig(captureCfg)
                .build()
        }.onFailure {
            Log.w(TAG, "AudioRecord init failed: ${it.message}")
            onError("音频采集初始化失败：${it.message}")
        }.getOrNull() ?: return false

        if (rec.state != AudioRecord.STATE_INITIALIZED) {
            runCatching { rec.release() }
            onError("音频采集器未就绪（需录音权限或应用允许内录）")
            return false
        }
        recorder = rec
        runCatching { rec.startRecording() }.onFailure {
            runCatching { rec.release() }
            recorder = null
            onError("音频启动失败：${it.message}")
            return false
        }

        worker = Thread({
            Process.setThreadPriority(Process.THREAD_PRIORITY_AUDIO)
            val buf = ByteArray(Wire.AUDIO_FRAME_BYTES)
            while (!closed) {
                val n = runCatching { rec.read(buf, 0, buf.size, AudioRecord.READ_BLOCKING) }.getOrElse { -1 }
                if (closed) break
                if (n > 0) {
                    if (sendingEnabled) {
                        val copy = buf.copyOf(n)
                        runCatching { onAudio(copy, n, System.nanoTime() / 1_000_000L) }
                    }
                } else if (n < 0) {
                    Log.w(TAG, "AudioRecord read error: $n")
                    break
                }
            }
        }, "stream-audio-out").apply { start() }

        Log.i(TAG, "AudioOut started (${Wire.AUDIO_SAMPLE_RATE}Hz stereo, ${Wire.AUDIO_FRAME_BYTES}B chunks)")
        return true
    }

    fun close() {
        if (closed) return
        closed = true
        sendingEnabled = false
        if (callbackRegistered) {
            runCatching { projection.unregisterCallback(projCallback) }
            callbackRegistered = false
        }
        runCatching { recorder?.stop() }
        runCatching { recorder?.release() }
        recorder = null
        runCatching { worker?.join(300) }
        worker = null
    }

    companion object {
        private const val TAG = "StreamAudioOut"
    }
}
