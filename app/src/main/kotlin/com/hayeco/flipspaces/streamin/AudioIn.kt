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
 * 1.6.66 / 1.7.0: Edge S Pro（显示端）的低延迟音频播放器。
 * - 支持 48kHz Opus 96kbps + In-Band FEC 单包丢包无感恢复 + PLC 抖动掩蔽，同时无缝兼容裸 PCM；
 * - 队列上限 12 包，网络抖动溢出时主动丢弃最旧包以防延迟越积越大。
 */
class AudioIn(private val useOpus: Boolean = false) {
    private class AudioChunk(val seq: Int, val data: ByteArray, val isOpus: Boolean)

    @Volatile private var closed = false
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
                .setBufferSizeInBytes(minBuf * 2)
                .setTransferMode(AudioTrack.MODE_STREAM)
                .setPerformanceMode(AudioTrack.PERFORMANCE_MODE_LOW_LATENCY)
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
            while (!closed) {
                val chunk = runCatching { queue.poll(25L, TimeUnit.MILLISECONDS) }.getOrNull()
                if (closed) break
                if (chunk == null) {
                    if (activeOpus && dec != null && plcStreak < MAX_PLC_FRAMES) {
                        val samples = dec.decode(null, 0, pcmBuf, Wire.AUDIO_OPUS_FRAME_SAMPLES, decodeFec = false)
                        if (samples > 0) {
                            runCatching { t.write(pcmBuf, 0, samples * Wire.AUDIO_CHANNELS * 2, AudioTrack.WRITE_BLOCKING) }
                            plcStreak++
                            if (lastSeq != Int.MIN_VALUE) lastSeq++
                        }
                    }
                    continue
                }
                plcStreak = 0
                if (chunk.isOpus && dec != null) {
                    activeOpus = true
                    if (lastSeq != Int.MIN_VALUE && chunk.seq - lastSeq == 2) {
                        val fecSamples = dec.decode(chunk.data, chunk.data.size, pcmBuf, Wire.AUDIO_OPUS_FRAME_SAMPLES, decodeFec = true)
                        if (fecSamples > 0) {
                            runCatching { t.write(pcmBuf, 0, fecSamples * Wire.AUDIO_CHANNELS * 2, AudioTrack.WRITE_BLOCKING) }
                        }
                    }
                    val samples = dec.decode(chunk.data, chunk.data.size, pcmBuf, Wire.AUDIO_OPUS_FRAME_SAMPLES, decodeFec = false)
                    if (samples > 0) {
                        runCatching { t.write(pcmBuf, 0, samples * Wire.AUDIO_CHANNELS * 2, AudioTrack.WRITE_BLOCKING) }
                    }
                    lastSeq = chunk.seq
                } else if (!chunk.isOpus) {
                    activeOpus = false
                    runCatching { t.write(chunk.data, 0, chunk.data.size, AudioTrack.WRITE_BLOCKING) }
                    lastSeq = chunk.seq
                }
            }
        }, "stream-audio-in").apply { start() }

        Log.i(TAG, "AudioIn started (${Wire.AUDIO_SAMPLE_RATE}Hz stereo, ${if (dec != null) "Opus FEC+PLC" else "PCM"})")
        return true
    }

    fun feed(seq: Int, data: ByteArray, isOpus: Boolean) {
        if (closed || data.isEmpty()) return
        val chunk = AudioChunk(seq, data, isOpus)
        if (!queue.offer(chunk)) {
            queue.poll()
            queue.offer(chunk)
        }
    }

    fun feed(pcm: ByteArray) = feed(0, pcm, false)

    fun close() {
        if (closed) return
        closed = true
        queue.clear()
        runCatching { track?.pause() }
        runCatching { track?.flush() }
        runCatching { track?.stop() }
        runCatching { track?.release() }
        track = null
        runCatching { worker?.join(300) }
        worker = null
        runCatching { opusDecoder?.close() }
        opusDecoder = null
    }

    companion object {
        private const val TAG = "StreamAudioIn"
        private const val MAX_QUEUE = 12
        private const val MAX_PLC_FRAMES = 2
    }
}
