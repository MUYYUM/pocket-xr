package com.hayeco.flipspaces.core.spatial

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * 1.6.40 (Mike, 28 Nov 2026, XREAL Aura: "every time I first plug my glasses in, the screen gets stuck to my head
 * movement"; his log: the factory calibration read went out 20 ms after the head tracking stream connected, and the glasses
 * sent that stream nothing until he replugged).
 */
class CalibrationAfterTracking0140Test {
    private class Io(var saved: String? = null, var tracking: Boolean = false) : GlassesDisplayCommands.Io {
        val wire = mutableListOf<ByteArray>()
        val logged = mutableListOf<String>()
        override fun send(bytes: ByteArray): Boolean = wire.add(bytes)
        override fun log(line: String) { logged += line }
        override fun savedCalibrationSerial(): String? = saved
        override fun trackingStarted(): Boolean = tracking
        fun count(type: Int) = wire.count { ControlWire.typeOf(it) == type }
        fun last(type: Int) = wire.last { ControlWire.typeOf(it) == type }
    }

    private fun serialAnswer(io: Io, serial: String) =
        ControlMessage.Rpc(GlassesControl.SERIAL_GET, GlassesWarpTest.idOf(io.last(GlassesControl.SERIAL_GET)) and 0x7FFFFFFF, 0L, 0, valueBytes = serial.toByteArray())

    @Test
    fun aCalibrationSavedForTheseGlassesIsNotReadAgain() {
        // Mike's Aura: its calibration is saved under L624X00041.
        val io = Io(saved = "L624X00041")
        val c = GlassesDisplayCommands(io)
        c.linkOpened()
        c.received(serialAnswer(io, "L624X00041"))
        c.tick(0L)
        c.tick(20_000L)
        assertEquals(0, io.count(GlassesControl.CALIBRATION_GET))
    }

    @Test
    fun otherGlassesThanTheSavedOnesHaveTheirsReadOnceTrackingRuns() {
        val io = Io(saved = "L624X00041")
        val c = GlassesDisplayCommands(io)
        c.linkOpened()
        c.received(serialAnswer(io, "H501X00042"))
        // The stream has not reported yet: the read waits.
        assertEquals(0, io.count(GlassesControl.CALIBRATION_GET))
        c.tick(1_000L)
        assertEquals(0, io.count(GlassesControl.CALIBRATION_GET))
        io.tracking = true
        c.tick(1_050L)
        assertEquals(1, io.count(GlassesControl.CALIBRATION_GET))
    }

    @Test
    fun withNothingSavedTheReadWaitsForTrackingThenAtMostEightSeconds() {
        val io = Io()
        val c = GlassesDisplayCommands(io)
        c.linkOpened()
        assertEquals(0, io.count(GlassesControl.CALIBRATION_GET))
        c.tick(10_000L)
        c.tick(10_000L + GlassesDisplayCommands.CALIBRATION_WAIT_MS - 50)
        assertEquals(0, io.count(GlassesControl.CALIBRATION_GET))
        // Glasses whose stream never starts still have their calibration read.
        c.tick(10_000L + GlassesDisplayCommands.CALIBRATION_WAIT_MS)
        assertEquals(1, io.count(GlassesControl.CALIBRATION_GET))
        c.tick(30_000L)
        assertEquals(1, io.count(GlassesControl.CALIBRATION_GET))
    }

    @Test
    fun withTrackingAlreadyRunningTheReadGoesAtOnce() {
        val io = Io(tracking = true)
        GlassesDisplayCommands(io).linkOpened()
        assertEquals(1, io.count(GlassesControl.CALIBRATION_GET))
    }
}
