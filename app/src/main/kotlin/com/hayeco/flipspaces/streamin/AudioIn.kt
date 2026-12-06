package com.hayeco.flipspaces.streamin

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.os.Process
import android.util.Log
import com.hayeco.flipspaces.streamlink.StreamOpus
import com.hayeco.flipspaces.streamlink.Wire
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.TimeUnit

/**
 * 1.6.66 / 1.7.1: Edge S Pro（显示端）的低延迟音频播放器。
 * - 支持 RFC 2198 Opus RED 带内上一帧真无损冗余恢复 + 超时 PLC 抖动掩蔽；
 * - 严格按序号过滤超时迟到包（`seq <= lastSeq`），根治 PLC 后迟到包重音问题，同时兼容旧版纯 Opus 与 PCM。
 */
class AudioIn(val useOpus: Boolean = false) {
    private class AudioChunk(val seq: Int, val data: ByteArray, val audioMode: Int)

    @Volatile private var closed = false
    @Volatile private var seqResetPending = false
    private val queue = ArrayBlockingQueue<AudioChunk>(MAX_QUEUE)
    private var track: AudioTrack? = null
    private var opusDecoder: StreamOpus.Decoder? = null
    private var worker: Thread? = null

    fun start(): Boolean {
        val dec = if (useOpus && StreamOpus.available) {
            StreamOpus.Decoder(Wire.AUDIO_SAMPLE_RATE, Wire.AUDIO_CHANNELS).takeIf { it.isReady }
        } else {
            null
        }
        opusDecoder = dec

        val minBuf = AudioTrack.getMinBufferSize(
            Wire.AUDIO_SAMPLE_RATE,
            AudioFormat.CHANNEL_OUT_STEREO,
            AudioFormat.ENCODING_PCM_16BIT,
        ).coerceAtLeast(Wire.AUDIO_OPUS_PCM_BYTES * 4)

        val t = runCatching {
            AudioTrack.Builder()
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                        .build(),
                )
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setSampleRate(Wire.AUDIO_SAMPLE_RATE)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_STEREO)
                        .build(),
                )
                .setBufferSizeInBytes(minBuf * 4)
                .setTransferMode(AudioTrack.MODE_STREAM)
                .build()
        }.onFailure {
            Log.w(TAG, "AudioTrack init failed: ${it.message}")
        }.getOrNull()
        if (t == null) {
            dec?.close()
            opusDecoder = null
            return false
        }

        if (t.state != AudioTrack.STATE_INITIALIZED) {
            runCatching { t.release() }
            dec?.close()
            opusDecoder = null
            return false
        }
        track = t
        runCatching { t.play() }.onFailure {
            runCatching { t.release() }
            track = null
            dec?.close()
            opusDecoder = null
            return false
        }

        worker = Thread({
            Process.setThreadPriority(Process.THREAD_PRIORITY_AUDIO)
            val pcmBuf = ByteArray(Wire.AUDIO_OPUS_PCM_BYTES)
            var lastSeq = Int.MIN_VALUE
            var activeOpus = false
            var plcStreak = 0
            var prebuffering = true
            var firstWaitNs = 0L
            while (!closed) {
                if (seqResetPending) {
                    seqResetPending = false
                    lastSeq = Int.MIN_VALUE
                    plcStreak = 0
                    prebuffering = true
                    firstWaitNs = 0L
                }
                if (prebuffering) {
                    val qLen = queue.size
                    if (qLen == 0) {
                        firstWaitNs = 0L
                        Thread.sleep(10L)
                        continue
                    }
                    if (qLen < PREBUFFER_FRAMES) {
                        if (firstWaitNs == 0L) firstWaitNs = System.nanoTime()
                        if (System.nanoTime() - firstWaitNs < PREBUFFER_MAX_WAIT_NS) {
                            Thread.sleep(8L)
                            continue
                        }
                    }
                    prebuffering = false
                    firstWaitNs = 0L
                }
                while (queue.size > TRIM_QUEUE_HIGH) {
                    queue.poll()
                }
                val chunk = runCatching { queue.poll(POLL_TIMEOUT_MS, TimeUnit.MILLISECONDS) }.getOrNull()
                if (closed) break
                if (chunk == null) {
                    if (activeOpus && dec != null && plcStreak < MAX_PLC_FRAMES) {
                        val samples = dec.decode(null, 0, pcmBuf, Wire.AUDIO_OPUS_FRAME_SAMPLES, decodeFec = false)
                        if (samples > 0) {
                            runCatching { t.write(pcmBuf, 0, samples * Wire.AUDIO_CHANNELS * 2, AudioTrack.WRITE_BLOCKING) }
                            plcStreak++
                        }
                    } else if (plcStreak >= MAX_PLC_FRAMES) {
                        prebuffering = true
                        firstWaitNs = 0L
                    }
                    continue
                }
                if (chunk.audioMode != 0 && !shouldPlayAudioSeq(lastSeq, chunk.seq)) {
                    // 仅对 Opus/RED 丢弃过期迟到重复包；PCM/兼容流 seq 恒为 0 不拦截
                    continue
                }
                plcStreak = 0
                if (chunk.audioMode == Wire.AUDIO_FLAG_OPUS_RED && dec != null) {
                    activeOpus = true
                    val gap = if (lastSeq == Int.MIN_VALUE || chunk.seq <= lastSeq) 1 else (chunk.seq - lastSeq)
                    val red = parseRedPacket(chunk.data, chunk.data.size)
                    if (red != null) {
                        val (curOff, curLen, prevOff, prevLen) = red
                        if (gap > 2) {
                            val plcSamples = dec.decode(null, 0, pcmBuf, Wire.AUDIO_OPUS_FRAME_SAMPLES, decodeFec = false)
                            if (plcSamples > 0) {
                                runCatching { t.write(pcmBuf, 0, plcSamples * Wire.AUDIO_CHANNELS * 2, AudioTrack.WRITE_BLOCKING) }
                            }
                        }
                        if (gap >= 2 && prevLen > 0) {
                            val recSamples = dec.decode(
                                chunk.data,
                                prevLen,
                                pcmBuf,
                                Wire.AUDIO_OPUS_FRAME_SAMPLES,
                                decodeFec = false,
                                opusOffset = prevOff,
                            )
                            if (recSamples > 0) {
                                runCatching { t.write(pcmBuf, 0, recSamples * Wire.AUDIO_CHANNELS * 2, AudioTrack.WRITE_BLOCKING) }
                            }
                        }
                        val curSamples = dec.decode(
                            chunk.data,
                            curLen,
                            pcmBuf,
                            Wire.AUDIO_OPUS_FRAME_SAMPLES,
                            decodeFec = false,
                            opusOffset = curOff,
                        )
                        if (curSamples > 0) {
                            runCatching { t.write(pcmBuf, 0, curSamples * Wire.AUDIO_CHANNELS * 2, AudioTrack.WRITE_BLOCKING) }
                        }
                        lastSeq = chunk.seq
                    }
                } else if (chunk.audioMode == Wire.AUDIO_FLAG_OPUS && dec != null) {
                    activeOpus = true
                    val samples = dec.decode(chunk.data, chunk.data.size, pcmBuf, Wire.AUDIO_OPUS_FRAME_SAMPLES, decodeFec = false)
                    if (samples > 0) {
                        runCatching { t.write(pcmBuf, 0, samples * Wire.AUDIO_CHANNELS * 2, AudioTrack.WRITE_BLOCKING) }
                    }
                    lastSeq = chunk.seq
                } else if (chunk.audioMode == 0) {
                    activeOpus = false
                    runCatching { t.write(chunk.data, 0, chunk.data.size, AudioTrack.WRITE_BLOCKING) }
                    lastSeq = chunk.seq
                }
            }
        }, "stream-audio-in").apply { start() }

        Log.i(TAG, "AudioIn started (${Wire.AUDIO_SAMPLE_RATE}Hz stereo, ${if (dec != null) "Opus RED+PLC" else "PCM"})")
        return true
    }

    fun feed(seq: Int, data: ByteArray, audioMode: Int) {
        if (closed || data.isEmpty()) return
        val chunk = AudioChunk(seq, data, audioMode)
        if (!queue.offer(chunk)) {
            queue.poll()
            queue.offer(chunk)
        }
    }

    fun feed(seq: Int, data: ByteArray, isOpus: Boolean) =
        feed(seq, data, if (isOpus) Wire.AUDIO_FLAG_OPUS else 0)

    fun resetSequence() {
        queue.clear()
        seqResetPending = true
    }

    fun feed(pcm: ByteArray) = feed(0, pcm, 0)

    fun close() {
        if (closed) return
        closed = true
        queue.clear()
        runCatching { track?.pause() }
        runCatching { track?.flush() }
        runCatching { track?.stop() }
        runCatching { worker?.join(300) }
        worker = null
        runCatching { track?.release() }
        track = null
        runCatching { opusDecoder?.close() }
        opusDecoder = null
    }

    companion object {
        private const val TAG = "StreamAudioIn"
        private const val MAX_QUEUE = 24
        private const val PREBUFFER_FRAMES = 4
        private const val TRIM_QUEUE_HIGH = 12
        private const val PREBUFFER_MAX_WAIT_NS = 80_000_000L
        private const val POLL_TIMEOUT_MS = 45L
        private const val MAX_PLC_FRAMES = 3

        internal data class RedSlice(val curOff: Int, val curLen: Int, val prevOff: Int, val prevLen: Int)

        internal fun shouldPlayAudioSeq(lastSeq: Int, seq: Int): Boolean =
            lastSeq == Int.MIN_VALUE || seq > lastSeq || (lastSeq - seq) > 50

        internal fun parseRedPacket(data: ByteArray, size: Int): RedSlice? {
            if (size < 3 || size > data.size) return null
            val curLen = (data[0].toInt() and 0xFF) or ((data[1].toInt() and 0xFF) shl 8)
            if (curLen <= 0 || 2 + curLen > size) return null
            val prevOff = 2 + curLen
            val prevLen = size - prevOff
            return RedSlice(curOff = 2, curLen = curLen, prevOff = prevOff, prevLen = prevLen)
        }
    }
}
