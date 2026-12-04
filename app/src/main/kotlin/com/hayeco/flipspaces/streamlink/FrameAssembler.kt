package com.hayeco.flipspaces.streamlink

import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * UDP 视频分片重组器（与端上和桌面端共享的线格式规则一致）：
 * - 按 `maxEnd = max(frag * MAX_FRAGMENT + dataLen)` 精确截断帧长，避免尾部残留 0 字节；
 * - 校验分片总数与偏移上限，防止畸形包触发 OOM；
 * - 按分片位图去重，防止重复 UDP 包提前触发不完整帧解码；
 * - 统计丢片/跳帧数供上层触发 IDR 请求与拥塞反馈。
 */
internal class FrameAssembler {

    data class Frame(
        val id: Int,
        val data: ByteArray,
        val ptsMs: Long,
        val keyframe: Boolean,
    )

    private var curFrameId = -1
    private var curFrags = 0
    private var curGot = 0
    private var curData = ByteArray(0)
    private var curSeen = BooleanArray(0)
    private var curEnd = 0
    private var curKey = false
    private var curPts = 0L

    private var lastFrameId = -1
    private var lostFragments = 0

    fun push(packet: Wire.Packet): Frame? {
        if (packet.type != Wire.TYPE_VIDEO) return null
        val payload = packet.payload
        if (payload.size < Wire.VIDEO_TAIL) return null

        val bb = ByteBuffer.wrap(payload).order(ByteOrder.LITTLE_ENDIAN)
        val id = bb.int
        val frag = bb.short.toInt() and 0xFFFF
        val frags = bb.short.toInt() and 0xFFFF
        val pts = bb.int.toLong() and 0xFFFF_FFFFL
        val dataLen = payload.size - Wire.VIDEO_TAIL

        if (frags <= 0 || frags > MAX_FRAGS || frag >= frags || dataLen <= 0) {
            lostFragments++
            return null
        }
        val offset = frag * Wire.MAX_FRAGMENT
        if (offset + dataLen > Wire.MAX_FRAME) {
            lostFragments++
            return null
        }

        if (curFrameId == -1) {
            if (lastFrameId >= 0 && id <= lastFrameId && lastFrameId - id < REORDER_WINDOW) {
                return null
            }
            if (lastFrameId >= 0 && id > lastFrameId + 1) {
                lostFragments += (id - lastFrameId - 1)
            }
            startFrame(id, frags, pts, packet.keyframe)
        } else if (id != curFrameId) {
            if (id < curFrameId && curFrameId - id < REORDER_WINDOW) {
                return null
            }
            if (curGot in 1 until curFrags) {
                lostFragments += (curFrags - curGot)
            }
            if (id > curFrameId + 1) {
                lostFragments += (id - curFrameId - 1)
            }
            startFrame(id, frags, pts, packet.keyframe)
        }

        if (frags != curFrags || frag >= curSeen.size) {
            lostFragments++
            return null
        }
        if (curSeen[frag]) {
            return null
        }

        System.arraycopy(payload, Wire.VIDEO_TAIL, curData, offset, dataLen)
        curSeen[frag] = true
        curGot++
        val end = offset + dataLen
        if (end > curEnd) curEnd = end
        if (packet.keyframe) curKey = true

        if (curGot >= curFrags) {
            val out = curData.copyOf(curEnd)
            lastFrameId = curFrameId
            curFrameId = -1
            curGot = 0
            curFrags = 0
            return Frame(id, out, curPts, curKey)
        }
        return null
    }

    fun takeLost(): Int {
        val n = lostFragments
        lostFragments = 0
        return n
    }

    fun reset() {
        curFrameId = -1
        curFrags = 0
        curGot = 0
        curEnd = 0
        curKey = false
        curPts = 0L
        lastFrameId = -1
        lostFragments = 0
    }

    private fun startFrame(id: Int, frags: Int, pts: Long, keyframe: Boolean) {
        curFrameId = id
        curFrags = frags
        curGot = 0
        curEnd = 0
        curKey = keyframe
        curPts = pts
        val needed = frags * Wire.MAX_FRAGMENT
        if (curData.size < needed) curData = ByteArray(needed)
        curSeen = BooleanArray(frags)
    }

    companion object {
        const val MAX_FRAGS = Wire.MAX_FRAME / Wire.MAX_FRAGMENT + 2
        private const val REORDER_WINDOW = 10_000
    }
}
