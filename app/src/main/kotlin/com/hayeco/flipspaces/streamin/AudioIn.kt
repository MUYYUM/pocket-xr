package com.hayeco.flipspaces.streamin

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.os.Process
import android.util.Log
import com.hayeco.flipspaces.streamlink.Wire
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.TimeUnit

/**
 * 1.6.66: Edge S Pro（显示端）的低延迟音频播放器。
 * 接收一加 11 发来的 48kHz / 16-bit 立体声 PCM UDP 包并送入低延迟 [AudioTrack]；
 * 队列上限 12 包（约 60ms），网络抖动溢出时主动丢弃最旧包以防延迟越积越大。
 */
class AudioIn {
    @Volatile private var closed = false
    private val queue = ArrayBlockingQueue<ByteArray>(MAX_QUEUE)
    private var track: AudioTrack? = null
    private var worker: Thread? = null

    fun start(): Boolean {
        val minBuf = AudioTrack.getMinBufferSize(
            Wire.AUDIO_SAMPLE_RATE,
            AudioFormat.CHANNEL_OUT_STEREO,
            AudioFormat.ENCODING_PCM_16BIT,
        ).coerceAtLeast(Wire.AUDIO_FRAME_BYTES * 4)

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
        }.getOrNull() ?: return false

        if (t.state != AudioTrack.STATE_INITIALIZED) {
            runCatching { t.release() }
            return false
        }
        track = t
        runCatching { t.play() }.onFailure {
            runCatching { t.release() }
            track = null
            return false
        }

        worker = Thread({
            Process.setThreadPriority(Process.THREAD_PRIORITY_AUDIO)
            while (!closed) {
                val pcm = runCatching { queue.poll(40L, TimeUnit.MILLISECONDS) }.getOrNull() ?: continue
                if (closed) break
                runCatching { t.write(pcm, 0, pcm.size, AudioTrack.WRITE_BLOCKING) }
            }
        }, "stream-audio-in").apply { start() }

        Log.i(TAG, "AudioIn started (${Wire.AUDIO_SAMPLE_RATE}Hz stereo low-latency)")
        return true
    }

    fun feed(pcm: ByteArray) {
        if (closed || pcm.isEmpty()) return
        if (!queue.offer(pcm)) {
            queue.poll()
            queue.offer(pcm)
        }
    }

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
    }

    companion object {
        private const val TAG = "StreamAudioIn"
        private const val MAX_QUEUE = 12
    }
}
