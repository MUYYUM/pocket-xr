package com.hayeco.flipspaces.core.spatial

/**
 * 1.6.78 (a tester's XREAL Air 2 Pro: the picture drifted on a first session, no gyro bias saved yet): the one-time
 * hint in the Space to lay the glasses flat and still, so [HeadFusion] measures their static gyro bias in about 4 s
 * instead of pooling 20 s of worn rest. The fusion itself is not changed.
 *
 * Shown once head tracking has run [WAIT_MS] on a source that learns a static bias, while none is known; it goes
 * after [SHOW_MS] and comes back at most once, [AGAIN_MS] later. Once a static bias is known it goes for good; if it
 * had been shown, "Calibrated" follows, held while the glasses still lie still and for [CALIBRATED_MS] once they
 * move (picked up again), so it is seen.
 */
object RestHint {
    const val WAIT_MS = 5_000L
    const val SHOW_MS = 20_000L
    const val AGAIN_MS = 180_000L
    const val CALIBRATED_MS = 4_000L
    const val MAX_SHOWS = 2

    enum class Line { NONE, HINT, CALIBRATED }

    /**
     * [sinceMs]: when [line] last changed (or, for CALIBRATED, when the glasses first moved after it). [trackingSinceMs]:
     * when head tracking began, -1 while it is off. [done]: a static bias is known; nothing more is shown.
     */
    data class State(
        val line: Line = Line.NONE,
        val shows: Int = 0,
        val sinceMs: Long = -1L,
        val trackingSinceMs: Long = -1L,
        val done: Boolean = false,
    )

    fun next(s: State, nowMs: Long, tracking: Boolean, learnsStatic: Boolean, staticKnown: Boolean, lyingStill: Boolean): State {
        if (s.done) {
            if (s.line != Line.CALIBRATED) return s
            if (s.sinceMs < 0L) return if (lyingStill) s else s.copy(sinceMs = nowMs)
            return if (nowMs - s.sinceMs >= CALIBRATED_MS) s.copy(line = Line.NONE, sinceMs = nowMs) else s
        }
        if (staticKnown) {
            return if (s.shows > 0) s.copy(line = Line.CALIBRATED, sinceMs = if (lyingStill) -1L else nowMs, done = true)
            else s.copy(line = Line.NONE, sinceMs = nowMs, done = true)
        }
        if (!tracking || !learnsStatic) {
            return s.copy(line = Line.NONE, sinceMs = if (s.line == Line.HINT) nowMs else s.sinceMs, trackingSinceMs = -1L)
        }
        val since = if (s.trackingSinceMs < 0L) nowMs else s.trackingSinceMs
        val t = s.copy(trackingSinceMs = since)
        return when {
            t.line == Line.HINT -> if (nowMs - t.sinceMs >= SHOW_MS) t.copy(line = Line.NONE, sinceMs = nowMs) else t
            nowMs - since < WAIT_MS -> t
            t.shows == 0 -> t.copy(line = Line.HINT, shows = 1, sinceMs = nowMs)
            t.shows < MAX_SHOWS && nowMs - t.sinceMs >= AGAIN_MS -> t.copy(line = Line.HINT, shows = t.shows + 1, sinceMs = nowMs)
            else -> t
        }
    }
}
