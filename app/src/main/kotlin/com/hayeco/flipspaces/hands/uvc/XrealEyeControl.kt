package com.hayeco.flipspaces.hands.uvc

import android.hardware.usb.UsbConstants
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbDeviceConnection
import android.hardware.usb.UsbEndpoint
import android.hardware.usb.UsbInterface
import android.hardware.usb.UsbManager
import android.os.SystemClock
import com.hayeco.flipspaces.Log
import com.hayeco.flipspaces.core.spatial.OneNetworkSwitch
import com.hayeco.flipspaces.core.spatial.XrealHidControl
import com.hayeco.flipspaces.core.uvc.XrealEyeCamera

/**
 * The XREAL Eye's camera on and off over the glasses' 1024 byte HID control interface, as the standalone Eye camera
 * test did it (eye-camera-test 0.5, proven on MrPopkorn's One with the Eye, 30 November 2026): GetUsbConfigAll (0xD2)
 * to log what the glasses had, then SetUsbConfigAll (0xD3) with "enable" ([XrealHidControl.eyeCamera]), after which
 * the glasses leave USB and come back. Only for the One series ([XrealEyeCamera.mayEnable]); never the Aura.
 *
 * Blocking: run it on the hand camera's own thread.
 */
object XrealEyeControl {
    private const val TAG = "FlipSpacesEye"
    private const val TIMEOUT_MS = 1500
    private const val POLL_MS = 250L

    @Volatile
    private var nextId = 1

    /** What a set did, for the log: the answer and uvc0 before it. */
    data class SetResult(val sent: Boolean, val answer: String, val uvc0Before: Int?)

    /**
     * Sends the camera [on] or off set to [device]. Reads GetUsbConfigAll first, for the log. Returns what the glasses
     * answered; the glasses usually leave USB straight after, so "no answer" is normal for a set that worked.
     */
    fun set(usb: UsbManager, device: UsbDevice, on: Boolean): SetResult {
        require(XrealEyeCamera.mayEnable(device.vendorId, device.productId)) {
            "Eye camera set refused for %04X:%04X: only the XREAL One series gets it".format(device.vendorId, device.productId)
        }
        var uvc0: Int? = null
        var sent = false
        var answer = "not sent"
        hid(usb, device) { c, intf, input, output ->
            val readId = nextId++
            val before = send(c, intf, input, output, XrealHidControl.request(XrealHidControl.GET_USB_CONFIG, readId), readId, XrealHidControl.GET_USB_CONFIG)
            if (before != null && before.status == 0) {
                uvc0 = XrealHidControl.usbConfig(before.payload)?.get("uvc0")
                Log.i(TAG, "USB functions before the Eye camera set (0xD2): ${XrealHidControl.usbConfigText(before.payload)} (1 on, 2 off)")
            } else {
                Log.i(TAG, "USB functions before the Eye camera set (0xD2): " + (before?.let { "status ${it.status}" } ?: "no answer"))
            }
            val id = nextId++
            val frame = XrealHidControl.eyeCamera(id, on, device.vendorId, device.productId)
            val reply = send(c, intf, input, output, frame, id, XrealHidControl.SET_USB_CONFIG) { sent = true }
            answer = when {
                !sent -> "not sent"
                reply == null -> "no answer (the glasses may be switching their USB functions)"
                reply.status == 0 -> "done"
                else -> "refused, status ${reply.status}"
            }
        }
        Log.i(TAG, "Eye camera ${if (on) "on" else "off"} (SetUsbConfigAll with \"enable\", payload " +
            XrealHidControl.eyeCameraPayload(on).joinToString(" ") { "%02X".format(it) } + ") to ${device.deviceName}: $answer")
        return SetResult(sent, answer, uvc0)
    }

    /** What [networkOn] did: GetUsbConfigAll's answer ([config] parsed, [configText] for the log) and the set's answer. */
    data class NetworkResult(val opened: Boolean, val config: Map<String, Int>?, val configText: String, val sent: Boolean, val answer: String)

    /**
     * 1.6.80.3-nettest1 ([OneNetworkSwitch]): reads GetUsbConfigAll (0xD2) and, unless ncm and ecm are both on already,
     * sends [XrealHidControl.networkOn]. Only for the One series; never the Aura. Untested on glasses.
     */
    fun networkOn(usb: UsbManager, device: UsbDevice): NetworkResult {
        require(XrealEyeCamera.mayEnable(device.vendorId, device.productId)) {
            "USB network set refused for %04X:%04X: only the XREAL One series gets it".format(device.vendorId, device.productId)
        }
        var opened = false
        var config: Map<String, Int>? = null
        var configText = "no answer"
        var sent = false
        var answer = "not sent"
        hid(usb, device) { c, intf, input, output ->
            opened = true
            val readId = nextId++
            val before = send(c, intf, input, output, XrealHidControl.request(XrealHidControl.GET_USB_CONFIG, readId), readId, XrealHidControl.GET_USB_CONFIG)
            if (before != null && before.status == 0) {
                config = XrealHidControl.usbConfig(before.payload)
                configText = XrealHidControl.usbConfigText(before.payload)
            } else if (before != null) {
                configText = "status ${before.status}"
            }
            Log.i(TAG, "USB functions of ${device.deviceName} with no USB network listed (0xD2): $configText (1 on, 2 off)")
            if (OneNetworkSwitch.decide(config) == OneNetworkSwitch.Decision.ALREADY_ON) {
                answer = "not sent: ncm and ecm are on already"
                return@hid
            }
            val id = nextId++
            val frame = XrealHidControl.networkOn(id, device.vendorId, device.productId)
            val reply = send(c, intf, input, output, frame, id, XrealHidControl.SET_USB_CONFIG) { sent = true }
            answer = when {
                !sent -> "not sent"
                reply == null -> "no answer (the glasses may be switching their USB functions)"
                reply.status == 0 -> "done"
                else -> "refused, status ${reply.status}"
            }
        }
        Log.i(TAG, "USB network on (SetUsbConfigAll with \"enable\", payload " +
            XrealHidControl.networkOnPayload().joinToString(" ") { "%02X".format(it) } + ") to ${device.deviceName}: $answer")
        return NetworkResult(opened, config, configText, sent, answer)
    }

