package com.hayeco.flipspaces.streamlink

/**
 * 1.7.0: 手机无线串流低延迟 Opus 音频编解码桥（96 kbps + In-Band FEC + PLC）。
 * 复用仓库内已预置的 libopus.a；JVM/Robolectric 单元测试下自动降级为 `available = false`。
 */
object StreamOpus {
    val available: Boolean = runCatching {
        System.loadLibrary("pocketxr_stream_opus")
        true
    }.getOrDefault(false)

    @JvmStatic
    private external fun nativeCreateEncoder(sampleRate: Int, channels: Int, bitrateBps: Int): Long

    @JvmStatic
    private external fun nativeEncode(
        handle: Long,
        pcmBytes: ByteArray,
        pcmOffset: Int,
        frameSamples: Int,
        channels: Int,
        outBytes: ByteArray,
        outMaxBytes: Int,
    ): Int

    @JvmStatic
    private external fun nativeDestroyEncoder(handle: Long)

    @JvmStatic
    private external fun nativeCreateDecoder(sampleRate: Int, channels: Int): Long

    @JvmStatic
    private external fun nativeDecode(
        handle: Long,
        opusBytesOrNull: ByteArray?,
        opusOffset: Int,
        opusLen: Int,
        outPcmBytes: ByteArray,
        frameSamples: Int,
        channels: Int,
        decodeFec: Boolean,
    ): Int

    @JvmStatic
    private external fun nativeDestroyDecoder(handle: Long)

    class Encoder(
        private val sampleRate: Int = Wire.AUDIO_SAMPLE_RATE,
        private val channels: Int = Wire.AUDIO_CHANNELS,
        bitrateBps: Int = 96_000,
    ) {
        @Volatile
        private var handle: Long = if (available) nativeCreateEncoder(sampleRate, channels, bitrateBps) else 0L

        @Volatile
        private var closed = false

        val isReady: Boolean get() = !closed && handle != 0L

        fun encode(pcmBytes: ByteArray, pcmOffset: Int, frameSamples: Int, outBytes: ByteArray): Int {
            val h = handle
            if (closed || h == 0L) return -1
            return nativeEncode(h, pcmBytes, pcmOffset, frameSamples, channels, outBytes, outBytes.size)
        }

        fun close() {
            if (closed) return
            closed = true
            val h = handle
            handle = 0L
            if (h != 0L) nativeDestroyEncoder(h)
        }
    }

    class Decoder(
        private val sampleRate: Int = Wire.AUDIO_SAMPLE_RATE,
        private val channels: Int = Wire.AUDIO_CHANNELS,
    ) {
        @Volatile
        private var handle: Long = if (available) nativeCreateDecoder(sampleRate, channels) else 0L

        @Volatile
        private var closed = false

        val isReady: Boolean get() = !closed && handle != 0L

        fun decode(
            opusBytesOrNull: ByteArray?,
            opusLen: Int,
            outPcmBytes: ByteArray,
            frameSamples: Int,
            decodeFec: Boolean = false,
            opusOffset: Int = 0,
        ): Int {
            val h = handle
            if (closed || h == 0L) return -1
            return nativeDecode(h, opusBytesOrNull, opusOffset, opusLen, outPcmBytes, frameSamples, channels, decodeFec)
        }

        fun close() {
            if (closed) return
            closed = true
            val h = handle
            handle = 0L
            if (h != 0L) nativeDestroyDecoder(h)
        }
    }
}
