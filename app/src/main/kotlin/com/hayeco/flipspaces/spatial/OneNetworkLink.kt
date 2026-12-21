package com.hayeco.flipspaces.spatial

import android.content.Context
import android.hardware.usb.UsbManager
import android.os.SystemClock
import com.hayeco.flipspaces.Log
import com.hayeco.flipspaces.core.spatial.HeadImuTransport
import com.hayeco.flipspaces.core.spatial.HeadTrackingStatus
import com.hayeco.flipspaces.core.spatial.OneNetworkStep
import com.hayeco.flipspaces.core.spatial.OneNetworkSwitch
import com.hayeco.flipspaces.core.uvc.XrealEyeCamera
import com.hayeco.flipspaces.hands.UsbPrompt
import com.hayeco.flipspaces.hands.uvc.XrealEyeControl

/**
 * 1.6.80.3-nettest1 ([OneNetworkSwitch]): One series glasses that list no USB network. Asks for USB access, then asks the
 * glasses once (at most every [OneNetworkSwitch.COOLDOWN_MS]) to turn their network on, and waits for them to come
 * back with it. Blocking: the head tracker's own thread.
 */
object OneNetworkLink {
    private const val TAG = "PocketXR-OneNet"
    private const val POLL_MS = 250L

    @Volatile private var lastTryMs: Long? = null
    @Volatile private var lastStep: Pair<OneNetworkStep, String>? = null

    /**
     * The status for One series glasses with no USB network, or null when there are none (or they came back with one).
     * [stop] ends the wait after a set early.
     */
    fun check(context: Context, stop: () -> Boolean): HeadTrackingStatus.OneWithoutNetwork? {
        val glasses = OneNetworkSwitch.glassesWithoutNetwork(GlassesUsbList.read(context)) ?: return null
        val labels = glasses.infos.map { it.label() }
        fun status(step: OneNetworkStep, detail: String = "") =
            HeadTrackingStatus.OneWithoutNetwork(glasses.vendorId, glasses.productId, labels, step, detail)
        val usb = context.getSystemService(UsbManager::class.java)
        val device = runCatching { usb.deviceList.values.toList() }.getOrDefault(emptyList())
            .firstOrNull { it.vendorId == glasses.vendorId && it.productId == glasses.productId } ?: return null
        if (!usb.hasPermission(device)) {
            UsbPrompt.askIfDue(context, device, "the glasses' USB network")
            return status(OneNetworkStep.NEEDS_ACCESS)
        }
        val now = SystemClock.uptimeMillis()
        if (!OneNetworkSwitch.mayTry(lastTryMs, now)) {
            return lastStep?.let { status(it.first, it.second) } ?: status(OneNetworkStep.NOT_BACK, "asked before")
        }
        lastTryMs = now
        Log.i(TAG, "XREAL One series glasses (USB %04X:%04X, %s) list no NCM or ECM: asking them to turn their USB network on"
            .format(glasses.vendorId, glasses.productId, labels.joinToString(", ")))
        val result = runCatching { XrealEyeControl.networkOn(usb, device) }.getOrElse { e ->
            val why = "${e.javaClass.simpleName}: ${e.message}"
            Log.w(TAG, "USB network set failed: $why")
            lastStep = OneNetworkStep.FAILED to why
            return status(OneNetworkStep.FAILED, why)
        }
        val detail = "0xD2 ${result.configText}; set ${result.answer}"
        if (!result.opened) {
            lastStep = OneNetworkStep.FAILED to "the glasses' HID control interface could not be opened"
            return status(OneNetworkStep.FAILED, lastStep!!.second)
        }
        if (!result.sent) {
            val step = if (OneNetworkSwitch.decide(result.config) == OneNetworkSwitch.Decision.ALREADY_ON) OneNetworkStep.ALREADY_ON else OneNetworkStep.FAILED
            lastStep = step to detail
            return status(step, detail)
        }
        val start = SystemClock.uptimeMillis()
        var last = ""
        while (!stop() && SystemClock.uptimeMillis() - start < OneNetworkSwitch.BACK_TIMEOUT_MS) {
            val now2 = runCatching { usb.deviceList.values.filter { it.vendorId == XrealEyeCamera.XREAL_VENDOR } }.getOrDefault(emptyList())
            val line = if (now2.isEmpty()) "gone from USB" else now2.joinToString { "%04X:%04X %d interfaces".format(it.vendorId, it.productId, it.interfaceCount) }
            if (line != last) {
                Log.i(TAG, "%.1f s after the USB network set: %s".format((SystemClock.uptimeMillis() - start) / 1000.0, line))
                last = line
            }
            val back = GlassesUsbList.read(context).firstOrNull {
                XrealEyeCamera.isOneSeries(it.vendorId, it.productId) && HeadImuTransport.hasCdcNetwork(it.infos)
            }
            if (back != null) {
                Log.i(TAG, "the glasses came back with a USB network: ${back.infos.joinToString(", ") { it.label() }}")
                lastStep = null
                return null
            }
            SystemClock.sleep(POLL_MS)
        }
        Log.i(TAG, "the glasses did not come back with a USB network within ${OneNetworkSwitch.BACK_TIMEOUT_MS / 1000} s ($detail)")
        lastStep = OneNetworkStep.NOT_BACK to detail
        return status(OneNetworkStep.NOT_BACK, detail)
    }
}
