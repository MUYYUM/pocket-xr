package com.hayeco.flipspaces.streamin

import android.media.MediaCodec
import android.media.MediaFormat
import android.os.Handler
import android.os.HandlerThread
import android.util.Log
import android.view.Surface
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/**
 * 1.6.52: Edge S Pro 端的视频解码器。解码帧直接渲染到 [output]（显示用 SurfaceView 的 surface），
 * 低延迟模式 + 独立输出排空线程 + 准确在途队列深度反馈（供发送端码率自适应）。
 */
class DecoderIn(
    width: Int,
    height: Int,
    private val output: Surface,
    codecMime: String = MediaFormat.MIMETYPE_VIDEO_HEVC,
    private val onQueueDepth: (Int) -> Unit,
) {
    private val thread = HandlerThread("stream-decoder").apply { start() }
    private val handler = Handler(thread.looper)
    private val codecLock = Any()
    private val inFlight = AtomicInteger(0)
    @Volatile private var closed = false
    private var codec: MediaCodec? = null
    private var curW = 0
    private var curH = 0
    private var curMime = ""

    private val drainTask = object : Runnable {
        override fun run() {
            if (closed) return
            val drained = drainOutputs()
            if (!closed && (drained || inFlight.get() > 0)) {
                handler.postDelayed(this, 2L)
            }
        }
    }

    init {
        configure(width, height, codecMime)
    }

    /** 配置解码器（分辨率或编码格式变化时重建）。 */
    fun configure(w: Int, h: Int, mime: String = MediaFormat.MIMETYPE_VIDEO_HEVC) {
        if (closed) return
        synchronized(codecLock) {
            if (closed || (codec != null && curW == w && curH == h && curMime == mime)) return
            runCatching { codec?.stop() }
            runCatching { codec?.release() }
            codec = null
            inFlight.set(0)
            val f = MediaFormat.createVideoFormat(mime, w, h)
            f.setInteger(MediaFormat.KEY_LOW_LATENCY, 1)
            f.setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, com.hayeco.flipspaces.streamlink.Wire.MAX_FRAME)
            codec = MediaCodec.createDecoderByType(mime).apply {
                configure(f, output, null, 0)
                start()
            }
            curW = w
            curH = h
            curMime = mime
            Log.i(TAG, "decoder configured: $mime ${w}x$h")
        }
    }

    /** 把一帧编码数据送入解码器，并触发输出缓冲区渲染到 [output]。 */
    fun feed(frame: ByteArray, ptsMs: Long, keyframe: Boolean) {
        if (closed) return
        val queued = synchronized(codecLock) {
            val c = codec ?: return
            val idx = runCatching { c.dequeueInputBuffer(2_000) }.getOrElse { -1 }
            if (idx < 0) {
                onQueueDepth(MAX_QUEUE)
                return
            }
            val buf = runCatching { c.getInputBuffer(idx) }.getOrNull()
            if (buf == null) {
                runCatching { c.queueInputBuffer(idx, 0, 0, 0L, 0) }
                return
            }
            buf.clear()
            if (frame.size > buf.remaining()) {
                runCatching { c.queueInputBuffer(idx, 0, 0, 0L, 0) }
                Log.w(TAG, "frame ${frame.size}B exceeds codec input ${buf.remaining()}B")
                return
            }
            buf.put(frame)
            val flags = if (keyframe) MediaCodec.BUFFER_FLAG_KEY_FRAME else 0
            runCatching { c.queueInputBuffer(idx, 0, frame.size, ptsMs * 1000L, flags) }
                .onSuccess { inFlight.incrementAndGet() }
                .isSuccess
        }
        if (queued) {
            onQueueDepth(inFlight.get().coerceIn(0, MAX_QUEUE))
            handler.removeCallbacks(drainTask)
            handler.post(drainTask)
        }
    }

    private fun drainOutputs(): Boolean {
        var rendered = false
        val bi = MediaCodec.BufferInfo()
        synchronized(codecLock) {
            val c = codec ?: return false
            while (!closed) {
                val idx = runCatching { c.dequeueOutputBuffer(bi, 0) }.getOrElse { break }
                if (idx >= 0) {
                    val render = bi.size > 0
                    runCatching { c.releaseOutputBuffer(idx, render) }
                    inFlight.updateAndGet { cur -> if (cur > 0) cur - 1 else 0 }
                    if (render) rendered = true
                } else if (idx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    Log.i(TAG, "decoder output format: ${runCatching { c.outputFormat.toString() }.getOrNull()}")
                } else {
                    break
                }
            }
        }
        return rendered
    }

    fun close() {
        if (closed) return
        closed = true
        val latch = CountDownLatch(1)
        handler.removeCallbacksAndMessages(null)
        val posted = handler.post {
            synchronized(codecLock) {
                runCatching { codec?.stop() }
                runCatching { codec?.release() }
                codec = null
                inFlight.set(0)
            }
            latch.countDown()
        }
        if (posted) {
            runCatching { latch.await(1, TimeUnit.SECONDS) }
        }
        thread.quitSafely()
    }

    companion object {
        private const val TAG = "StreamDecoder"
        private const val MAX_QUEUE = 4
    }
}
