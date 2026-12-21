package com.hayeco.flipspaces.core.spatial

import com.hayeco.flipspaces.core.uvc.XrealEyeCamera
import java.util.zip.CRC32

/**
 * XREAL's HID control channel: the 1024 byte HID interface the One family and the Aura both have. The frame and the
 * commands are from 0xcaff's xr-tools (MIT, `xreal_one_driver/src/proto/usb`), first used in the standalone Eye camera
 * test (eye-camera-test 0.1 to 0.5, November 2026):
 *
 * 0xFD, a CRC32 of everything from byte 5 on, u16 length (17 + payload), u32 request id, u32 timestamp (0), u16 command,
 * 5 zero bytes, payload; padded with zeros to 1024. Little endian. A reply has the same header, then a status byte (0 is
 * done) at byte 22 and its payload after it.
 *
 * Two reads ([READS]) and two sets, [eyeCamera] (SetUsbConfigAll as Aloim's XRCam sends it) and, in the
 * 1.6.80.3-nettest1 test build, [networkOn]. Never an update or a recovery command, and never a set to the Aura.
 */
object XrealHidControl {
    const val FRAME_BYTES = 1024
    const val HEADER_BYTES = 22
    const val MAGIC = 0xFD

    /** GetUsbConfigAll: 4 bytes, 2 bits a function (see [usbConfigText]). */
    const val GET_USB_CONFIG = 0x00D2
    /** GetCameraStatus: 1 byte, 0 a camera is plugged in, 1 none. */
    const val GET_CAMERA_STATUS = 0x00D5

    val READS = setOf(GET_USB_CONFIG, GET_CAMERA_STATUS)

    /** SetUsbConfigAll: 4 bytes, 2 bits a function: 0 leave as it is, 1 on, 2 off. Built only by [eyeCamera]. */
    const val SET_USB_CONFIG = 0x00D3
    private const val UVC0_SHIFT = 12
    private const val ENABLE_SHIFT = 16

    /** The request frame for read [command] with id [requestId]. */
    fun request(command: Int, requestId: Int): ByteArray {
        require(command in READS) { "command 0x%04X is not one Pocket XR reads".format(command) }
        return frame(command, requestId, ByteArray(0))
    }

    /**
     * The XREAL Eye's camera on or off, as Aloim's XRCam turns it on (GlassesConnection.enableCameraNative, through
     * XREAL's libnr_glasses_api): SetUsbConfigAll with ncm, ecm, hid_ctrl and uvc0 on (or uvc0 off) and "enable" set,
     * every other field 0. "enable" makes the glasses apply the list: they leave USB and come back with the camera
     * (MrPopkorn's One with the Eye, eye-camera-test 0.5, 30 November 2026: back in 3.2 s). Without "enable" the set is
     * answered "done" and changes nothing, on and off alike. Payload 45 10 01 00 on, 45 20 01 00 off.
     *
     * Refused for anything but the One series ([XrealEyeCamera.mayEnable]): a set with "enable" took Mike's Aura off
     * USB until a replug (15 November 2026).
     */
    fun eyeCamera(requestId: Int, on: Boolean, vendorId: Int, productId: Int): ByteArray {
        require(XrealEyeCamera.mayEnable(vendorId, productId)) {
            "the camera set with \"enable\" is only for the XREAL One series, not %04X:%04X".format(vendorId, productId)
        }
        return frame(SET_USB_CONFIG, requestId, eyeCameraPayload(on))
    }

    /**
     * 1.6.80.3-nettest1 ([OneNetworkSwitch]): the USB network back on, for a One that lists no NCM or ECM. The same set as
     * [eyeCamera] with uvc0 left as it is: ncm, ecm and hid_ctrl on and "enable" set, every other field 0 (leave as
     * it is). Payload 45 00 01 00. Refused for anything but the One series, like [eyeCamera]. Untested on glasses.
     */
    fun networkOn(requestId: Int, vendorId: Int, productId: Int): ByteArray {
        require(XrealEyeCamera.mayEnable(vendorId, productId)) {
            "the USB network set with \"enable\" is only for the XREAL One series, not %04X:%04X".format(vendorId, productId)
        }
        return frame(SET_USB_CONFIG, requestId, networkOnPayload())
    }

    /** The 4 byte SetUsbConfigAll payload of [networkOn]. */
    fun networkOnPayload(): ByteArray {
        val v = (1L shl 0) or (1L shl 2) or (1L shl 6) or (1L shl ENABLE_SHIFT)
        return ByteArray(4).also { putLe(it, 0, v, 4) }
    }

    /** The 4 byte SetUsbConfigAll payload of [eyeCamera]. */
    fun eyeCameraPayload(on: Boolean): ByteArray {
        val v = (1L shl 0) or (1L shl 2) or (1L shl 6) or ((if (on) 1L else 2L) shl UVC0_SHIFT) or (1L shl ENABLE_SHIFT)
        return ByteArray(4).also { putLe(it, 0, v, 4) }
    }

    private fun frame(command: Int, requestId: Int, payload: ByteArray): ByteArray {
        val b = ByteArray(FRAME_BYTES)
        b[0] = MAGIC.toByte()
        putLe(b, 5, (17 + payload.size).toLong(), 2)
        putLe(b, 7, requestId.toLong(), 4)
        putLe(b, 15, command.toLong(), 2)
        payload.copyInto(b, HEADER_BYTES)
        putLe(b, 1, crc(b, 5, HEADER_BYTES + payload.size), 4)
        return b
    }

    /** One reply: its id, command, status (0 done) and payload. */
    class Reply(val requestId: Int, val command: Int, val status: Int, val payload: ByteArray)

    /** The reply in [b] (its first [n] bytes), or null when it is not a whole, checked frame. */
    fun parse(b: ByteArray, n: Int): Reply? {
        if (n < HEADER_BYTES + 1 || (b[0].toInt() and 0xFF) != MAGIC) return null
        val length = getLe(b, 5, 2).toInt()
        val end = length + 5
        if (length < 18 || end > n) return null
        if (crc(b, 5, end) != getLe(b, 1, 4)) return null
        return Reply(getLe(b, 7, 4).toInt(), getLe(b, 15, 2).toInt(), b[22].toInt() and 0xFF, b.copyOfRange(23, end))
    }

    /** The functions in GetUsbConfigAll's 4 bytes, 2 bits each from the lowest: "uvc0 1, uvc1 0, ...". */
    val USB_FUNCTIONS = listOf("ncm", "ecm", "uac", "hid_ctrl", "mtp", "mass_storage", "uvc0", "uvc1", "enable")

    fun usbConfig(payload: ByteArray): Map<String, Int>? {
        if (payload.size != 4) return null
        val v = getLe(payload, 0, 4)
        return USB_FUNCTIONS.withIndex().associate { (i, name) -> name to ((v shr (2 * i)) and 3).toInt() }
    }

    fun usbConfigText(payload: ByteArray): String =
        usbConfig(payload)?.entries?.joinToString(", ") { "${it.key} ${it.value}" } ?: "unexpected ${payload.size} bytes"

    fun crc(b: ByteArray, from: Int, to: Int): Long = CRC32().apply { update(b, from, to - from) }.value

    private fun putLe(b: ByteArray, at: Int, v: Long, bytes: Int) {
        for (i in 0 until bytes) b[at + i] = (v shr (8 * i)).toByte()
    }

    private fun getLe(b: ByteArray, at: Int, bytes: Int): Long {
        var v = 0L
        for (i in 0 until bytes) v = v or ((b[at + i].toLong() and 0xFF) shl (8 * i))
        return v
    }
}
