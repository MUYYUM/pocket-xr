package com.hayeco.flipspaces.streamlink

/**
 * 1.7.1: 手机无线串流原生 Reed-Solomon 纠错桥（复用 nanors）。
 * - 任一数据块内只要收到至少 `dataCount` 个任意分片（数据片+校验片），即可数学精确恢复全部最多 `parityCount` 个丢包；
 * - JVM / Robolectric 单元测试下自动安全降级为 `available = false`。
 */
object StreamRs {
    val available: Boolean = runCatching {
        System.loadLibrary("pocketxr_stream_rs")
        true
    }.getOrDefault(false)

    @JvmStatic
    private external fun nativeEncode(
        dataCount: Int,
        parityCount: Int,
        shardSize: Int,
        flatShards: ByteArray,
    ): Boolean

    @JvmStatic
    private external fun nativeDecode(
        dataCount: Int,
        parityCount: Int,
        shardSize: Int,
        flatShards: ByteArray,
        marks: ByteArray,
    ): Boolean

    fun encode(dataCount: Int, parityCount: Int, shardSize: Int, flatShards: ByteArray): Boolean {
        if (!available) return false
        return nativeEncode(dataCount, parityCount, shardSize, flatShards)
    }

    fun decode(dataCount: Int, parityCount: Int, shardSize: Int, flatShards: ByteArray, marks: ByteArray): Boolean {
        if (!available) return false
        return nativeDecode(dataCount, parityCount, shardSize, flatShards, marks)
    }
}
