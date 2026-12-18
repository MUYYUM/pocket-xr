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
import com.hayeco.flipspaces.streamlink.StreamOpus
import com.hayeco.flipspaces.streamlink.Wire

/**
 * 1.6.66 / 1.7.1: 一加 11（计算端）的低延迟系统音频采集器。
 * - 优先使用 48kHz 10ms 立体声 CELT Opus + RFC 2198 RED 带内上一帧冗余（兼顾 2.5ms 极低编码延迟与单包丢包真无损恢复）；
 * - 不可用或对端不兼容时回退 5ms 裸 PCM；
 * - 跟随整个 [StreamOut] 会话保活，注册 [MediaProjection.Callback] 在系统收回授权时安全关闭。
 */
class AudioOut(
    private val projection: MediaProjection,
    private val useOpus: Boolean = false,
    initialAntiLeakGain: Boolean = false,
    private val onAudio: (data: ByteArray, length: Int, ptsMs: Long, audioMode: Int) -> Unit,
    private val onError: (String) -> Unit = {},
    private val onSilenceChanged: (Boolean) -> Unit = {},
) {
    @Volatile private var closed = false
    @Volatile var sendingEnabled: Boolean = true
    @Volatile var antiLeakGainEnabled: Boolean = initialAntiLeakGain
    @Volatile var isSilentWarning: Boolean = false
        private set
    var activeOpus: Boolean = false
        private set
    private var recorder: AudioRecord? = null
    private var opusEncoder: StreamOpus.Encoder? = null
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

        val enc = if (useOpus && StreamOpus.available) {
            StreamOpus.Encoder(Wire.AUDIO_SAMPLE_RATE, Wire.AUDIO_CHANNELS, bitrateBps = 128_000).takeIf { it.isReady }
        } else {
            null
        }
        opusEncoder = enc
        activeOpus = enc != null
        val chunkBytes = if (enc != null) Wire.AUDIO_OPUS_PCM_BYTES else Wire.AUDIO_FRAME_BYTES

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
            ).coerceAtLeast(chunkBytes * 4)
            AudioRecord.Builder()
                .setAudioFormat(fmt)
                .setBufferSizeInBytes(minBuf * 2)
                .setAudioPlaybackCaptureConfig(captureCfg)
                .build()
        }.onFailure {
            Log.w(TAG, "AudioRecord init failed: ${it.message}")
            onError("音频采集初始化失败：${it.message}")
        }.getOrNull()
        if (rec == null) {
            enc?.close()
            opusEncoder = null
            activeOpus = false
            return false
        }

        if (rec.state != AudioRecord.STATE_INITIALIZED) {
            runCatching { rec.release() }
            enc?.close()
            opusEncoder = null
            activeOpus = false
            onError("音频采集器未就绪（需录音权限或应用允许内录）")
            return false
        }
        recorder = rec
        runCatching { rec.startRecording() }.onFailure {
            runCatching { rec.release() }
            recorder = null
            enc?.close()
            opusEncoder = null
            activeOpus = false
            onError("音频启动失败：${it.message}")
            return false
        }

        worker = Thread({
            Process.setThreadPriority(Process.THREAD_PRIORITY_AUDIO)
            val buf = ByteArray(chunkBytes)
            val curOpus = if (enc != null) ByteArray(MAX_OPUS_BYTES) else ByteArray(0)
            val prevOpus = if (enc != null) ByteArray(MAX_OPUS_BYTES) else ByteArray(0)
            val redOut = if (enc != null) ByteArray(2 + MAX_OPUS_BYTES * 2) else ByteArray(0)
            var prevLen = 0
            var silentStartMs = 0L
            var silentStreak = 0
            var agcGain = 1.0f
            while (!closed) {
                val n = readFullyBlocking(rec, buf, chunkBytes)
                if (closed) break
                if (n > 0) {
                    val nowMs = System.currentTimeMillis()
                    if (sendingEnabled) {
                        val hasSignal = hasAudioSignal(buf, n)
                        if (hasSignal) {
                            silentStartMs = 0L
                            silentStreak = 0
                            if (isSilentWarning) {
                                isSilentWarning = false
                                runCatching { onSilenceChanged(false) }
                            }
                        } else {
                            silentStreak++
                            if (silentStartMs == 0L) silentStartMs = nowMs
                            if (!isSilentWarning && nowMs - silentStartMs >= SILENCE_WARN_MS) {
                                isSilentWarning = true
                                runCatching { onSilenceChanged(true) }
                            }
                        }
                        if (shouldSuppressSilence(hasSignal, silentStreak)) {
                            prevLen = 0
                            continue
                        }
                        agcGain = if (antiLeakGainEnabled) applyAntiLeakGain(buf, n, agcGain) else 1.0f
                        val pts = System.nanoTime() / 1_000_000L
                        if (enc != null && n == chunkBytes) {
                            val encodedLen = enc.encode(buf, 0, Wire.AUDIO_OPUS_FRAME_SAMPLES, curOpus)
                            if (encodedLen > 0) {
                                // RFC 2198 RED: [curLen(2B)] + [curOpus] + [prevOpus]
                                redOut[0] = (encodedLen and 0xFF).toByte()
                                redOut[1] = ((encodedLen ushr 8) and 0xFF).toByte()
                                System.arraycopy(curOpus, 0, redOut, 2, encodedLen)
                                val redTotal = 2 + encodedLen + prevLen
                                if (prevLen > 0) {
                                    System.arraycopy(prevOpus, 0, redOut, 2 + encodedLen, prevLen)
                                }
                                runCatching { onAudio(redOut, redTotal, pts, Wire.AUDIO_FLAG_OPUS_RED) }
                                System.arraycopy(curOpus, 0, prevOpus, 0, encodedLen)
                                prevLen = encodedLen
                            }
                        } else if (enc == null) {
                            runCatching { onAudio(buf, n, pts, 0) }
                        }
                    } else {
                        silentStartMs = 0L
                        silentStreak = 0
                        if (isSilentWarning) {
                            isSilentWarning = false
                            runCatching { onSilenceChanged(false) }
                        }
                    }
                } else if (n < 0) {
                    Log.w(TAG, "AudioRecord read error: $n")
                    break
                }
            }
        }, "stream-audio-out").apply { start() }

        Log.i(TAG, "AudioOut started (${Wire.AUDIO_SAMPLE_RATE}Hz stereo, ${if (activeOpus) "Opus 96k RED" else "PCM ${chunkBytes}B"})")
        return true
    }

    private fun readFullyBlocking(rec: AudioRecord, dst: ByteArray, targetBytes: Int): Int {
        var total = 0
        while (total < targetBytes && !closed) {
            val n = runCatching { rec.read(dst, total, targetBytes - total, AudioRecord.READ_BLOCKING) }.getOrElse { -1 }
            if (n <= 0) return if (total > 0) total else n
            total += n
        }
        return total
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
        runCatching { worker?.join(300) }
        worker = null
        runCatching { recorder?.release() }
        recorder = null
        runCatching { opusEncoder?.close() }
        opusEncoder = null
        activeOpus = false
    }

    companion object {
        private const val TAG = "StreamAudioOut"
        private const val MAX_OPUS_BYTES = 800
        private const val SILENCE_WARN_MS = 5_000L
        internal const val DTX_SILENT_FRAMES = 25

        /** 2.9.0 Audio DTX: suppress Opus CPU & UDP TX once 250ms of trailing silence has cleared AudioIn. */
        internal fun shouldSuppressSilence(hasSignal: Boolean, silentStreak: Int): Boolean =
            !hasSignal && silentStreak >= DTX_SILENT_FRAMES

        internal fun hasAudioSignal(pcmLe16: ByteArray, length: Int): Boolean {
            val end = minOf(length, pcmLe16.size) and 1.inv()
            var i = 0
            while (i < end) {
                val sample = ((pcmLe16[i].toInt() and 0xFF) or (pcmLe16[i + 1].toInt() shl 8)).toShort().toInt()
                if (sample > 4 || sample < -4) return true
                i += 2
            }
            return false
        }

        /**
         * Allocation-free soft-limiter AGC for anti-leak low speaker volume mode.
         * Boosts quiet phone-step-1 capture up toward normal loudness while softly limiting peaks without int16 wrap.
         */
        internal fun applyAntiLeakGain(pcmLe16: ByteArray, length: Int, currentGain: Float): Float {
            val end = minOf(length, pcmLe16.size) and 1.inv()
            if (end < 2) return currentGain.coerceIn(1.0f, MAX_ANTI_LEAK_GAIN)
            var peak = 0
            var sumSq = 0.0
            var count = 0
            var i = 0
            while (i < end) {
                val s = ((pcmLe16[i].toInt() and 0xFF) or (pcmLe16[i + 1].toInt() shl 8)).toShort().toInt()
                val a = kotlin.math.abs(s)
                if (a > peak) peak = a
                sumSq += s.toDouble() * s.toDouble()
                count++
                i += 2
            }
            if (peak <= 2 || count == 0) {
                return (1.0f + (currentGain.coerceIn(1.0f, MAX_ANTI_LEAK_GAIN) - 1.0f) * 0.90f)
            }
            val rms = kotlin.math.sqrt(sumSq / count).toFloat().coerceAtLeast(1f)
            val targetFromRms = (7000f / rms).coerceIn(1.0f, MAX_ANTI_LEAK_GAIN)
            val maxSafeGain = (29000f / peak.toFloat()).coerceIn(1.0f, MAX_ANTI_LEAK_GAIN)
            val desired = minOf(targetFromRms, maxSafeGain)
            val prev = currentGain.coerceIn(1.0f, MAX_ANTI_LEAK_GAIN)
            val nextGain = if (desired < prev) {
                prev * 0.70f + desired * 0.30f
            } else {
                prev * 0.94f + desired * 0.06f
            }.coerceIn(1.0f, MAX_ANTI_LEAK_GAIN)

            i = 0
            while (i < end) {
                val s = ((pcmLe16[i].toInt() and 0xFF) or (pcmLe16[i + 1].toInt() shl 8)).toShort().toInt()
                val scaled = s * nextGain
                val absV = kotlin.math.abs(scaled)
                val limited = if (absV > 26000f) {
                    val over = (absV - 26000f) / 6767.0
                    val soft = 26000f + (6767.0 * kotlin.math.tanh(over)).toFloat()
                    if (scaled >= 0f) soft else -soft
                } else {
                    scaled
                }
                val out = kotlin.math.round(limited).toInt().coerceIn(-32767, 32767)
                pcmLe16[i] = (out and 0xFF).toByte()
                pcmLe16[i + 1] = ((out ushr 8) and 0xFF).toByte()
                i += 2
            }
            return nextGain
        }

        private const val MAX_ANTI_LEAK_GAIN = 6.0f
    }
}
