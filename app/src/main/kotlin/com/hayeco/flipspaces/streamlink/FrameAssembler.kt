package com.hayeco.flipspaces.streamlink

import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * UDP 视频分片重组器（零拷贝解析 + 交错 XOR / 原生 nanors Reed-Solomon 纠错）：
 * - 通过 [pushRaw] 直接从收包缓冲区解析并拷贝进帧缓冲区，消除每包 `ByteArray` 堆分配；
 * - 支持交错步长 XOR FEC（动态尾块兼容）与 [Wire.TYPE_VIDEO_RS] 多包任意丢包数学恢复；
 * - 按 `maxEnd = max(frag * MAX_FRAGMENT + dataLen)` 精确截断帧长，防止越界与 OOM。
 */
internal class FrameAssembler(
    private val rsSolver: (dataCount: Int, parityCount: Int, shardSize: Int, flatShards: ByteArray, marks: ByteArray) -> Boolean =
        { d, p, s, f, m -> StreamRs.decode(d, p, s, f, m) },
) {

    data class Frame(
        val id: Int,
        val data: ByteArray,
        val ptsMs: Long,
        val keyframe: Boolean,
    )

    private class FecParity(
        val groupStart: Int,
        val groupCount: Int,
        val stride: Int,
        val lenXor: Int,
        val data: ByteArray,
    )

    private class RsGroup(
        val blockStart: Int,
        val dataCount: Int,
        val parityCount: Int,
        val shards: Array<ByteArray?> = arrayOfNulls(parityCount),
    )

    private var curFrameId = -1
    private var curFrags = 0
    private var curGot = 0
    private var curData = ByteArray(0)
    private var curSeen = BooleanArray(0)
    private var curNacked = BooleanArray(0)
    private var curLens = IntArray(0)
    private var curMaxFrag = -1
    private var curEnd = 0
    private var curKey = false
    private var curPts = 0L
    private val fecGroups = ArrayList<FecParity>()
    private val rsGroups = ArrayList<RsGroup>()

    // 可复用 RS 解码工作区，避免恢复时分配内存
    private var rsFlatBuf = ByteArray((Wire.RS_DATA_MAX + Wire.RS_PARITY_MAX) * Wire.RS_SHARD_SIZE)
    private var rsMarks = ByteArray(Wire.RS_DATA_MAX + Wire.RS_PARITY_MAX)

    private var lastFrameId = -1
    private var lostFragments = 0
    private var fecRecovered = 0

    fun push(packet: Wire.Packet): Frame? =
        pushRaw(packet.type, packet.keyframe, packet.rsv, packet.payload, 0, packet.payload.size)

    fun pushRaw(
        type: Int,
        keyframe: Boolean,
        rsv: Int,
        buf: ByteArray,
        payloadOffset: Int,
        payloadLen: Int,
    ): Frame? = when (type) {
        Wire.TYPE_VIDEO -> pushVideoRaw(keyframe, buf, payloadOffset, payloadLen)
        Wire.TYPE_VIDEO_FEC -> pushFecRaw(keyframe, rsv, buf, payloadOffset, payloadLen)
        Wire.TYPE_VIDEO_RS -> pushRsRaw(keyframe, buf, payloadOffset, payloadLen)
        else -> null
    }

    private fun pushVideoRaw(keyframe: Boolean, buf: ByteArray, off: Int, len: Int): Frame? {
        if (len < Wire.VIDEO_TAIL || off < 0 || off + len > buf.size) return null

        val id = intLE(buf, off)
        val frag = u16LE(buf, off + 4)
        val frags = u16LE(buf, off + 6)
        val pts = u32LE(buf, off + 8)
        val dataLen = len - Wire.VIDEO_TAIL

        if (frags <= 0 || frags > MAX_FRAGS || frag >= frags || dataLen <= 0 || dataLen > Wire.MAX_FRAGMENT) {
            lostFragments++
            return null
        }
        val dstOff = frag * Wire.MAX_FRAGMENT
        if (dstOff + dataLen > Wire.MAX_FRAME) {
            lostFragments++
            return null
        }

        if (!ensureActiveFrame(id, frags, pts, keyframe)) {
            return null
        }
        if (frags != curFrags || frag >= curSeen.size) {
            lostFragments++
            return null
        }
        if (curSeen[frag]) {
            return null
        }

        System.arraycopy(buf, off + Wire.VIDEO_TAIL, curData, dstOff, dataLen)
        curSeen[frag] = true
        curLens[frag] = dataLen
        curGot++
        if (frag > curMaxFrag) curMaxFrag = frag
        val end = dstOff + dataLen
        if (end > curEnd) curEnd = end
        if (keyframe) curKey = true

        tryRecoverAll()
        return maybeFinishFrame()
    }

    fun pushFec(packet: Wire.Packet): Frame? =
        if (packet.type == Wire.TYPE_VIDEO_FEC) pushFecRaw(packet.keyframe, packet.rsv, packet.payload, 0, packet.payload.size) else null

    private fun pushFecRaw(keyframe: Boolean, rsv: Int, buf: ByteArray, off: Int, len: Int): Frame? {
        if (len < Wire.FEC_TAIL || off < 0 || off + len > buf.size) return null

        val id = intLE(buf, off)
        val groupStart = u16LE(buf, off + 4)
        val groupCount = u16LE(buf, off + 6)
        val frags = u16LE(buf, off + 8)
        val pts = u32LE(buf, off + 10)
        val lenXor = u16LE(buf, off + 14)
        val dataLen = len - Wire.FEC_TAIL
        val stride = if (rsv in 1..8) rsv else 1

        if (frags <= 0 || frags > MAX_FRAGS || groupCount < 2 || groupCount > Wire.FEC_GROUP ||
            groupStart + (groupCount - 1) * stride >= frags || dataLen <= 0 || dataLen > Wire.MAX_FRAGMENT
        ) {
            return null
        }

        if (!ensureActiveFrame(id, frags, pts, keyframe)) return null
        if (frags != curFrags) return null
        if (fecGroups.any { it.groupStart == groupStart && it.stride == stride }) return null

        val parity = buf.copyOfRange(off + Wire.FEC_TAIL, off + len)
        fecGroups += FecParity(groupStart, groupCount, stride, lenXor, parity)
        if (keyframe) curKey = true

        tryRecoverAll()
        return maybeFinishFrame()
    }

    private fun pushRsRaw(keyframe: Boolean, buf: ByteArray, off: Int, len: Int): Frame? {
        if (len < Wire.RS_TAIL || off < 0 || off + len > buf.size) return null
        val shardLen = len - Wire.RS_TAIL
        if (shardLen != Wire.RS_SHARD_SIZE) return null

        val id = intLE(buf, off)
        val blockStart = u16LE(buf, off + 4)
        val dataCount = u16LE(buf, off + 6)
        val parityIdx = buf[off + 8].toInt() and 0xFF
        val parityCount = buf[off + 9].toInt() and 0xFF
        val frags = u16LE(buf, off + 10)
        val pts = u32LE(buf, off + 12)

        if (frags <= 0 || frags > MAX_FRAGS ||
            dataCount !in 2..Wire.RS_DATA_MAX ||
            parityCount !in 1..Wire.RS_PARITY_MAX ||
            parityIdx >= parityCount ||
            blockStart + dataCount > frags
        ) {
            return null
        }

        if (!ensureActiveFrame(id, frags, pts, keyframe)) return null
        if (frags != curFrags) return null

        var group = rsGroups.firstOrNull {
            it.blockStart == blockStart && it.dataCount == dataCount && it.parityCount == parityCount
        }
        if (group == null) {
            if (rsGroups.size >= 256) return null
            group = RsGroup(blockStart, dataCount, parityCount)
            rsGroups += group
        }
        if (group.shards[parityIdx] == null) {
            group.shards[parityIdx] = buf.copyOfRange(off + Wire.RS_TAIL, off + len)
        }
        if (keyframe) curKey = true

        tryRecoverAll()
        return maybeFinishFrame()
    }

    fun takeLost(): Int {
        val n = lostFragments
        lostFragments = 0
        return n
    }

    fun takeRecovered(): Int {
        val n = fecRecovered
        fecRecovered = 0
        return n
    }

    /**
     * 收集当前未完成帧确定丢失、且无法被 FEC 数学救回的分片索引以触发选择性 NACK 单片重传。
     * 每个分片每帧最多 NACK 一次（[curNacked] 去重）。返回 `Pair(frameId, count)`。
     */
    fun collectNackFrags(out: IntArray, maxCount: Int = Wire.NACK_MAX_FRAGS): Pair<Int, Int> {
        val fid = curFrameId
        if (fid < 0 || curGot >= curFrags || curFrags <= 1 || out.isEmpty()) return -1 to 0
        val cap = minOf(maxCount, out.size)
        var n = 0

        // A. RS 组内检验包到达后确认缺片数 > 组内 parityCount 时，立即对确切无法恢复的缺失片发起 NACK
        for (g in rsGroups) {
            if (n >= cap) break
            val endFrag = minOf(curFrags, g.blockStart + g.dataCount)
            var availParity = 0
            for (p in 0 until g.parityCount) {
                if (g.shards[p] != null) availParity++
            }
            if (availParity == 0) continue
            var missing = 0
            for (k in g.blockStart until endFrag) {
                if (!curSeen[k]) missing++
            }
            if (missing > g.parityCount && curMaxFrag >= endFrag - 1) {
                for (k in g.blockStart until endFrag) {
                    if (n >= cap) break
                    if (!curSeen[k] && !curNacked[k]) {
                        curNacked[k] = true
                        out[n++] = k
                    }
                }
            }
        }

        // B. 序号前推超过乱序容限（4 片）仍未见且暂无组内恢复希望的空洞
        val safeBorder = if (rsGroups.isEmpty()) curMaxFrag - 4 else curMaxFrag - Wire.RS_DATA_MAX - 4
        if (n < cap && safeBorder >= 0) {
            val lim = minOf(safeBorder, curFrags - 1)
            for (i in 0..lim) {
                if (n >= cap) break
                if (!curSeen[i] && !curNacked[i]) {
                    curNacked[i] = true
                    out[n++] = i
                }
            }
        }
        return if (n > 0) fid to n else -1 to 0
    }

    fun reset() {
        curFrameId = -1
        curFrags = 0
        curGot = 0
        curMaxFrag = -1
        curEnd = 0
        curKey = false
        curPts = 0L
        fecGroups.clear()
        rsGroups.clear()
        lastFrameId = -1
        lostFragments = 0
        fecRecovered = 0
    }

    private fun ensureActiveFrame(id: Int, frags: Int, pts: Long, keyframe: Boolean): Boolean {
        if (curFrameId == -1) {
            if (lastFrameId >= 0 && id <= lastFrameId && lastFrameId - id < REORDER_WINDOW) {
                return false
            }
            if (lastFrameId >= 0 && id > lastFrameId + 1) {
                lostFragments += (id - lastFrameId - 1)
            }
            startFrame(id, frags, pts, keyframe)
        } else if (id != curFrameId) {
            if (id < curFrameId && curFrameId - id < REORDER_WINDOW) {
                return false
            }
            if (curGot in 1 until curFrags) {
                lostFragments += (curFrags - curGot)
            }
            if (id > curFrameId + 1) {
                lostFragments += (id - curFrameId - 1)
            }
            startFrame(id, frags, pts, keyframe)
        }
        return true
    }

    private fun tryRecoverAll() {
        if (curGot >= curFrags) return
        if (rsGroups.isNotEmpty()) tryRecoverRs()
        if (curGot < curFrags && fecGroups.isNotEmpty()) tryRecoverFec()
    }

    private fun tryRecoverRs() {
        val shardSize = Wire.RS_SHARD_SIZE
        for (g in rsGroups) {
            if (curGot >= curFrags) return
            val endFrag = g.blockStart + g.dataCount
            if (endFrag > curSeen.size) continue

            var missingData = 0
            for (k in g.blockStart until endFrag) {
                if (!curSeen[k]) missingData++
            }
            if (missingData == 0 || missingData > g.parityCount) continue

            var availParity = 0
            for (p in 0 until g.parityCount) {
                if (g.shards[p] != null) availParity++
            }
            if (missingData > availParity) continue

            val totalShards = g.dataCount + g.parityCount
            val needBytes = totalShards * shardSize
            if (rsFlatBuf.size < needBytes) rsFlatBuf = ByteArray(needBytes)
            if (rsMarks.size < totalShards) rsMarks = ByteArray(totalShards)
            val flat = rsFlatBuf
            val marks = rsMarks

            for (d in 0 until g.dataCount) {
                val fragIdx = g.blockStart + d
                val sOff = d * shardSize
                if (curSeen[fragIdx]) {
                    marks[d] = 0
                    val fLen = curLens[fragIdx]
                    flat[sOff] = (fLen and 0xFF).toByte()
                    flat[sOff + 1] = ((fLen ushr 8) and 0xFF).toByte()
                    java.util.Arrays.fill(flat, sOff + 2, sOff + shardSize, 0.toByte())
                    System.arraycopy(curData, fragIdx * Wire.MAX_FRAGMENT, flat, sOff + 2, fLen)
                } else {
                    marks[d] = 1
                }
            }
            for (p in 0 until g.parityCount) {
                val sOff = (g.dataCount + p) * shardSize
                val parity = g.shards[p]
                if (parity != null) {
                    marks[g.dataCount + p] = 0
                    System.arraycopy(parity, 0, flat, sOff, shardSize)
                } else {
                    marks[g.dataCount + p] = 1
                }
            }

            if (rsSolver(g.dataCount, g.parityCount, shardSize, flat, marks)) {
                for (d in 0 until g.dataCount) {
                    if (marks[d].toInt() == 0) continue
                    val fragIdx = g.blockStart + d
                    val sOff = d * shardSize
                    val recLen = (flat[sOff].toInt() and 0xFF) or ((flat[sOff + 1].toInt() and 0xFF) shl 8)
                    val dstOff = fragIdx * Wire.MAX_FRAGMENT
                    if (recLen <= 0 || recLen > Wire.MAX_FRAGMENT || dstOff + recLen > Wire.MAX_FRAME) {
                        continue
                    }
                    System.arraycopy(flat, sOff + 2, curData, dstOff, recLen)
                    curSeen[fragIdx] = true
                    curLens[fragIdx] = recLen
                    curGot++
                    val end = dstOff + recLen
                    if (end > curEnd) curEnd = end
                    fecRecovered++
                }
            }
        }
    }

    private fun tryRecoverFec() {
        if (fecGroups.isEmpty() || curGot >= curFrags) return
        var progressed: Boolean
        do {
            progressed = false
            for (g in fecGroups) {
                val lastIdx = g.groupStart + (g.groupCount - 1) * g.stride
                if (lastIdx >= curSeen.size) continue
                var missing = -1
                var missingCount = 0
                var presentLenXor = 0
                for (j in 0 until g.groupCount) {
                    val k = g.groupStart + j * g.stride
                    if (!curSeen[k]) {
                        missing = k
                        missingCount++
                        if (missingCount > 1) break
                    } else {
                        presentLenXor = presentLenXor xor curLens[k]
                    }
                }
                if (missingCount == 1 && missing >= 0) {
                    val recLen = g.lenXor xor presentLenXor
                    val offset = missing * Wire.MAX_FRAGMENT
                    if (recLen <= 0 || recLen > g.data.size || recLen > Wire.MAX_FRAGMENT || offset + recLen > Wire.MAX_FRAME) {
                        continue
                    }
                    for (i in 0 until recLen) {
                        var v = g.data[i].toInt() and 0xFF
                        for (j in 0 until g.groupCount) {
                            val k = g.groupStart + j * g.stride
                            if (k != missing && i < curLens[k]) {
                                v = v xor (curData[k * Wire.MAX_FRAGMENT + i].toInt() and 0xFF)
                            }
                        }
                        curData[offset + i] = v.toByte()
                    }
                    curSeen[missing] = true
                    curLens[missing] = recLen
                    curGot++
                    val end = offset + recLen
                    if (end > curEnd) curEnd = end
                    fecRecovered++
                    progressed = true
                }
            }
        } while (progressed && curGot < curFrags)
    }

    private fun maybeFinishFrame(): Frame? {
        if (curGot < curFrags || curFrags <= 0) return null
        val id = curFrameId
        val out = curData.copyOf(curEnd)
        lastFrameId = id
        curFrameId = -1
        curGot = 0
        curFrags = 0
        curMaxFrag = -1
        fecGroups.clear()
        rsGroups.clear()
        return Frame(id, out, curPts, curKey)
    }

    private fun startFrame(id: Int, frags: Int, pts: Long, keyframe: Boolean) {
        curFrameId = id
        curFrags = frags
        curGot = 0
        curMaxFrag = -1
        curEnd = 0
        curKey = keyframe
        curPts = pts
        fecGroups.clear()
        rsGroups.clear()
        val needed = frags * Wire.MAX_FRAGMENT
        if (curData.size < needed) curData = ByteArray(needed)
        if (curSeen.size < frags) curSeen = BooleanArray(frags) else java.util.Arrays.fill(curSeen, 0, frags, false)
        if (curNacked.size < frags) curNacked = BooleanArray(frags) else java.util.Arrays.fill(curNacked, 0, frags, false)
        curLens = IntArray(frags)
    }

    private fun intLE(b: ByteArray, o: Int): Int =
        (b[o].toInt() and 0xFF) or
            ((b[o + 1].toInt() and 0xFF) shl 8) or
            ((b[o + 2].toInt() and 0xFF) shl 16) or
            ((b[o + 3].toInt() and 0xFF) shl 24)

    private fun u16LE(b: ByteArray, o: Int): Int =
        (b[o].toInt() and 0xFF) or ((b[o + 1].toInt() and 0xFF) shl 8)

    private fun u32LE(b: ByteArray, o: Int): Long = intLE(b, o).toLong() and 0xFFFF_FFFFL

    companion object {
        const val MAX_FRAGS = Wire.MAX_FRAME / Wire.MAX_FRAGMENT + 2
        private const val REORDER_WINDOW = 10_000
    }
}
