package com.hayeco.flipspaces.core.uvc

import com.hayeco.flipspaces.core.spatial.XrealHidControl
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.assertThrows
import org.junit.Test

class XrealEyeCameraTest {
    private val xreal = XrealEyeCamera.XREAL_VENDOR
    private val aura = XrealEyeCamera.AURA_PRODUCT
    private val onePro = 0x0435
    private val one = 0x0437

    private fun frame(index: Int, w: Int, h: Int, vararg intervals: Long) =
        UvcFrame(index, w, h, intervals.firstOrNull() ?: 333_333L, intervals.toList().ifEmpty { listOf(333_333L) })

    /** The Eye's formats as the Eye camera test read them: HEVC 2048x1512 and 1920x1080 up to 60 fps, and MJPEG. */
    private val eyeFormats = listOf(
        UvcFormat(1, UvcFormatKind.FRAME_BASED, "HEVC", 16, listOf(
            frame(1, 2048, 1512, 166_666L, 333_333L),
            frame(2, 1920, 1080, 166_666L, 333_333L),
        )),
        UvcFormat(2, UvcFormatKind.MJPEG, "MJPG", 0, listOf(frame(1, 1920, 1080, 333_333L), frame(2, 640, 480, 333_333L))),
    )

    // ---- Which glasses get the camera set ----

    @Test fun theAuraNeverGetsTheEnableSet() {
        assertFalse(XrealEyeCamera.mayEnable(xreal, aura))
        assertFalse(XrealEyeCamera.isOneSeries(xreal, aura))
        assertFalse(XrealEyeCamera.selectsAltBeforeProbe(xreal, aura))
        assertThrows(IllegalArgumentException::class.java) { XrealHidControl.eyeCamera(1, true, xreal, aura) }
        assertThrows(IllegalArgumentException::class.java) { XrealHidControl.eyeCamera(1, false, xreal, aura) }
    }

    @Test fun theOneSeriesMayGetIt() {
        for (p in listOf(0x0435, 0x0436, 0x0437, 0x0438, 0x043D, 0x043E, 0x0444)) {
            assertTrue("%04X".format(p), XrealEyeCamera.mayEnable(xreal, p))
            assertTrue(XrealEyeCamera.selectsAltBeforeProbe(xreal, p))
        }
    }

    @Test fun otherGlassesAndVendorsDoNot() {
        assertFalse(XrealEyeCamera.mayEnable(xreal, 0x0426)) // Air 2 Ultra
        assertFalse(XrealEyeCamera.mayEnable(xreal, 0x0442)) // Helen family
        assertFalse(XrealEyeCamera.mayEnable(0x35CA, one)) // another vendor with a One's product id
        assertThrows(IllegalArgumentException::class.java) { XrealHidControl.eyeCamera(1, true, xreal, 0x0426) }
    }

    // ---- When to turn it on and off ----

    @Test fun onlyATapTurnsTheCameraOn() {
        assertTrue(XrealEyeCamera.shouldTurnOn(tapped = true, xreal, onePro, hasVideo = false, turnOnsSoFar = 0))
        assertFalse("auto start at plug-in", XrealEyeCamera.shouldTurnOn(tapped = false, xreal, onePro, hasVideo = false, turnOnsSoFar = 0))
    }

    @Test fun aCameraAlreadyOnIsNotTurnedOnAgain() {
        assertFalse(XrealEyeCamera.shouldTurnOn(tapped = true, xreal, onePro, hasVideo = true, turnOnsSoFar = 0))
    }

    @Test fun theAuraIsNeverTurnedOnEvenOnATap() {
        assertFalse(XrealEyeCamera.shouldTurnOn(tapped = true, xreal, aura, hasVideo = false, turnOnsSoFar = 0))
    }

    @Test fun turnOnsAreCappedPerSession() {
        assertTrue(XrealEyeCamera.shouldTurnOn(true, xreal, one, false, XrealEyeCamera.MAX_TURN_ONS - 1))
        assertFalse(XrealEyeCamera.shouldTurnOn(true, xreal, one, false, XrealEyeCamera.MAX_TURN_ONS))
    }

