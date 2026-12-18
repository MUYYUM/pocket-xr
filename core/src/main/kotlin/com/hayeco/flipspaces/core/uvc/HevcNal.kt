package com.hayeco.flipspaces.core.uvc

/**
 * The NAL unit types in one HEVC access unit (Annex B, start codes 00 00 01 or 00 00 00 01), for knowing a keyframe
 * when one comes (8 December 2026, the XREAL Eye: after a frame the decoder never got, every picture until the next
 * keyframe is broken blocks, and MediaPipe was handed them).
 */
object HevcNal {
    /** The types of the NAL units in [data] up to [size]. */
    fun types(data: ByteArray, size: Int = data.size): List<Int> {
        val out = ArrayList<Int>(4)
        var i = 0
        val end = minOf(size, data.size)
        while (i + 3 < end) {
            if (data[i].toInt() == 0 && data[i + 1].toInt() == 0 && data[i + 2].toInt() == 1) {
                out += (data[i + 3].toInt() shr 1) and 0x3F
                i += 3
            } else {
                i++
            }
        }
        return out
    }

    /** Whether the access unit holds an intra random access point (types 16 to 23: BLA, IDR, CRA), which decodes alone. */
    fun isKeyframe(data: ByteArray, size: Int = data.size): Boolean = types(data, size).any { it in 16..23 }

}
