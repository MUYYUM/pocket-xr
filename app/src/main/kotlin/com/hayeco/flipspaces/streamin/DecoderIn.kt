package com.hayeco.flipspaces.streamin

import android.media.MediaCodec
import android.media.MediaFormat
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.util.Log
import android.view.Surface
import com.hayeco.flipspaces.streamlink.Wire
import java.util.ArrayDeque
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * 1.6.52 / 1.7.2: Edge S Pro 端的异步低延迟视频解码器。
 * - 将所有 `MediaCodec` 生命周期（`configure` / `feed` / `Callback` / `stop` / `release`）严格收敛到
 *   单一 [handler] 线程串行执行，彻底消除持锁 `stop()` 与回调线程互等的 AB-BA 死锁；
 * - 修复队列满时必须入队新帧（优先抛弃旧非关键帧保住 IDR 链），并在 API 30+ 锁住目标渲染帧率。
 */
class DecoderIn(
    width: Int,
    height: Int,
    private val output: Surface,
    codecMime: String = MediaFormat.MIMETYPE_VIDEO_HEVC,
    targetFps: Int = 60,
    private val onRecoverNeeded: () -> Unit = {},
    private val onQueueDepth: (Int) -> Unit,
) {
    private class PendingFrame(val data: ByteArray, val ptsMs: Long, val keyframe: Boolean)

    private val thread = HandlerThread("stream-decoder").apply { start() }
    private val handler = Handler(thread.looper)

    // 以下字段仅在 stream-decoder 单线程读写（无锁零竞态）
    private var inFlight = 0
    private val freeInputs = ArrayDeque<Int>()
    private val pendingFrames = ArrayDeque<PendingFrame>()
    private var codec: MediaCodec? = null
    private var curW = 0
    private var curH = 0
    private var curMime = ""
    private var curFps = targetFps.coerceIn(30, 120)
    private var lastRecoverMs = 0L

    @Volatile private var closed = false

    private val codecCallback = object : MediaCodec.Callback() {
        override fun onInputBufferAvailable(c: MediaCodec, index: Int) {
            if (closed || codec !== c) return
            val pending = pendingFrames.pollFirst()
            if (pending == null) {
                freeInputs.addLast(index)
                return
            }
            submitInputOnThread(c, index, pending)
            onQueueDepth(congestionDepthOnThread().coerceIn(0, MAX_QUEUE))
        }

        override fun onOutputBufferAvailable(c: MediaCodec, index: Int, info: MediaCodec.BufferInfo) {
            if (closed || codec !== c) {
                runCatching { c.releaseOutputBuffer(index, false) }
                return
            }
            val render = info.size > 0
            runCatching { c.releaseOutputBuffer(index, render) }
            if (inFlight > 0) inFlight--
            onQueueDepth(congestionDepthOnThread().coerceIn(0, MAX_QUEUE))
        }

        override fun onError(c: MediaCodec, e: MediaCodec.CodecException) {
            if (closed || codec !== c) return
            Log.w(TAG, "decoder async error: ${e.message}")
            val w = curW
            val h = curH
            val mime = curMime
            val fps = curFps
            val now = System.currentTimeMillis()
            if (now - lastRecoverMs < 500L || w <= 0 || h <= 0 || mime.isEmpty()) return
            lastRecoverMs = now
            configureOnThread(w, h, mime, fps, forceReset = true)
            onRecoverNeeded()
        }

        override fun onOutputFormatChanged(c: MediaCodec, format: MediaFormat) {
            Log.i(TAG, "decoder output format: $format")
        }
    }

    init {
        configure(width, height, codecMime, curFps)
    }

    /** 配置解码器（分辨率、编码格式或目标帧率变化时在解码线程无锁重建；多主机切源传 [forceReset] 强制刷新参考帧与位深状态）。 */
    fun configure(
        w: Int,
        h: Int,
        mime: String = MediaFormat.MIMETYPE_VIDEO_HEVC,
        fps: Int = curFps,
        forceReset: Boolean = false,
    ) {
        if (closed) return
        val clampedFps = fps.coerceIn(30, 120)
        handler.post { configureOnThread(w, h, mime, clampedFps, forceReset) }
    }

    private fun configureOnThread(w: Int, h: Int, mime: String, fps: Int, forceReset: Boolean) {
        if (closed || (!forceReset && codec != null && curW == w && curH == h && curMime == mime)) {
            if (curFps != fps) {
                curFps = fps
                applySurfaceFrameRate(output, fps)
            }
            return
        }
        releaseCodecOnThread()
        applySurfaceFrameRate(output, fps)
        var lastErr: Throwable? = null
        for (lowLatency in listOf(true, false)) {
            var created: MediaCodec? = null
            try {
                val f = MediaFormat.createVideoFormat(mime, w, h)
                if (lowLatency) {
                    f.setInteger(MediaFormat.KEY_LOW_LATENCY, 1)
                }
                runCatching { f.setInteger(MediaFormat.KEY_PRIORITY, 0) }
                runCatching { f.setInteger(MediaFormat.KEY_OPERATING_RATE, fps) }
                f.setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, Wire.MAX_FRAME)
                created = MediaCodec.createDecoderByType(mime).apply {
                    setCallback(codecCallback, handler)
                    configure(f, output, null, 0)
                    start()
                }
                codec = created
                curW = w
                curH = h
                curMime = mime
                curFps = fps
                Log.i(TAG, "async decoder configured: $mime ${w}x$h @${fps}fps (lowLatency=$lowLatency)")
                return
            } catch (t: Throwable) {
                lastErr = t
                runCatching { created?.stop() }
                runCatching { created?.release() }
                Log.w(TAG, "decoder configure($mime ${w}x$h lowLatency=$lowLatency) failed: ${t.message}")
            }
        }
        Log.w(TAG, "decoder configure($mime ${w}x$h) failed completely: ${lastErr?.message}")
        releaseCodecOnThread()
    }

    private fun applySurfaceFrameRate(surface: Surface, fps: Int) {
        if (!surface.isValid) return
        val rate = fps.toFloat()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            runCatching {
                surface.setFrameRate(
                    rate,
                    Surface.FRAME_RATE_COMPATIBILITY_FIXED_SOURCE,
                    Surface.CHANGE_FRAME_RATE_ONLY_IF_SEAMLESS,
                )
            }
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            runCatching {
                surface.setFrameRate(rate, Surface.FRAME_RATE_COMPATIBILITY_FIXED_SOURCE)
            }
        }
    }

    /** 把一帧编码数据派发到解码线程立即入队；队满优先抛弃旧非关键帧保住延迟与 IDR 链。 */
    fun feed(frame: ByteArray, ptsMs: Long, keyframe: Boolean) {
        if (closed || frame.isEmpty()) return
        handler.post { feedOnThread(frame, ptsMs, keyframe) }
    }

    private fun feedOnThread(frame: ByteArray, ptsMs: Long, keyframe: Boolean) {
        if (closed) return
        val c = codec ?: return
        val idx = freeInputs.pollFirst()
        val item = PendingFrame(frame, ptsMs, keyframe)
        val depth = if (idx != null) {
            submitInputOnThread(c, idx, item)
            congestionDepthOnThread()
        } else {
            enqueuePendingFrame(pendingFrames, item, MAX_QUEUE) { it.keyframe }
            congestionDepthOnThread()
        }
        onQueueDepth(depth.coerceIn(0, MAX_QUEUE))
    }

    private fun submitInputOnThread(c: MediaCodec, idx: Int, item: PendingFrame) {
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
            .onSuccess { inFlight++ }
    }

    private fun congestionDepthOnThread(): Int = congestionDepth(pendingFrames.size, inFlight)

    private fun releaseCodecOnThread() {
        runCatching { codec?.stop() }
        runCatching { codec?.release() }
        codec = null
        freeInputs.clear()
        pendingFrames.clear()
        inFlight = 0
        curW = 0
        curH = 0
        curMime = ""
    }

    fun close() {
        if (closed) return
        closed = true
        val latch = CountDownLatch(1)
        handler.removeCallbacksAndMessages(null)
        val posted = handler.post {
            releaseCodecOnThread()
            latch.countDown()
        }
        if (posted) {
            runCatching { latch.await(1, TimeUnit.SECONDS) }
        }
        thread.quitSafely()
    }

    companion object {
        private const val TAG = "StreamDecoder"
        private const val MAX_QUEUE = 2
        internal const val NORMAL_CODEC_PIPELINE = 10

        internal fun congestionDepth(pendingSize: Int, inFlightCount: Int): Int =
            pendingSize + (inFlightCount - NORMAL_CODEC_PIPELINE).coerceAtLeast(0)

        internal fun <T> enqueuePendingFrame(
            pending: ArrayDeque<T>,
            item: T,
            maxQueue: Int = MAX_QUEUE,
            isKey: (T) -> Boolean,
        ) {
            while (pending.size >= maxQueue) {
                val iter = pending.iterator()
                var removedNonKey = false
                while (iter.hasNext()) {
                    if (!isKey(iter.next())) {
                        iter.remove()
                        removedNonKey = true
                        break
                    }
                }
                if (!removedNonKey) {
                    pending.pollFirst()
                }
            }
            pending.addLast(item)
        }
    }
}
