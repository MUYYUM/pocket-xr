package com.hayeco.flipspaces.streamout

import android.media.MediaCodec
import android.media.MediaCodecInfo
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
 * 1.6.52 / 1.7.2: 一加 11 端的异步零拷贝 HEVC/AVC 编码器。
 * - 使用 [MediaCodec.Callback] 事件驱动输出，默认保持每秒 1 次完整 IDR 关键帧，避免高通 Intra-Refresh 与接收端 `seenKey` 强门禁冲突；
 * - 支持可选 HEVC Main10 (10-bit) 编码，不兼容机型自动安全回退到标准 8-bit。
 */
class EncoderOut(
    width: Int,
    height: Int,
    fps: Int,
    initialBitrate: Int,
    codecMime: String = MediaFormat.MIMETYPE_VIDEO_HEVC,
    prefer10Bit: Boolean = false,
    useIntraRefresh: Boolean = false,
    private val onFrame: (
        buf: ByteBuffer,
        offset: Int,
        size: Int,
        csdPrefix: ByteArray?,
        ptsMs: Long,
        keyframe: Boolean,
    ) -> Unit,
) {
    private val thread = HandlerThread("stream-encoder").apply { start() }
    private val handler = Handler(thread.looper)
    private val codec: MediaCodec
    val activeMime: String
    val active10Bit: Boolean
    val inputSurface: android.view.Surface

    @Volatile private var closed = false
    @Volatile private var config: ByteArray? = null

    /** 调试：编码器参数集的获取状态。 */
    @Volatile
    var configInfo: String = "config: not seen"
        private set(value) {
            field = value
            debugFile?.let { runCatching { it.writeText("$value\n") } }
        }

    private val codecCallback = object : MediaCodec.Callback() {
        override fun onInputBufferAvailable(codec: MediaCodec, index: Int) = Unit

        override fun onOutputBufferAvailable(codec: MediaCodec, index: Int, info: MediaCodec.BufferInfo) {
            if (closed) {
                runCatching { codec.releaseOutputBuffer(index, false) }
                return
            }
            try {
                val buf = codec.getOutputBuffer(index)
                if (buf != null && info.size > 0) {
                    if (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0) {
                        if (config == null) {
                            val dup = buf.duplicate()
                            dup.position(info.offset)
                            dup.limit(info.offset + info.size)
                            val arr = ByteArray(info.size)
                            dup.get(arr)
                            config = arr
                            configInfo = "config: callback ${arr.size} bytes"
                        }
                    } else {
                        val key = info.flags and MediaCodec.BUFFER_FLAG_KEY_FRAME != 0
                        val cfg = if (key) config else null
                        runCatching {
                            onFrame(buf, info.offset, info.size, cfg, info.presentationTimeUs / 1000L, key)
                        }
                    }
                }
            } finally {
                runCatching { codec.releaseOutputBuffer(index, false) }
            }
        }

        override fun onError(codec: MediaCodec, e: MediaCodec.CodecException) {
            Log.w(TAG, "encoder async error: ${e.message}")
        }

        override fun onOutputFormatChanged(codec: MediaCodec, format: MediaFormat) {
            runCatching { readCsd(format, "callback") }
        }
    }

    init {
        val cfg = createAndConfigure(codecMime, width, height, fps, initialBitrate, prefer10Bit, useIntraRefresh)
        codec = cfg.first
        activeMime = cfg.second
        active10Bit = cfg.third
        inputSurface = codec.createInputSurface() // 必须在 configure 之后、start 之前
        codec.start()
        runCatching { readCsd(codec.outputFormat, "after start") }
    }

    private fun createAndConfigure(
        preferredMime: String,
        width: Int,
        height: Int,
        fps: Int,
        initialBitrate: Int,
        prefer10Bit: Boolean,
        preferIntraRefresh: Boolean,
    ): Triple<MediaCodec, String, Boolean> {
        val candidates = if (preferredMime == MediaFormat.MIMETYPE_VIDEO_HEVC) {
            listOf(MediaFormat.MIMETYPE_VIDEO_HEVC, MediaFormat.MIMETYPE_VIDEO_AVC)
        } else {
            listOf(preferredMime)
        }
        val intraModes = if (preferIntraRefresh) listOf(true, false) else listOf(false)
        val bitrateModes = listOf(
            MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_VBR,
            MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_CBR,
        )
        var lastErr: Throwable? = null
        for (mime in candidates) {
            val depthModes = if (mime == MediaFormat.MIMETYPE_VIDEO_HEVC && prefer10Bit) {
                listOf(true, false)
            } else {
                listOf(false)
            }
            for (use10Bit in depthModes) {
                for (useIntraRefresh in intraModes) {
                    for (bitrateMode in bitrateModes) {
                        var c: MediaCodec? = null
                        try {
                            c = MediaCodec.createEncoderByType(mime)
                            val f = MediaFormat.createVideoFormat(mime, width, height)
                            f.setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
                            f.setInteger(MediaFormat.KEY_BIT_RATE, initialBitrate)
                            f.setInteger(MediaFormat.KEY_BITRATE_MODE, bitrateMode)
                            f.setInteger(MediaFormat.KEY_FRAME_RATE, fps)
                            f.setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 3)
                            if (useIntraRefresh) {
                                f.setInteger(MediaFormat.KEY_INTRA_REFRESH_PERIOD, (fps / 2).coerceAtLeast(15))
                            }
                            if (mime == MediaFormat.MIMETYPE_VIDEO_HEVC && use10Bit) {
                                f.setInteger(MediaFormat.KEY_PROFILE, MediaCodecInfo.CodecProfileLevel.HEVCProfileMain10)
                                runCatching { f.setInteger(MediaFormat.KEY_COLOR_STANDARD, MediaFormat.COLOR_STANDARD_BT709) }
                                runCatching { f.setInteger(MediaFormat.KEY_COLOR_TRANSFER, MediaFormat.COLOR_TRANSFER_SDR_VIDEO) }
                            } else if (mime == MediaFormat.MIMETYPE_VIDEO_AVC) {
                                f.setInteger(MediaFormat.KEY_PROFILE, 1) // Baseline
                            }
                            runCatching { f.setInteger(MediaFormat.KEY_MAX_B_FRAMES, 0) }
                            runCatching { f.setInteger(MediaFormat.KEY_LATENCY, 1) }
                            runCatching { f.setInteger(MediaFormat.KEY_PRIORITY, 0) }
                            runCatching { f.setInteger(MediaFormat.KEY_OPERATING_RATE, fps) }
                            c.setCallback(codecCallback, handler)
                            c.configure(f, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
                            val modeTag = if (bitrateMode == MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_VBR) "VBR" else "CBR"
                            Log.i(TAG, "async encoder configured: $mime ${width}x${height}@$fps (10bit=$use10Bit, mode=$modeTag, idr=3s, intraRefresh=$useIntraRefresh)")
                            return Triple(c, mime, use10Bit)
                        } catch (t: Throwable) {
                            lastErr = t
                            runCatching { c?.release() }
                            Log.w(TAG, "encoder $mime (10bit=$use10Bit, mode=$bitrateMode, intraRefresh=$useIntraRefresh) unavailable (${t.message})")
                        }
                    }
                }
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
            configInfo = "config: NO csd ($why); fmt $fmt"
        }
    }

    /** 请求一个关键帧（派发到编码线程串行调用，杜绝与 close 竞争）。 */
    fun requestIdr() {
        if (closed) return
        handler.post {
            if (closed) return@post
            runCatching {
                codec.setParameters(Bundle().apply { putInt(MediaCodec.PARAMETER_KEY_REQUEST_SYNC_FRAME, 0) })
            }
        }
    }

    /** 调整码率（派发到编码线程串行调用，杜绝与 close 竞争）。 */
    fun setBitrate(bps: Int) {
        if (closed) return
        handler.post {
            if (closed) return@post
            runCatching {
                codec.setParameters(Bundle().apply { putInt(MediaFormat.KEY_BIT_RATE, bps) })
            }
        }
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

        /** 预检硬件是否支持 HEVC Main10 (10-bit) 及目标分辨率。 */
        fun supportsHevc10Bit(width: Int, height: Int): Boolean {
            return runCatching {
                val infos = MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos
                infos.any { info ->
                    info.isEncoder && info.supportedTypes.any { t ->
                        if (!t.equals(MediaFormat.MIMETYPE_VIDEO_HEVC, ignoreCase = true)) return@any false
                        val caps = runCatching { info.getCapabilitiesForType(t) }.getOrNull() ?: return@any false
                        val sizeOk = runCatching { caps.videoCapabilities?.isSizeSupported(width, height) == true }.getOrElse { false }
                        val main10 = caps.profileLevels?.any {
                            it.profile == MediaCodecInfo.CodecProfileLevel.HEVCProfileMain10 ||
                                it.profile == MediaCodecInfo.CodecProfileLevel.HEVCProfileMain10HDR10
                        } == true
                        sizeOk && main10
                    }
                }
            }.getOrElse { false }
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
