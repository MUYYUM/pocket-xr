package com.hayeco.flipspaces.hands.uvc

import com.hayeco.flipspaces.Log
import com.hayeco.flipspaces.core.uvc.CameraAutoExposure
import com.hayeco.flipspaces.core.uvc.UvcRequest

/**
 * Glasses cameras other than the XREAL Eye: turns auto exposure on when the camera started in manual exposure
 * ([CameraAutoExposure]), and logs the exposure settings so a dark hands preview can be traced. 16 December 2026.
 */
object CameraExposure {
    private const val TAG = "FlipSpacesHands"

    fun apply(s: UvcCameraSession) {
        val ct = s.cameraTerminalId
        if (ct < 0) {
            Log.i(TAG, "Camera exposure: the camera lists no camera terminal, left as it is")
            return
        }
        val current = s.readControl(ct, UvcRequest.CT_AE_MODE_CONTROL, 1, UvcRequest.GET_CUR)
        val supported = s.readControl(ct, UvcRequest.CT_AE_MODE_CONTROL, 1, UvcRequest.GET_RES)
        val plan = CameraAutoExposure.plan(current, supported)
        val set = plan?.let { mode ->
            "; set ${CameraAutoExposure.modeName(mode)}" +
                if (s.writeControl(ct, UvcRequest.CT_AE_MODE_CONTROL, 1, mode)) "" else " (refused)"
        } ?: ""
        fun exposure(request: Int) = s.readControl(ct, UvcRequest.CT_EXPOSURE_TIME_ABSOLUTE_CONTROL, 4, request)
        Log.i(
            TAG,
            "Camera exposure: auto exposure mode ${CameraAutoExposure.modeName(current)}, modes offered " +
                (supported?.let { "0x" + Integer.toHexString(it) } ?: "?") +
                "; exposure time ${exposure(UvcRequest.GET_CUR) ?: "?"} (${exposure(UvcRequest.GET_MIN) ?: "?"} to " +
                "${exposure(UvcRequest.GET_MAX) ?: "?"}, x100 us)" + set,
        )
    }
}
