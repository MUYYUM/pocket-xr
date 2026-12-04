package com.hayeco.flipspaces.streamout

import android.media.MediaCodec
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
    private val onFrame: (ByteBuffer, ptsMs: Long, keyframe: Boolean) -> Unit,
) {
    private val thread = HandlerThread("stream-encoder").apply { start() }
    private val handler = Handler(thread.looper)
    private val codec: MediaCodec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
    lateinit var inputSurface: android.view.Surface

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
        val f = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, width, height)
        f.setInteger(MediaFormat.KEY_COLOR_FORMAT, android.media.MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
        f.setInteger(MediaFormat.KEY_BIT_RATE, initialBitrate)
        f.setInteger(MediaFormat.KEY_BITRATE_MODE, 2) // BITRATE_MODE_CBR
        f.setInteger(MediaFormat.KEY_FRAME_RATE, fps)
        f.setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
        // 实时编码：无 B 帧（H.264 的关键帧自带 SPS/PPS，HEVC 不带，见 1.6.52 调试记录）
        f.setInteger(MediaFormat.KEY_PROFILE, 1) // Baseline
        codec.configure(f, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
        inputSurface = codec.createInputSurface() // 必须在 configure 之后
        codec.start()
        readCsd(codec.outputFormat, "after start")
        handler.post(drain)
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
