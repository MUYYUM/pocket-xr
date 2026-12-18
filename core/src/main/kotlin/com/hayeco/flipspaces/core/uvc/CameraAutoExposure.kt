package com.hayeco.flipspaces.core.uvc

/**
 * Auto exposure for glasses cameras other than the XREAL Eye (which has its own tuning, [XrealEyeCamera.exposure]).
 *
 * 16 December 2026: a VITURE Luma Ultra's camera (Sonix 0C45:636B) gave a near-black hands preview outdoors in
 * daylight and no hand was ever found. Pocket XR left that camera on its own settings. A camera that starts in manual
 * exposure keeps whatever exposure time it had, so the plan turns auto exposure on when the camera offers it.
 * Not tried on a Luma Ultra yet: the cause of the dark picture is a lead, not proven.
 *
 * UVC 1.5 section 4.2.2.1.2, CT_AE_MODE_CONTROL: one byte, one bit per mode. GET_RES lists the modes the camera
 * supports. 1 manual, 2 auto (exposure time and iris), 4 shutter priority, 8 aperture priority (auto exposure time,
 * manual iris). Most webcams have no iris and offer 1 and 8.
 */
object CameraAutoExposure {
    const val MANUAL = 0x01
    const val AUTO = 0x02
    const val SHUTTER_PRIORITY = 0x04
    const val APERTURE_PRIORITY = 0x08

    /**
     * The AE mode to set, or null to leave the camera alone. [current] is GET_CUR and [supported] GET_RES; either may
     * be null when the camera doesn't answer.
     */
    fun plan(current: Int?, supported: Int?): Int? {
        if (current == null) return null
        if (current and (AUTO or APERTURE_PRIORITY) != 0) return null
        val modes = supported ?: return null
        return when {
            modes and APERTURE_PRIORITY != 0 -> APERTURE_PRIORITY
            modes and AUTO != 0 -> AUTO
            else -> null
        }
    }

    fun modeName(mode: Int?): String = when (mode) {
        null -> "?"
        MANUAL -> "manual"
        AUTO -> "auto"
        SHUTTER_PRIORITY -> "shutter priority"
        APERTURE_PRIORITY -> "aperture priority"
        else -> "0x" + Integer.toHexString(mode)
    }
}
