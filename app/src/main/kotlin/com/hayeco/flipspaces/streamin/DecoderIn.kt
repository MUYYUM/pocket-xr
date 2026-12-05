package com.hayeco.flipspaces.streamin

import android.media.MediaCodec
import android.media.MediaFormat
import android.os.Handler
import android.os.HandlerThread
import android.util.Log
import android.view.Surface
import com.hayeco.flipspaces.streamlink.Wire
import java.util.ArrayDeque
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/**
 * 1.6.52 / 1.7.0: Edge S Pro 端的异步低延迟视频解码器。
 * - 使用 [MediaCodec.Callback] 事件驱动送帧与上屏渲染（零 2ms 轮询延迟）；
 * - 精准维护待解码 + 硬解在途队列深度 [onQueueDepth] 驱动发送端实时调码率。
 */
class DecoderIn(
    width: Int,
    height: Int,
    private val output: Surface,
    codecMime: String = MediaFormat.MIMETYPE_VIDEO_HEVC,
    private val onQueueDepth: (Int) -> Unit,
) {
    private class PendingFrame(val data: ByteArray, val ptsMs: Long, val keyframe: Boolean)

    private val thread = HandlerThread("stream-decoder").apply { start() }
    private val handler = Handler(thread.looper)
    private val codecLock = Any()
    private val inFlight = AtomicInteger(0)
    private val freeInputs = ArrayDeque<Int>()
    private val pendingFrames = ArrayDeque<PendingFrame>()
    @Volatile private var closed = false
    private var codec: MediaCodec? = null
    private var curW = 0
    private var curH = 0
    private var curMime = ""

    private val codecCallback = object : MediaCodec.Callback() {
        override fun onInputBufferAvailable(c: MediaCodec, index: Int) {
            var depthToReport = -1
            synchronized(codecLock) {
                if (closed || codec !== c) return
                val pending = pendingFrames.pollFirst()
                if (pending == null) {
                    freeInputs.addLast(index)
                    return
                }
                submitInputLocked(c, index, pending)
                depthToReport = totalQueueLocked()
            }
            if (depthToReport >= 0) onQueueDepth(depthToReport)
        }

        override fun onOutputBufferAvailable(c: MediaCodec, index: Int, info: MediaCodec.BufferInfo) {
            if (closed || codec !== c) {
                runCatching { c.releaseOutputBuffer(index, false) }
                return
            }
            val render = info.size > 0
            runCatching { c.releaseOutputBuffer(index, render) }
            inFlight.updateAndGet { cur -> if (cur > 0) cur - 1 else 0 }
        }

        override fun onError(c: MediaCodec, e: MediaCodec.CodecException) {
            Log.w(TAG, "decoder async error: ${e.message}")
        }

        override fun onOutputFormatChanged(c: MediaCodec, format: MediaFormat) {
            Log.i(TAG, "decoder output format: $format")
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
            freeInputs.clear()
            pendingFrames.clear()
            inFlight.set(0)
            val f = MediaFormat.createVideoFormat(mime, w, h)
            f.setInteger(MediaFormat.KEY_LOW_LATENCY, 1)
            f.setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, Wire.MAX_FRAME)
            codec = MediaCodec.createDecoderByType(mime).apply {
                setCallback(codecCallback, handler)
                configure(f, output, null, 0)
                start()
            }
            curW = w
            curH = h
            curMime = mime
            Log.i(TAG, "async decoder configured: $mime ${w}x$h")
        }
    }

    /** 把一帧编码数据送入解码器；空闲 input buffer 直接硬解上屏，忙时短队缓存防丢关键帧。 */
    fun feed(frame: ByteArray, ptsMs: Long, keyframe: Boolean) {
        if (closed || frame.isEmpty()) return
        var depthToReport = -1
        synchronized(codecLock) {
            val c = codec ?: return
            val idx = freeInputs.pollFirst()
            val item = PendingFrame(frame, ptsMs, keyframe)
            if (idx != null) {
                submitInputLocked(c, idx, item)
                depthToReport = totalQueueLocked()
            } else {
                if (pendingFrames.size >= MAX_QUEUE) {
                    // 优先抛弃队头非关键帧，保住新帧低延迟和 IDR 参考链
                    val iter = pendingFrames.iterator()
                    var dropped = false
                    while (iter.hasNext()) {
                        if (!iter.next().keyframe) {
                            iter.remove()
                            dropped = true
                            break
                        }
                    }
                    if (!dropped) pendingFrames.pollFirst()
                    depthToReport = MAX_QUEUE
                } else {
                    depthToReport = totalQueueLocked() + 1
                }
                pendingFrames.addLast(item)
            }
        }
        if (depthToReport >= 0) {
            onQueueDepth(depthToReport.coerceIn(0, MAX_QUEUE))
        }
    }

    private fun submitInputLocked(c: MediaCodec, idx: Int, item: PendingFrame) {
        val buf = runCatching { c.getInputBuffer(idx) }.getOrNull()
        if (buf == null) {
            runCatching { c.queueInputBuffer(idx, 0, 0, 0L, 0) }
            return
        }
        buf.clear()
        if (item.data.size > buf.remaining()) {
            runCatching { c.queueInputBuffer(idx, 0, 0, 0L, 0) }
            Log.w(TAG, "frame ${item.data.size}B exceeds codec input ${buf.remaining()}B")
            return
        }
        buf.put(item.data)
        val flags = if (item.keyframe) MediaCodec.BUFFER_FLAG_KEY_FRAME else 0
        runCatching { c.queueInputBuffer(idx, 0, item.data.size, item.ptsMs * 1000L, flags) }
            .onSuccess { inFlight.incrementAndGet() }
    }

    private fun totalQueueLocked(): Int = inFlight.get() + pendingFrames.size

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
                freeInputs.clear()
                pendingFrames.clear()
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
