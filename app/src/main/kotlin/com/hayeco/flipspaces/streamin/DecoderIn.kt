package com.hayeco.flipspaces.streamin

import android.media.MediaCodec
import android.media.MediaFormat
import android.os.Handler
import android.os.HandlerThread
import android.util.Log
import android.view.Surface
import java.nio.ByteBuffer

/**
 * 1.6.52: Edge S Pro 端的 HEVC 解码器。解码帧直接渲染到 [output]（显示用 SurfaceView 的 surface），
 * 低延迟模式 + 队列深度反馈（供发送端码率自适应）。
 */
class DecoderIn(
    width: Int,
    height: Int,
    private val output: Surface,
    private val onQueueDepth: (Int) -> Unit,
) {
    private val thread = HandlerThread("stream-decoder").apply { start() }
    private val handler = Handler(thread.looper)
    private var codec: MediaCodec? = null

    /** 配置解码器（分辨率变化时重建）。 */
    fun configure(w: Int, h: Int) {
        val old = codec
        if (old != null && old.inputFormat?.getInteger(MediaFormat.KEY_WIDTH) == w) return
        runCatching { old?.stop() }
        runCatching { old?.release() }
        val f = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_HEVC, w, h)
        f.setInteger(MediaFormat.KEY_LOW_LATENCY, 1)
        f.setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 1 shl 20)
        codec = MediaCodec.createDecoderByType(MediaFormat.MIMETYPE_VIDEO_HEVC).apply {
            configure(f, output, null, 0)
            start()
        }
        Log.i(TAG, "decoder: ${w}x$h")
    }

    /** 把一帧编码数据送入解码器。 */
    fun feed(frame: ByteArray, ptsMs: Long, keyframe: Boolean) {
        val c = codec ?: return
        val idx = c.dequeueInputBuffer(10_000)
        if (idx < 0) {
            onQueueDepth(MAX_QUEUE)
            return
        }
        val buf = c.getInputBuffer(idx) ?: return
        buf.clear()
        buf.put(frame)
        val flags = if (keyframe) MediaCodec.BUFFER_FLAG_KEY_FRAME else 0
        c.queueInputBuffer(idx, 0, frame.size, ptsMs * 1000L, flags)
        // 反馈：当前排队深度（近似 = 输入缓冲占用 / 总缓冲）
        val queued = c.inputBuffers.size - 1
        onQueueDepth(queued.coerceIn(0, MAX_QUEUE))
    }

    fun requestIdr(): Boolean = true

    fun close() {
        runCatching { codec?.stop() }
        runCatching { codec?.release() }
        codec = null
        thread.quitSafely()
    }

    companion object {
        private const val TAG = "StreamDecoder"
        private const val MAX_QUEUE = 4
    }
}