    @Test fun offOnlyWhenPocketXrTurnedItOn() {
        assertTrue(XrealEyeCamera.shouldTurnOff(turnedOnByUs = true, xreal, onePro))
        assertFalse(XrealEyeCamera.shouldTurnOff(turnedOnByUs = false, xreal, onePro))
        assertFalse(XrealEyeCamera.shouldTurnOff(turnedOnByUs = true, xreal, aura))
    }

    // ---- The mode ----

    @Test fun choosesMjpeg1080pAt30() {
        val c = XrealEyeCamera.choose(eyeFormats)!!
        assertEquals("MJPG", c.format.fourcc)
        assertEquals(1920, c.frame.width)
        assertEquals(1080, c.frame.height)
        assertEquals(333_333L, c.intervalUnits)
    }

    @Test fun choosesHevc1080pAt30WhenAsked() {
        val c = XrealEyeCamera.choose(eyeFormats, hevc = true)!!
        assertEquals("HEVC", c.format.fourcc)
        assertEquals(1920, c.frame.width)
        assertEquals(1080, c.frame.height)
        assertEquals(333_333L, c.intervalUnits)
    }

    @Test fun tallChoosesHevc2048x1512At30() {
        val c = XrealEyeCamera.choose(eyeFormats, tall = true)!!
        assertEquals("HEVC", c.format.fourcc)
        assertEquals(2048, c.frame.width)
        assertEquals(1512, c.frame.height)
        assertEquals(333_333L, c.intervalUnits)
    }

    @Test fun tallFallsBackTo1080pWhenThe43ModeIsMissing() {
        val formats = listOf(UvcFormat(1, UvcFormatKind.FRAME_BASED, "HEVC", 16, listOf(frame(2, 1920, 1080, 333_333L))))
        assertEquals(1080, XrealEyeCamera.choose(formats, tall = true)!!.frame.height)
    }

    @Test fun anotherHevcSizeWhen1080pIsMissing() {
        val formats = listOf(UvcFormat(1, UvcFormatKind.FRAME_BASED, "H265", 16, listOf(frame(1, 1080, 1920), frame(2, 2048, 1512, 333_333L))))
        val c = XrealEyeCamera.choose(formats, hevc = true)!!
        assertEquals(2048, c.frame.width)
    }

    @Test fun fallsBackToTheUsualChooserWithoutHevc() {
        val formats = listOf(UvcFormat(1, UvcFormatKind.MJPEG, "MJPG", 0, listOf(frame(1, 640, 480))))
        assertEquals(UvcFormatChooser.choose(formats), XrealEyeCamera.choose(formats))
        assertNull(XrealEyeCamera.choose(emptyList()))
    }

    @Test fun intervalNearestThirtyFromAContinuousRange() {
        val f = UvcFrame(1, 1920, 1080, 166_666L, listOf(166_666L, 1_000_000L, 1L), continuous = true)
        assertEquals(333_333L, XrealEyeCamera.intervalNear(f, 30.0))
        val stepped = UvcFrame(1, 1920, 1080, 166_666L, listOf(166_666L, 666_666L, 166_667L), continuous = true)
        assertEquals(333_333L, XrealEyeCamera.intervalNear(stepped, 30.0))
    }

    // ---- The HID frames ----

    @Test fun cameraOnPayloadIsXrCams() {
        assertArrayEquals(bytes(0x45, 0x10, 0x01, 0x00), XrealHidControl.eyeCameraPayload(true))
        assertArrayEquals(bytes(0x45, 0x20, 0x01, 0x00), XrealHidControl.eyeCameraPayload(false))
        val on = XrealHidControl.usbConfig(XrealHidControl.eyeCameraPayload(true))!!
        assertEquals(1, on["ncm"]); assertEquals(1, on["ecm"]); assertEquals(1, on["hid_ctrl"])
        assertEquals(1, on["uvc0"]); assertEquals(1, on["enable"])
        assertEquals(0, on["uac"]); assertEquals(0, on["uvc1"]); assertEquals(0, on["mtp"])
        assertEquals(2, XrealHidControl.usbConfig(XrealHidControl.eyeCameraPayload(false))!!["uvc0"])
    }

