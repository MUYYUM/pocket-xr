package com.hayeco.flipspaces.streamout

import android.media.MediaCodec
import android.media.MediaCodecList
import android.media.MediaFormat
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import android.util.Log
import java.nio.ByteBuffer
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * 1.6.52: 一加 11 端的 HEVC 编码器。渲染侧直接渲染到 [inputSurface]（零拷贝），
 * 编码帧经 [onFrame] 回调交给发送层。码率可随时调（[setBitrate]，配合对端反馈）。
 */
class EncoderOut(
    width: Int,
    height: Int,
    fps: Int,
    initialBitrate: Int,
    codecMime: String = MediaFormat.MIMETYPE_VIDEO_HEVC,
    private val onFrame: (ByteBuffer, ptsMs: Long, keyframe: Boolean) -> Unit,
) {
    private val thread = HandlerThread("stream-encoder").apply { start() }
    private val handler = Handler(thread.looper)
    private val codec: MediaCodec
    val activeMime: String
    val inputSurface: android.view.Surface

    private val drain = object : Runnable {
        override fun run() {
            if (closed) return
            val bi = MediaCodec.BufferInfo()
            var drained = false
            while (!closed) {
                val idx = runCatching { codec.dequeueOutputBuffer(bi, 0) }.getOrElse { break }
                when {
                    idx >= 0 -> {
                        val buf = codec.getOutputBuffer(idx)
                        if (buf == null) {
                            runCatching { codec.releaseOutputBuffer(idx, false) }
                            continue
                        }
                        if (bi.size > 0) {
                            val copy = ByteBuffer.allocate(bi.size)
                            buf.position(bi.offset)
                            buf.limit(bi.offset + bi.size)
                            copy.put(buf)
                            copy.flip()
                            if (bi.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0) {
                                // 编码器的 CSD 包（部分编码器是长度前缀格式）；标准参数集从
                                // outputFormat 的 csd-0/1/2（Annex-B）取，见 INFO_OUTPUT_FORMAT_CHANGED。
                                if (config == null) config = ByteArray(copy.remaining()).also { copy.get(it) }
                                configInfo = "config: packet ${config!!.size} bytes"
                            } else {
                                val key = bi.flags and MediaCodec.BUFFER_FLAG_KEY_FRAME != 0
                                val cfg = config
                                if (key && cfg != null) {
                                    // 关键帧前拼 Annex-B 参数集（本机编码器的 IDR 不带 VPS/SPS/PPS）
                                    val merged = ByteBuffer.allocate(cfg.size + copy.remaining())
                                    merged.put(cfg)
                                    merged.put(copy)
                                    merged.flip()
                                    runCatching { onFrame(merged, bi.presentationTimeUs / 1000L, true) }
                                } else {
                                    runCatching { onFrame(copy, bi.presentationTimeUs / 1000L, key) }
                                }
                            }
                        }
                        runCatching { codec.releaseOutputBuffer(idx, false) }
                        drained = true
                    }
                    idx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        runCatching { readCsd(codec.outputFormat, "event") }
                    }
                    else -> break
                }
            }
            if (!closed) {
                if (drained) handler.postDelayed(this, 2L) else handler.postDelayed(this, 5L)
            }
        }
    }

    init {
        val (createdCodec, usedMime) = createAndConfigure(codecMime, width, height, fps, initialBitrate)
        codec = createdCodec
        activeMime = usedMime
        inputSurface = codec.createInputSurface() // 必须在 configure 之后
        codec.start()
        readCsd(codec.outputFormat, "after start")
        handler.post(drain)
    }

    private fun createAndConfigure(
        preferredMime: String,
        width: Int,
        height: Int,
        fps: Int,
        initialBitrate: Int,
    ): Pair<MediaCodec, String> {
        val candidates = if (preferredMime == MediaFormat.MIMETYPE_VIDEO_HEVC) {
            listOf(MediaFormat.MIMETYPE_VIDEO_HEVC, MediaFormat.MIMETYPE_VIDEO_AVC)
        } else {
            listOf(preferredMime)
        }
        var lastErr: Throwable? = null
        for (mime in candidates) {
            var c: MediaCodec? = null
            try {
                c = MediaCodec.createEncoderByType(mime)
                val f = MediaFormat.createVideoFormat(mime, width, height)
                f.setInteger(MediaFormat.KEY_COLOR_FORMAT, android.media.MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
                f.setInteger(MediaFormat.KEY_BIT_RATE, initialBitrate)
                f.setInteger(MediaFormat.KEY_BITRATE_MODE, 2) // BITRATE_MODE_CBR
                f.setInteger(MediaFormat.KEY_FRAME_RATE, fps)
                f.setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
                if (mime == MediaFormat.MIMETYPE_VIDEO_AVC) {
                    f.setInteger(MediaFormat.KEY_PROFILE, 1) // Baseline
                }
                runCatching { f.setInteger(MediaFormat.KEY_MAX_B_FRAMES, 0) }
                runCatching { f.setInteger(MediaFormat.KEY_LATENCY, 1) }
                c.configure(f, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
                Log.i(TAG, "encoder configured: $mime ${width}x${height}@$fps")
                return c to mime
            } catch (t: Throwable) {
                lastErr = t
                runCatching { c?.release() }
                Log.w(TAG, "encoder $mime unavailable (${t.message}), trying fallback")
            }
        }
        throw IllegalStateException("no video encoder available: ${lastErr?.message}", lastErr)
    }

    /** 从输出格式读参数集（csd-0/1/2，Annex-B），兼容 direct ByteBuffer。 */
    private fun readCsd(fmt: MediaFormat, why: String) {
        val nals = java.io.ByteArrayOutputStream()
        for (k in listOf("csd-0", "csd-1", "csd-2")) {
            val b = fmt.getByteBuffer(k)
            if (b != null) {
                val dup = b.duplicate()
                dup.clear()
                val arr = ByteArray(dup.remaining())
                dup.get(arr)
                nals.write(arr)
            }
        }
        if (nals.size() > 0) {
            config = nals.toByteArray()
            configInfo = "config: csd $why ${config!!.size} bytes"
        } else {
            configInfo = "config: NO csd ($why); fmt ${fmt.toString()}"
        }
    }

    /** 请求一个关键帧（对端丢包/刚连接时）。 */
    fun requestIdr() {
        if (closed) return
        runCatching {
            codec.setParameters(Bundle().apply { putInt(MediaCodec.PARAMETER_KEY_REQUEST_SYNC_FRAME, 0) })
        }
    }

    /** 调整码率（对端反馈驱动）。 */
    fun setBitrate(bps: Int) {
        if (closed) return
        runCatching {
            codec.setParameters(Bundle().apply { putInt(MediaFormat.KEY_BIT_RATE, bps) })
        }
    }

    @Volatile private var closed = false
    @Volatile private var config: ByteArray? = null

    /** 调试：编码器参数集的获取状态（写入文件供 adb 读取；ColorOS 会过滤 logcat/UI 会被覆盖）。 */
    @Volatile
    var configInfo: String = "config: not seen"
        private set(value) {
            field = value
            debugFile?.let { runCatching { it.writeText("$value\n") } }
        }

    companion object {
        @Volatile var debugFile: java.io.File? = null
        private const val TAG = "StreamEncoder"

        /** 握手前预检硬件编码器是否支持目标 MIME 与分辨率，避免静默回退 AVC 后接收端仍按 HEVC 解码黑屏。 */
        fun supportsMime(mime: String, width: Int, height: Int): Boolean {
            return runCatching {
                val infos = MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos
                infos.any { info ->
                    info.isEncoder && info.supportedTypes.any { t ->
                        t.equals(mime, ignoreCase = true) &&
                            (runCatching { info.getCapabilitiesForType(t)?.videoCapabilities?.isSizeSupported(width, height) == true }.getOrElse { true })
                    }
                }
            }.getOrElse { true }
        }
    }

    fun close() {
        if (closed) return
        closed = true
        val latch = CountDownLatch(1)
        handler.removeCallbacksAndMessages(null)
        val posted = handler.post {
            runCatching { codec.stop() }
            runCatching { codec.release() }
            runCatching { inputSurface.release() }
            latch.countDown()
        }
        if (posted) {
            runCatching { latch.await(1, TimeUnit.SECONDS) }
        }
        thread.quitSafely()
    }
}
