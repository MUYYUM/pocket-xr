package com.hayeco.flipspaces.streamlink

/**
 * 2.8.0: Pure power & frame-pacing policy shared between the host wireless streamer, the display wall
 * compositor, and unit tests.
 */
object StreamPowerPolicy {
    const val IDLE_THRESHOLD_MS = 600L
    const val IDLE_FPS_NORMAL = 20
    const val IDLE_FPS_ECO = 12
    const val ECO_BITRATE_CAP_BPS = 14_000_000

    /**
     * Computes target GL/encode frame period in nanoseconds. Drops smoothly to [IDLE_FPS_NORMAL] (or
     * [IDLE_FPS_ECO] in Eco mode) once visual/head activity has been quiet for [IDLE_THRESHOLD_MS].
     */
    fun effectiveFramePeriodNs(targetFps: Int, idleMs: Long, ecoMode: Boolean): Long {
        val baseFps = targetFps.coerceIn(15, 120)
        val effFps = if (idleMs < IDLE_THRESHOLD_MS) {
            baseFps
        } else {
            minOf(baseFps, if (ecoMode) IDLE_FPS_ECO else IDLE_FPS_NORMAL)
        }
        return 1_000_000_000L / effFps
    }

    /** Caps encoder bitrate in Eco mode to reduce thermal & WiFi radio power. */
    fun effectiveBitrateBps(requestedBps: Int, ecoMode: Boolean): Int =
        if (ecoMode) minOf(requestedBps, ECO_BITRATE_CAP_BPS) else requestedBps

    /**
     * Decides whether the display-side multi-screen GL compositor needs to execute a draw+swap pass
     * for this VSync: continuous only in active 3DoF [WALL_3D]; otherwise strictly on-demand when
     * UI state changed ([sceneDirty]) or at least one host decoder produced a new frame ([anySlotDirty]).
     */
    fun shouldRenderWallFrame(
        isWall3d: Boolean,
        headTrackingEnabled: Boolean,
        hasVisibleSlots: Boolean,
        sceneDirty: Boolean,
        anySlotDirty: Boolean,
    ): Boolean {
        if (!hasVisibleSlots) return sceneDirty
        if (isWall3d && headTrackingEnabled) return true
        return sceneDirty || anySlotDirty
    }
}