    /**
     * Waits up to [timeoutMs] for XREAL glasses with a camera on USB after the camera-on set (they leave and come
     * back; 3.2 s on MrPopkorn's One), or, with [wantVideo] false, without one after the camera-off set. Returns the
     * device, or null on time out or when [stop] says so.
     */
    fun awaitCamera(usb: UsbManager, timeoutMs: Long, wantVideo: Boolean = true, stop: () -> Boolean): UsbDevice? {
        val start = SystemClock.uptimeMillis()
        var last = ""
        while (!stop() && SystemClock.uptimeMillis() - start < timeoutMs) {
            val glasses = runCatching { usb.deviceList.values.filter { it.vendorId == XrealEyeCamera.XREAL_VENDOR } }.getOrDefault(emptyList())
            val now = if (glasses.isEmpty()) "gone from USB" else glasses.joinToString { "%04X:%04X %d interfaces".format(it.vendorId, it.productId, it.interfaceCount) }
            if (now != last) {
                Log.i(TAG, "%.1f s after the Eye camera set: %s".format((SystemClock.uptimeMillis() - start) / 1000.0, now))
                last = now
            }
            glasses.firstOrNull { hasVideo(it) == wantVideo }?.let { return it }
            SystemClock.sleep(POLL_MS)
        }
        return null
    }

    private fun hasVideo(d: UsbDevice): Boolean =
        (0 until d.interfaceCount).any { d.getInterface(it).interfaceClass == UsbConstants.USB_CLASS_VIDEO }

    private fun hid(usb: UsbManager, d: UsbDevice, body: (UsbDeviceConnection, UsbInterface, UsbEndpoint, UsbEndpoint?) -> Unit) {
        val intf = (0 until d.interfaceCount).map { d.getInterface(it) }.firstOrNull { f ->
            f.interfaceClass == UsbConstants.USB_CLASS_HID && endpoint(f, UsbConstants.USB_DIR_IN)?.maxPacketSize == XrealHidControl.FRAME_BYTES
        } ?: run {
            Log.w(TAG, "No 1024 byte HID control interface on ${d.deviceName}: the Eye camera cannot be switched")
            return
        }
        val c = usb.openDevice(d) ?: run {
            Log.w(TAG, "Android would not open ${d.deviceName} for the Eye camera set")
            return
        }
        try {
            if (!c.claimInterface(intf, true)) {
                Log.w(TAG, "Could not claim HID interface #${intf.id} for the Eye camera set (another app may hold it)")
                return
            }
            try {
                body(c, intf, endpoint(intf, UsbConstants.USB_DIR_IN)!!, endpoint(intf, UsbConstants.USB_DIR_OUT))
            } finally {
                runCatching { c.releaseInterface(intf) }
            }
        } catch (e: Exception) {
            Log.w(TAG, "Eye camera HID failed", e)
        } finally {
            c.close()
        }
    }

    private fun send(
        c: UsbDeviceConnection,
        intf: UsbInterface,
        input: UsbEndpoint,
        output: UsbEndpoint?,
        frame: ByteArray,
        id: Int,
        command: Int,
        onSent: () -> Unit = {},
    ): XrealHidControl.Reply? {
        val sent = if (output != null) c.bulkTransfer(output, frame, frame.size, TIMEOUT_MS)
        else c.controlTransfer(0x21, 0x09, 0x0200, intf.id, frame, frame.size, TIMEOUT_MS)
        if (sent != frame.size) {
            Log.w(TAG, "HID command 0x%04X not sent (%d)".format(command, sent))
            return null
        }
        onSent()
        val buf = ByteArray(XrealHidControl.FRAME_BYTES)
        val until = SystemClock.uptimeMillis() + TIMEOUT_MS
        repeat(32) {
            val left = (until - SystemClock.uptimeMillis()).toInt()
            if (left <= 0) return null
            val n = c.bulkTransfer(input, buf, buf.size, left)
            if (n > 0) {
                val r = XrealHidControl.parse(buf, n)
                if (r != null && r.requestId == id && r.command == command) return r
            }
        }
        return null
    }

    private fun endpoint(intf: UsbInterface, direction: Int): UsbEndpoint? = (0 until intf.endpointCount).map { intf.getEndpoint(it) }
        .firstOrNull { it.direction == direction && it.type == UsbConstants.USB_ENDPOINT_XFER_INT }
}
