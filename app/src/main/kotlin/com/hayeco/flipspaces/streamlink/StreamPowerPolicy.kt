package com.hayeco.flipspaces.streamlink

import kotlin.math.abs

/**
 * 2.8.0 / 2.9.0: Pure power, frame-pacing & WiFi radio policy shared between the host wireless
 * streamer, the display wall compositor, and unit tests.
 */
object StreamPowerPolicy {
    const val IDLE_THRESHOLD_MS = 600L
    const val DEEP_IDLE_THRESHOLD_MS = 2_500L
    const val IDLE_FPS_NORMAL = 20
    const val IDLE_FPS_ECO = 12
    const val DEEP_IDLE_FPS_NORMAL = 8
    const val DEEP_IDLE_FPS_ECO = 5
    const val ECO_BITRATE_CAP_BPS = 14_000_000

    const val POSE_TX_MIN_INTERVAL_NS = 8_000_000L
    const val POSE_TX_STILL_INTERVAL_NS = 50_000_000L
    const val POSE_STILL_GYRO_RAD_S = 0.015f

    /**
     * 2-tier adaptive frame pacing: drops to 20/12 fps after [IDLE_THRESHOLD_MS], then to 8/5 fps
     * after [DEEP_IDLE_THRESHOLD_MS] of quiet static reading; any visual/head event wakes in <16ms.
     */
    fun effectiveFramePeriodNs(targetFps: Int, idleMs: Long, ecoMode: Boolean): Long {
        val baseFps = targetFps.coerceIn(15, 120)
        val effFps = when {
            idleMs < IDLE_THRESHOLD_MS -> baseFps
            idleMs < DEEP_IDLE_THRESHOLD_MS -> minOf(baseFps, if (ecoMode) IDLE_FPS_ECO else IDLE_FPS_NORMAL)
            else -> minOf(baseFps, if (ecoMode) DEEP_IDLE_FPS_ECO else DEEP_IDLE_FPS_NORMAL)
        }
        return 1_000_000_000L / effFps
    }

    /** Caps encoder bitrate in Eco mode to reduce thermal & WiFi radio power. */
    fun effectiveBitrateBps(requestedBps: Int, ecoMode: Boolean): Int =
        if (ecoMode) minOf(requestedBps, ECO_BITRATE_CAP_BPS) else requestedBps

    /**
     * Coalesces high-rate pre-fused VITURE POSE packets over UDP: up to 125 Hz when rotating,
     * dropping to 20 Hz keepalive while stationary.
     */
    fun shouldTransmitPose(elapsedNs: Long, gyroMagRadS: Float, quatDot: Float): Boolean {
        val moving = gyroMagRadS >= POSE_STILL_GYRO_RAD_S || (1f - abs(quatDot)) > 1e-6f
        val minIntervalNs = if (moving) POSE_TX_MIN_INTERVAL_NS else POSE_TX_STILL_INTERVAL_NS
        return elapsedNs >= minIntervalNs
    }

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
