package com.hayeco.flipspaces.core.spatial

/**
 * 1.6.16: AI 3D's power and heat guard. A depth map only changes when the window's picture does, so a window whose
 * picture has been still for [STILL_MS] needs no inference at all: its last map is still exactly right. Heat is the
 * other half: from [ThermalGuard.MODERATE] the maps come half as often, and from [ThermalGuard.SEVERE] not at all until
 * the phone cools. Both decisions live here, where they can be tested without GL or a phone.
 */
object DepthGuard {
    /** A window whose picture has not changed for this long counts as still (a static screen, a paused video). */
    const val STILL_MS = 1200L

    /** 2.8.0 Eco mode: cap AI 3D rate to ~12 Hz and hold earlier on static content. */
    const val ECO_MIN_PERIOD_MS = 83L
    const val ECO_STILL_MS = 800L

    /** 2.9.0: low-change luma thresholds & motion-adaptive AI 3D period scaling. */
    const val LOW_CHANGE_THRESHOLD = 0.004f
    const val SLOW_MOTION_SHIFT_PX = 0.35f
    const val SLOW_MOTION_LUMA_DIFF = 0.025f

    /** Adaptive POM raymarch step count (passed via uWarp.x; capped at 10 in Eco mode). */
    fun pomSteps(warpK: Float, ecoMode: Boolean): Int = when {
        ecoMode -> 10
        warpK < 0.045f -> 14
        else -> 18
    }

    /** Doubles inference period on slow-moving scenes where the 60 Hz motion field already tracks edges cleanly. */
    fun motionAdaptivePeriodMs(basePeriodMs: Long, shiftPx: Float, lumaDiff: Float): Long =
        if (shiftPx < SLOW_MOTION_SHIFT_PX && lumaDiff < SLOW_MOTION_LUMA_DIFF) basePeriodMs * 2L else basePeriodMs

    /** How often to ask for a map at [thermal] heat: the setting itself below moderate, half as often from moderate. */
    fun periodMs(baseMs: Long, thermal: Int): Long = if (thermal >= ThermalGuard.MODERATE) baseMs * 2 else baseMs

    /** 2.8.0: power-aware depth period scaling across [ThermalGuard.LIGHT], [ThermalGuard.MODERATE], and [ecoMode]. */
    fun effectivePeriodMs(baseMs: Long, thermal: Int, ecoMode: Boolean): Long {
        val floor = if (ecoMode) maxOf(baseMs, ECO_MIN_PERIOD_MS) else baseMs
        return when {
            thermal >= ThermalGuard.MODERATE -> if (ecoMode) (floor * 5L) / 2L else floor * 2L
            thermal == ThermalGuard.LIGHT -> if (ecoMode) (floor * 3L) / 2L else (floor * 5L) / 4L
            else -> floor
        }
    }

    fun effectiveStillMs(ecoMode: Boolean): Long = if (ecoMode) ECO_STILL_MS else STILL_MS

    /** Whether to submit nothing this frame: severe heat, or a window still for [STILL_MS]. */
    fun hold(thermal: Int, stillMs: Long): Boolean = thermal >= ThermalGuard.SEVERE || stillMs >= STILL_MS

    fun hold(thermal: Int, stillMs: Long, ecoMode: Boolean): Boolean =
        thermal >= ThermalGuard.SEVERE || stillMs >= effectiveStillMs(ecoMode)

    /**
     * Why the map is held ("heat", "still"), for the log and the Developer info line, or null when maps are being made.
     * Heat first: it outlasts the window becoming still again.
     */
    fun holdReason(thermal: Int, stillMs: Long): String? = when {
        thermal >= ThermalGuard.SEVERE -> "heat"
        stillMs >= STILL_MS -> "still"
        else -> null
    }

    fun holdReason(thermal: Int, stillMs: Long, ecoMode: Boolean): String? = when {
        thermal >= ThermalGuard.SEVERE -> "heat"
        stillMs >= effectiveStillMs(ecoMode) -> "still"
        else -> null
    }
}
