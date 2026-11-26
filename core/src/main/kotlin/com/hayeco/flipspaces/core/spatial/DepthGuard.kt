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

    /** How often to ask for a map at [thermal] heat: the setting itself below moderate, half as often from moderate. */
    fun periodMs(baseMs: Long, thermal: Int): Long = if (thermal >= ThermalGuard.MODERATE) baseMs * 2 else baseMs

    /** Whether to submit nothing this frame: severe heat, or a window still for [STILL_MS]. */
    fun hold(thermal: Int, stillMs: Long): Boolean = thermal >= ThermalGuard.SEVERE || stillMs >= STILL_MS

    /**
     * Why the map is held ("heat", "still"), for the log and the Developer info line, or null when maps are being made.
     * Heat first: it outlasts the window becoming still again.
     */
    fun holdReason(thermal: Int, stillMs: Long): String? = when {
        thermal >= ThermalGuard.SEVERE -> "heat"
        stillMs >= STILL_MS -> "still"
        else -> null
    }
}
