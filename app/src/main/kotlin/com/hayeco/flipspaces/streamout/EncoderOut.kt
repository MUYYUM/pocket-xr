package com.hayeco.flipspaces.streamout

import android.media.MediaCodec
import android.media.MediaFormat
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import android.util.Log
import java.nio.ByteBuffer

/**
 * 1.6.52: 一加 11 端的 HEVC 编码器。渲染侧直接渲染到 [inputSurface]（零拷贝），
 * 编码帧经 [onFrame] 回调交给发送层。码率可随时调（[setBitrate]，配合对端反馈）。
 */
class EncoderOut(
    width: Int,
    height: Int,
    fps: Int,
    initialBitrate: Int,
    private val onFrame: (ByteBuffer, ptsMs: Long, keyframe: Boolean) -> Unit,
) {
    private val thread = HandlerThread("stream-encoder").apply { start() }
    private val handler = Handler(thread.looper)
    private val codec: MediaCodec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_HEVC)
    val inputSurface: android.view.Surface = codec.createInputSurface()

    private val drain = object : Runnable {
        override fun run() {
            if (closed) return
            val bi = MediaCodec.BufferInfo()
            var drained = false
            while (true) {
                val idx = codec.dequeueOutputBuffer(bi, 0)
                when {
                    idx >= 0 -> {
                        val buf = codec.getOutputBuffer(idx) ?: continue
                        if (bi.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0 && bi.size > 0) {
                            val copy = ByteBuffer.allocate(bi.size)
                            buf.position(bi.offset)
                            buf.limit(bi.offset + bi.size)
                            copy.put(buf)
                            copy.flip()
                            val key = bi.flags and MediaCodec.BUFFER_FLAG_KEY_FRAME != 0
                            runCatching { onFrame(copy, bi.presentationTimeUs / 1000L, key) }
                        }
                        codec.releaseOutputBuffer(idx, false)
                        drained = true
                    }
                    idx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> Unit
                    else -> break
                }
            }
            if (drained) handler.postDelayed(this, 2L) else handler.postDelayed(this, 5L)
        }
    }

    init {
        val f = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_HEVC, width, height)
        f.setInteger(MediaFormat.KEY_COLOR_FORMAT, android.media.MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
        f.setInteger(MediaFormat.KEY_BIT_RATE, initialBitrate)
        f.setInteger(MediaFormat.KEY_BITRATE_MODE, 2) // BITRATE_MODE_CBR
        f.setInteger(MediaFormat.KEY_FRAME_RATE, fps)
        f.setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
        // 实时编码：无 B 帧、低延迟（KEY_LATENCY 是 API 31+，低版本忽略）。
        f.setInteger("max-bframes", 0)
        f.setInteger(MediaFormat.KEY_LATENCY, 1)
        f.setInteger(MediaFormat.KEY_PROFILE, 1) // HEVC Main
        codec.configure(f, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
        codec.start()
        handler.post(drain)
    }

    /** 请求一个关键帧（对端丢包/刚连接时）。 */
    fun requestIdr() {
        codec.setParameters(Bundle().apply { putInt(MediaCodec.PARAMETER_KEY_REQUEST_SYNC_FRAME, 0) })
    }

    /** 调整码率（对端反馈驱动）。 */
    fun setBitrate(bps: Int) {
        codec.setParameters(Bundle().apply { putInt(MediaFormat.KEY_BIT_RATE, bps) })
    }

    @Volatile private var closed = false

    fun close() {
        closed = true
        runCatching { codec.stop() }
        runCatching { codec.release() }
        thread.quitSafely()
    }

    companion object {
        private const val TAG = "StreamEncoder"
    }
}