    @Test fun setFrameHasTheHeaderAndAValidCrc() {
        val f = XrealHidControl.eyeCamera(7, true, xreal, onePro)
        assertEquals(XrealHidControl.FRAME_BYTES, f.size)
        assertEquals(0xFD, f[0].toInt() and 0xFF)
        assertEquals(21, (f[5].toInt() and 0xFF) or ((f[6].toInt() and 0xFF) shl 8)) // 17 + 4
        assertEquals(7, f[7].toInt())
        assertEquals(0xD3, f[15].toInt() and 0xFF)
        assertArrayEquals(bytes(0x45, 0x10, 0x01, 0x00), f.copyOfRange(22, 26))
        val crc = (0 until 4).fold(0L) { v, i -> v or ((f[1 + i].toLong() and 0xFF) shl (8 * i)) }
        assertEquals(XrealHidControl.crc(f, 5, 26), crc)
    }

    @Test fun readsOnlyTheTwoReads() {
        XrealHidControl.request(XrealHidControl.GET_USB_CONFIG, 1)
        XrealHidControl.request(XrealHidControl.GET_CAMERA_STATUS, 2)
        assertThrows(IllegalArgumentException::class.java) { XrealHidControl.request(XrealHidControl.SET_USB_CONFIG, 3) }
    }

    @Test fun parsesAReplyAndRejectsABadCrc() {
        // A reply to GetUsbConfigAll: the request header with status 0 and a 4 byte payload (uvc0 2).
        val payload = bytes(0x45, 0x20, 0x00, 0x00)
        val b = ByteArray(XrealHidControl.FRAME_BYTES)
        b[0] = 0xFD.toByte()
        val length = 18 + payload.size
        b[5] = length.toByte(); b[6] = (length shr 8).toByte()
        b[7] = 9
        b[15] = 0xD2.toByte()
        b[22] = 0
        payload.copyInto(b, 23)
        val crc = XrealHidControl.crc(b, 5, length + 5)
        for (i in 0 until 4) b[1 + i] = (crc shr (8 * i)).toByte()
        val r = XrealHidControl.parse(b, b.size)!!
        assertEquals(9, r.requestId)
        assertEquals(XrealHidControl.GET_USB_CONFIG, r.command)
        assertEquals(0, r.status)
        assertEquals(2, XrealHidControl.usbConfig(r.payload)!!["uvc0"])
        b[23] = 0x44
        assertNull(XrealHidControl.parse(b, b.size))
    }

    // ---- A stalled camera (MrPopkorn's eyetest1 log: 3 frames a try after 5.7 minutes) ----

    @Test fun shortStreamsAreCountedAndALongOneClearsThem() {
        var n = 0
        repeat(3) { n = XrealEyeCamera.shortStreams(n, 3) }
        assertEquals(3, n)
        assertEquals(0, XrealEyeCamera.shortStreams(n, 17_506))
    }

    @Test fun threeShortStreamsRestartTheCameraAtMostTwice() {
        assertFalse(XrealEyeCamera.shouldRestartCamera(true, xreal, one, shortStreamsInARow = 1, restartsSoFar = 0))
        assertTrue(XrealEyeCamera.shouldRestartCamera(true, xreal, one, shortStreamsInARow = 2, restartsSoFar = 0))
        assertTrue(XrealEyeCamera.shouldRestartCamera(true, xreal, one, shortStreamsInARow = 2, restartsSoFar = 1))
        assertFalse(XrealEyeCamera.shouldRestartCamera(true, xreal, one, shortStreamsInARow = 2, restartsSoFar = 2))
    }

