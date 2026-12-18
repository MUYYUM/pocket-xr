package com.hayeco.flipspaces.core.uvc

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class VideoControlLinesTest {
    private fun bytes(vararg v: Int) = ByteArray(v.size) { v[it].toByte() }

    @Test fun namesTheCameraTerminalAndProcessingUnitControls() {
        val raw = bytes(
            9, 4, 0, 0, 1, 0x0E, 0x01, 0, 0, // video control interface
            18, 0x24, 0x02, 1, 0x01, 0x02, 0, 0, 0, 0, 0, 0, 0, 0, 3, 0x0E, 0, 0, // camera terminal: AE mode, AE priority, exposure abs
            11, 0x24, 0x05, 2, 1, 0, 0, 2, 0x01, 0x03, 0, // processing unit: brightness, backlight, gain
            9, 4, 1, 0, 1, 0x0E, 0x02, 0, 0, // video streaming interface: not listed
            7, 0x24, 0x05, 9, 1, 0, 0,
        )
        val lines = UvcDescriptorParser.videoControlLines(raw)
        assertEquals(2, lines.size)
        assertTrue(lines[0], lines[0].startsWith("Camera terminal 1: auto-exposure mode, auto-exposure priority, exposure time (absolute) ["))
        assertTrue(lines[1], lines[1].startsWith("Processing unit 2: brightness, backlight compensation, gain ["))
    }
}
