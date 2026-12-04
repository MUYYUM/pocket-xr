package com.hayeco.flipspaces.core.hands

import kotlin.math.exp

/**
 * Moves a tracked hand on every display frame between camera sightings (3 December 2026).
 *
 * Why: the hand cursor's glide was tuned for about 30 sightings a second (1.2.5), but measured rates are lower. Mike's
 * Flip 7 in PC VR got 5 to 10 a second (MediaPipe on the CPU, sightings 66 to 367 ms apart), and MrPopkorn's S23 Ultra
 * got about 20 a second, falling to 11 to 13 while a Chrome window was open and the hand model moved to the CPU. A 25 ms
 * glide reaches each sighting well before the next one, so a moving hand drew a staircase: in a replay of Mike's
 * recording the cursor stood still on 32 % of the display frames in which the hand moved. PC VR hands were held from
 * sighting to sighting with no glide at all (still on 84 % of those frames). Landmark noise was not the problem: a
 * still hand's cursor already spread about 0.1 degree.
 *
 * What: [sample] takes each new sighting's values (already filtered, for example by [OneEuroFilter]). [frame], every
 * display frame, carries the last sighting on along the recent velocity for up to one sighting interval, then glides
 * toward that point with a time constant of [glideShare] of the measured interval (never under [minGlideMs] nor over
 * [maxGlideMs]). At 30 sightings a second this is the 25 ms glide as before. In the replay of Mike's recording it cut
 * the still frames during movement from 32 % to 14 % and the frame to frame jerk by 42 %, for about 10 ms more lag; a
 * still hand spread the same.
 *
 * [stale] counts from when a sighting arrived, not when the camera took it: on a slow phone a picture is often 150 to
 * 260 ms old by the time its landmarks arrive, and the age at capture dropped the hand between nearly every sighting.
 */
class SightingGlide(
    val dims: Int,
    @Volatile var minGlideMs: Float = 25f,
    @Volatile var glideShare: Float = 0.5f,
    @Volatile var maxGlideMs: Float = 120f,
    /** Weight of each sighting's velocity in the carried velocity: lower is steadier, higher follows turns sooner. */
    val velocityWeight: Float = 0.3f,
    /** A hand whose last sighting arrived longer ago than this is gone. */
    @Volatile var staleMs: Long = 250L,
) {
    private val last = FloatArray(dims)
    private val velocity = FloatArray(dims)
    private val shown = FloatArray(dims)
    private var hasSample = false
    private var hasVelocity = false
    private var hasShown = false
    private var carrying = true
    private var sampleMs = 0L
    private var arrivedMs = 0L
    private var lastFrameMs = 0L

    /** The time between sightings, smoothed (ms); 0 until two have come. */
    var intervalMs = 0f
        private set

    /** True when [sampleMs] is a sighting this glide has not taken yet. */
    fun isNew(sampleMs: Long): Boolean = !hasSample || sampleMs != this.sampleMs

    /**
     * A sighting taken by the camera at [sampleMs] and arriving at [nowMs] (same clock). [carry] false holds it where
     * it is (for example while the fingers close for a pinch, so the click does not move the aim). A sighting already
     * taken, or older than the last, is ignored.
     */
    fun sample(values: FloatArray, sampleMs: Long, nowMs: Long, carry: Boolean = true) {
        require(values.size >= dims)
        if (hasSample && sampleMs <= this.sampleMs) return
        if (hasSample) {
            val dt = (sampleMs - this.sampleMs).toFloat()
            if (dt <= MAX_GAP_MS) {
                intervalMs = if (intervalMs <= 0f) dt else intervalMs + INTERVAL_WEIGHT * (dt - intervalMs)
                for (i in 0 until dims) {
                    val v = (values[i] - last[i]) / dt
                    velocity[i] = if (hasVelocity) velocity[i] + velocityWeight * (v - velocity[i]) else v
                }
                hasVelocity = true
            } else {
                velocity.fill(0f)
                hasVelocity = false
            }
        }
        values.copyInto(last, 0, 0, dims)
        this.sampleMs = sampleMs
        arrivedMs = nowMs
        hasSample = true
        carrying = carry
    }

    /** True when no sighting arrived in the last [staleMs] (or none ever). */
    fun stale(nowMs: Long): Boolean = !hasSample || nowMs - arrivedMs > staleMs

    /** The glide's time constant for the measured interval (ms). */
    fun glideMs(): Float =
        if (intervalMs <= 0f) minGlideMs else (glideShare * intervalMs).coerceIn(minGlideMs, maxOf(minGlideMs, maxGlideMs))

    /** Where to draw the hand at display time [nowMs], into [out] (also returned). Call after a first [sample]. */
    fun frame(nowMs: Long, out: FloatArray = FloatArray(dims)): FloatArray {
        check(hasSample) { "No sighting yet" }
        val ahead = if (carrying && hasVelocity) (nowMs - arrivedMs).toFloat().coerceIn(0f, intervalMs) else 0f
        if (!hasShown) {
            for (i in 0 until dims) shown[i] = last[i] + velocity[i] * ahead
            hasShown = true
        } else {
            val dt = (nowMs - lastFrameMs).coerceIn(0L, 100L).toFloat()
            val k = 1f - exp(-dt / glideMs())
            for (i in 0 until dims) shown[i] += (last[i] + velocity[i] * ahead - shown[i]) * k
        }
        lastFrameMs = nowMs
        shown.copyInto(out, 0, 0, dims)
        return out
    }

    /** The hand went away: the next sighting is drawn where it is, with no glide from the old place. */
    fun reset() {
        hasSample = false
        hasVelocity = false
        hasShown = false
        intervalMs = 0f
        velocity.fill(0f)
    }

    private companion object {
        /** Sightings further apart than this carry no velocity (the hand may have gone and come back). */
        const val MAX_GAP_MS = 300f
        const val INTERVAL_WEIGHT = 0.3f
    }
}
