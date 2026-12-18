package com.hayeco.flipspaces.core.hands

import java.util.Locale

/**
 * Hands too far away to be the wearer's, such as people's hands in a video on a monitor or TV in front of the
 * glasses (Mike, 5 Dec 2026: with a PC screen playing a video, the cursor moved and pinched over it with his hands
 * behind his back; the glasses camera saw two hands on his real monitor at 0.9 to 0.99 confidence).
 *
 * The glasses camera has one lens, so it cannot see depth; a hand's distance comes from its size in the picture
 * ([CameraModel.depthOf], unclamped). The wearer's own hands are never further than an arm, while a hand on a screen
 * is shown smaller than life and sits further off as well, so it looks far away. A hand whose size puts it beyond
 * [maxM] is dropped before the pointer sees it. A hand already being followed may go out to [followedMaxM] before it
 * is dropped, so a real hand stretched out does not flicker at the edge. A close-up video of hands near life size can
 * still pass.
 *
 * [line] sums up, every [LOG_EVERY_MS], how far the kept and the dropped hands looked, so the limits can be set from
 * real logs.
 */
class ScreenHands(
    private val camera: CameraModel = CameraModel(),
    val maxM: Float = MAX_M,
    val followedMaxM: Float = FOLLOWED_MAX_M,
) {
    init {
        require(maxM > 0f && followedMaxM >= maxM) { "The far limits must be positive, the followed one at least the other" }
    }

    /** Where the hands kept last frame were in the picture, to know a followed hand from a new one. */
    private var lastKept: List<Landmark> = emptyList()

    private val kept = mutableListOf<Float>()
    private val dropped = mutableListOf<Float>()
    private var since = Long.MIN_VALUE

    /** All hands dropped as too far, since the start. */
    var droppedTotal: Int = 0
        private set

    /**
     * How far [hand] looks by its size, metres, not clamped, taking it as an adult's hand. MediaPipe's own guess of its
     * size ([HandFrame.world]) is not used: for a false hand on a screen it guessed a tiny hand, so it looked near.
     */
    fun distance(hand: HandFrame): Float = camera.depthOf(hand, minM = 0f, maxM = Float.MAX_VALUE, adultSize = true)

    /** How far MediaPipe's own size guess puts [hand], for the log only. */
    private fun mediaPipeDistance(hand: HandFrame): Float = camera.depthOf(hand, minM = 0f, maxM = Float.MAX_VALUE)

    private var sampledMs: Long? = null
    private val samples = ArrayList<String>()

    /** Up to two hands a second as seen, for the log ([sampleLines]): to set the limits from real use. */
    private fun sample(h: HandFrame, d: Float, kept: Boolean) {
        sampledMs?.let { if (h.timestampMs >= it && h.timestampMs - it < SAMPLE_EVERY_MS) return }
        sampledMs = h.timestampMs
        val p = h.palmPoint
        val w = h[HandFrame.WRIST]
        val m = h[HandFrame.MIDDLE_MCP]
        val up = Math.toDegrees(kotlin.math.atan2((m.x - w.x).toDouble(), (w.y - m.y).toDouble()))
        samples += "Hand seen: %s, %.2f m by an adult's size (%.2f m by MediaPipe's), palm at %.2f, %.2f of the picture, %.3f wrist to knuckle, fingers %.0f deg from up, %s %.2f"
            .format(Locale.ROOT, if (kept) "kept" else "ignored", d, mediaPipeDistance(h), p.x, p.y, h.handSize, up,
                when (h.rightHand) { true -> "right"; false -> "left"; null -> "unnamed" }, h.score)
    }

    /** The hands sampled since the last call, one log line each. */
    fun sampleLines(): List<String> = if (samples.isEmpty()) emptyList() else samples.toList().also { samples.clear() }

    /** The hands of one frame that could be the wearer's. */
    fun keep(hands: List<HandFrame>): List<HandFrame> {
        if (hands.isEmpty()) {
            lastKept = emptyList()
            return hands
        }
        val out = ArrayList<HandFrame>(hands.size)
        for (h in hands) {
            val d = distance(h)
            val followed = lastKept.any { it.distanceTo(h.steadyPoint) < FOLLOW_RADIUS }
            val keep = d <= (if (followed) followedMaxM else maxM)
            sample(h, d, keep)
            if (keep) {
                out += h
                if (kept.size < SAMPLES) kept += d
            } else {
                droppedTotal++
                if (dropped.size < SAMPLES) dropped += d
            }
        }
        lastKept = out.map { it.steadyPoint }
        return out
    }

    /** A summary line once every [LOG_EVERY_MS] when any hand was seen, else null. */
    fun line(nowMs: Long): String? {
        if (since == Long.MIN_VALUE) since = nowMs
        if (nowMs - since < LOG_EVERY_MS) return null
        since = nowMs
        if (kept.isEmpty() && dropped.isEmpty()) return null
        val text = "Hand distance by size: kept %s; ignored as too far for an arm (beyond %.2f m, %.2f m for a followed hand) %s"
            .format(Locale.ROOT, spread(kept), maxM, followedMaxM, spread(dropped)) +
            if (dropped.isNotEmpty()) ", a hand on a screen?" else ""
        kept.clear()
        dropped.clear()
        return text
    }

    private fun spread(values: List<Float>): String {
        if (values.isEmpty()) return "none"
        val s = values.sorted()
        fun q(f: Float) = s[((s.size - 1) * f).toInt()]
        return "%d frames, %.2f / %.2f / %.2f m (low / middle / high)".format(Locale.ROOT, s.size, q(0.05f), q(0.5f), q(0.95f))
    }

    companion object {
        /**
         * Further than an adult's hand ever read, with room for a smaller hand. Mike's test on 5 Dec 2026 (Aura, the
         * monitor about 60 cm away showing a stream): his own hands read 0.21 to 0.39 m (about 500 frames, arm stretched
         * out included; the estimate reads short), the false hands on the monitor 0.93 to 2.25 m (about 350 frames).
         */
        const val MAX_M = 0.6f

        /** A followed hand's limit, a little further, so a hand at full stretch does not flicker. */
        const val FOLLOWED_MAX_M = 0.8f

        /** How near (in the picture's width) a hand must be to last frame's to count as the same one. */
        const val FOLLOW_RADIUS = 0.15f

        const val LOG_EVERY_MS = 10_000L
        const val SAMPLE_EVERY_MS = 500L
        private const val SAMPLES = 2000
    }
}