    @Test fun noRestartWithoutATapOrOnTheAura() {
        assertFalse(XrealEyeCamera.shouldRestartCamera(false, xreal, one, 5, 0))
        assertFalse(XrealEyeCamera.shouldRestartCamera(true, xreal, aura, 5, 0))
    }

    // ---- The camera's settling time (eyetest4 log: early streams stalled at 3 frames) ----

    @Test fun aFreshCameraIsLeftToSettle() {
        assertEquals(XrealEyeCamera.SETTLE_MS, XrealEyeCamera.settleWaitMs(cameraUpAtMs = 1_000L, nowMs = 1_000L))
        assertEquals(XrealEyeCamera.SETTLE_MS - 400, XrealEyeCamera.settleWaitMs(1_000L, 1_400L))
    }

    @Test fun aSettledOrUnknownCameraStreamsAtOnce() {
        assertEquals(0L, XrealEyeCamera.settleWaitMs(1_000L, 1_000L + XrealEyeCamera.SETTLE_MS))
        assertEquals(0L, XrealEyeCamera.settleWaitMs(1_000L, 60_000L))
        assertEquals(0L, XrealEyeCamera.settleWaitMs(null, 5_000L))
    }

    @Test fun theWaitNeverExceedsTheSettleTime() {
        assertEquals(XrealEyeCamera.SETTLE_MS, XrealEyeCamera.settleWaitMs(cameraUpAtMs = 9_000L, nowMs = 1_000L))
    }

    private fun bytes(vararg v: Int) = ByteArray(v.size) { v[it].toByte() }

    // Eye test 6: after the Eye stops, the next stream waits as after it appeared.
    @Test fun theSettleCountsFromTheLaterOfAppearingAndStopping() {
        assertNull(XrealEyeCamera.settleFromMs(null, null))
        assertEquals(1_000L, XrealEyeCamera.settleFromMs(1_000L, null))
        assertEquals(90_000L, XrealEyeCamera.settleFromMs(null, 90_000L))
        assertEquals(90_000L, XrealEyeCamera.settleFromMs(1_000L, 90_000L))
        assertEquals(13_000L, XrealEyeCamera.settleWaitMs(XrealEyeCamera.settleFromMs(1_000L, 90_000L), 90_000L))
        assertEquals(0L, XrealEyeCamera.settleWaitMs(XrealEyeCamera.settleFromMs(1_000L, 90_000L), 103_000L))
    }

    @Test fun theGlassesCountdownRoundsUpToWholeSeconds() {
        assertEquals(0, XrealEyeCamera.secondsLeft(0L))
        assertEquals(1, XrealEyeCamera.secondsLeft(1L))
        assertEquals(1, XrealEyeCamera.secondsLeft(1_000L))
        assertEquals(13, XrealEyeCamera.secondsLeft(12_597L))
        assertEquals(13, XrealEyeCamera.secondsLeft(XrealEyeCamera.SETTLE_MS))
    }

    // ---- Exposure (8 December 2026) ----

    @Test fun backlightGoesToItsMaximumAndBrightnessAThirdUp() {
        val e = XrealEyeCamera.exposure(
            XrealEyeCamera.ControlRange(0, 2, 1, 1),
            XrealEyeCamera.ControlRange(-64, 64, 0, 0),
        )
        assertEquals(2, e.backlight)
        assertEquals(21, e.brightness)
    }

    @Test fun overridesAreClampedToTheRange() {
        val e = XrealEyeCamera.exposure(
            XrealEyeCamera.ControlRange(0, 2, 1, 1),
            XrealEyeCamera.ControlRange(-64, 64, 0, 0),
            backlight = 5, brightness = -100,
        )
        assertEquals(2, e.backlight)
        assertEquals(-64, e.brightness)
    }

    @Test fun aControlTheCameraDidNotAnswerIsLeftAlone() {
        val e = XrealEyeCamera.exposure(null, null)
        assertNull(e.backlight)
        assertNull(e.brightness)
    }
}
