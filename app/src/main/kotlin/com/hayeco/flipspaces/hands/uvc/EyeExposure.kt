package com.hayeco.flipspaces.hands.uvc

import android.content.Context
import com.hayeco.flipspaces.Log
import com.hayeco.flipspaces.core.uvc.UvcRequest
import com.hayeco.flipspaces.core.uvc.XrealEyeCamera

/**
 * Sets the XREAL Eye's backlight compensation and brightness for hand tracking once its stream is committed
 * ([XrealEyeCamera.exposure]); 8 December 2026. A number in a file named `backlight` or `brightness` in the Eye camera
 * folder ([EyeFrameDump]) overrides the value, for tuning without a new build.
 */
object EyeExposure {
    private const val TAG = "FlipSpacesHands"

    fun apply(context: Context, s: UvcCameraSession) {
        val pu = s.processingUnitId
        if (pu < 0) {
            Log.i(TAG, "XREAL Eye exposure: the camera lists no processing unit, left as it is")
            return
        }
        fun range(selector: Int, signed: Boolean): XrealEyeCamera.ControlRange? {
            val min = s.readControl(pu, selector, 2, UvcRequest.GET_MIN, signed) ?: return null
            val max = s.readControl(pu, selector, 2, UvcRequest.GET_MAX, signed) ?: return null
            val def = s.readControl(pu, selector, 2, UvcRequest.GET_DEF, signed) ?: return null
            if (max < min) return null
            return XrealEyeCamera.ControlRange(min, max, def.coerceIn(min, max), s.readControl(pu, selector, 2, UvcRequest.GET_CUR, signed))
        }
        val backlight = range(UvcRequest.PU_BACKLIGHT_COMPENSATION_CONTROL, signed = false)
        val brightness = range(UvcRequest.PU_BRIGHTNESS_CONTROL, signed = true)
        val plan = XrealEyeCamera.exposure(
            backlight, brightness,
            backlight = EyeFrameDump.number(context, "backlight"),
            brightness = EyeFrameDump.number(context, "brightness"),
        )
        val set = buildList {
            plan.backlight?.let { add("backlight compensation $it" + if (s.writeControl(pu, UvcRequest.PU_BACKLIGHT_COMPENSATION_CONTROL, 2, it)) "" else " (refused)") }
            plan.brightness?.let { add("brightness $it" + if (s.writeControl(pu, UvcRequest.PU_BRIGHTNESS_CONTROL, 2, it)) "" else " (refused)") }
        }
        fun label(r: XrealEyeCamera.ControlRange?) = r?.let { "${it.min} to ${it.max}, default ${it.default}, was ${it.current ?: "?"}" } ?: "no answer"
        Log.i(
            TAG,
            "XREAL Eye exposure: backlight compensation ${label(backlight)}; brightness ${label(brightness)}; " +
                (if (set.isEmpty()) "nothing set" else "set ${set.joinToString()}") +
                "; auto exposure mode ${s.readControl(s.cameraTerminalId, UvcRequest.CT_AE_MODE_CONTROL, 1, UvcRequest.GET_CUR) ?: "?"}",
        )
    }
}
