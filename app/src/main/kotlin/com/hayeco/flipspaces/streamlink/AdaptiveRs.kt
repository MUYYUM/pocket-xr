package com.hayeco.flipspaces.streamlink

/**
 * 自适应 Reed-Solomon 冗余控制器（`RS(16+1)` ↔ `RS(16+3)`）：
 * - 在 0 丢包、低 RTT 的干净 5GHz 链路上仅发 1 片校验（6.25% 开销），把多余带宽让给画质清晰度；
 * - 一旦检测到丢包、NACK 请求或 RTT >= 25ms，瞬间抬升到 2~3 片校验并在冷却期内保持保护；
 * - 无新增丢包超过 [holdMs] 后逐级回落，避免突发干扰过后一直背负高冗余。
 */
internal class AdaptiveRsController(
    private val holdMs: Long = 5_000L,
    private val minLevel: Int = 1,
) {
    private var level: Int = 1
    private var lastBumpMs: Long = 0L
    private var lastStepDownMs: Long = 0L

    @Synchronized
    fun onLoss(lostCount: Int, nowMs: Long) {
        if (lostCount <= 0) return
        val next = if (lostCount >= 2) Wire.RS_PARITY_MAX else maxOf(1, level + 1).coerceAtMost(Wire.RS_PARITY_MAX)
        level = maxOf(level, next)
        lastBumpMs = nowMs
    }

    @Synchronized
    fun onRtt(rttMs: Float, nowMs: Long) {
        if (rttMs >= 25f && level < 2) {
            level = 2
            lastBumpMs = nowMs
        } else if (rttMs >= 20f && level < 1) {
            level = 1
            lastBumpMs = nowMs
        }
    }

    @Synchronized
    fun parityFor(dataCount: Int, nowMs: Long): Int {
        val floor = minLevel.coerceIn(0, 1)
        if (lastStepDownMs == 0L && lastBumpMs == 0L) {
            lastBumpMs = nowMs
        }
        val decayHold = if (level == 1 && floor == 0) holdMs * 2L else holdMs
        if (level > floor && nowMs - lastBumpMs >= decayHold && nowMs - lastStepDownMs >= holdMs) {
            level--
            lastStepDownMs = nowMs
        }
        val maxForBlock = when {
            dataCount >= 8 -> Wire.RS_PARITY_MAX
            dataCount >= 4 -> 2
            dataCount >= 2 -> 1
            else -> 0
        }
        return minOf(level, maxForBlock)
    }

    @Synchronized
    fun currentLevel(): Int = level

    @Synchronized
    fun reset() {
        level = 1
        lastBumpMs = 0L
        lastStepDownMs = 0L
    }
}
