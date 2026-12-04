package com.hayeco.flipspaces.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Pocket XR on an Android XR device itself, such as the Aura's puck (Woodboah, 29 Nov 2026). */
class XrHostTest {
    @Test
    fun androidXrFromEitherFeature() {
        assertTrue(XrHost.isAndroidXr { it == "android.software.xr.api.spatial" })
        assertTrue(XrHost.isAndroidXr { it == "android.software.xr.api.openxr" })
    }

    @Test
    fun aPhoneIsNotAndroidXr() {
        assertFalse(XrHost.isAndroidXr { it == "android.hardware.usb.host" || it == "android.software.freeform_window_management" })
    }

    @Test
    fun theIconOpensTheXrHomeOnAndroidXrOnly() {
        assertEquals(XrHost.Home.XR_HOME, XrHost.home(androidXr = true, phoneLayoutChosen = false))
        assertEquals(XrHost.Home.TRACKPAD, XrHost.home(androidXr = false, phoneLayoutChosen = false))
    }

    @Test
    fun phoneLayoutChosenOnAndroidXrOpensTheTrackpad() {
        assertEquals(XrHost.Home.TRACKPAD, XrHost.home(androidXr = true, phoneLayoutChosen = true))
        // A choice made on Android XR means nothing on a phone.
        assertEquals(XrHost.Home.TRACKPAD, XrHost.home(androidXr = false, phoneLayoutChosen = true))
    }

    @Test
    fun theTourNeverOpensByItselfOnAndroidXr() {
        assertFalse(XrHost.tourMayOpenByItself(androidXr = true))
        assertTrue(XrHost.tourMayOpenByItself(androidXr = false))
    }

    @Test
    fun slots() {
        assertEquals(XrHost.Slot.Ready("Woodboah's MacBook Pocket XR"), XrHost.slot(true, " Woodboah's MacBook Pocket XR ", "192.168.1.9:50989"))
        assertEquals(XrHost.Slot.Ready("192.168.1.9:50989"), XrHost.slot(true, null, "192.168.1.9:50989"))
        assertEquals(XrHost.Slot.Ready("192.168.1.9"), XrHost.slot(true, "  ", " 192.168.1.9 "))
        assertEquals(XrHost.Slot.Unpaired("pc.local"), XrHost.slot(false, "PC", "pc.local"))
        assertEquals(XrHost.Slot.Empty, XrHost.slot(false, null, " "))
    }

    @Test
    fun openAllOpensEveryPairedScreen() {
        val slots = listOf(XrHost.Slot.Ready("Mac"), XrHost.Slot.Empty, XrHost.Slot.Ready("Mac 3"), XrHost.Slot.Unpaired("x"))
        assertEquals(listOf(0, 2), XrHost.openAll(slots))
    }

    @Test
    fun openAllWithNothingPairedOpensTheFirstToSetItUp() {
        assertEquals(listOf(0), XrHost.openAll(List(6) { XrHost.Slot.Empty }))
        assertEquals(emptyList<Int>(), XrHost.openAll(emptyList()))
    }

    @Test
    fun tappingAComputerOpensItsPcScreen() {
        val slots = listOf(XrHost.Slot.Ready("Mike"), XrHost.Slot.Ready("Mac"), XrHost.Slot.Empty)
        assertEquals(XrHost.Tap.Open(1), XrHost.tapComputer(slots, pairedWith = listOf(1)))
        assertEquals(XrHost.Tap.Open(0), XrHost.tapComputer(slots, pairedWith = listOf(0, 2)))
    }

    @Test
    fun tappingANewComputerSetsUpTheFirstFreePcScreen() {
        val slots = listOf(XrHost.Slot.Ready("Mike"), XrHost.Slot.Unpaired("pc.local"), XrHost.Slot.Empty, XrHost.Slot.Empty)
        assertEquals(XrHost.Tap.SetUp(2), XrHost.tapComputer(slots, pairedWith = emptyList()))
    }

    @Test
    fun tappingWithEveryPcScreenTakenSaysSo() {
        val slots = listOf(XrHost.Slot.Ready("Mike"), XrHost.Slot.Unpaired("pc.local"))
        assertEquals(XrHost.Tap.Full, XrHost.tapComputer(slots, pairedWith = emptyList()))
        // A stale slot number from another list size is ignored.
        assertEquals(XrHost.Tap.Full, XrHost.tapComputer(slots, pairedWith = listOf(7)))
    }

    @Test
    fun unpluggingTheGlassesFromThePuckEndsThePcSession() {
        assertTrue(XrHost.endsOnDisplayRemoved(androidXr = true, removedId = 2, glassesIds = setOf(2)))
    }

    @Test
    fun otherDisplaysGoingOrAPhoneDoNotEndIt() {
        // A virtual display of some other app.
        assertFalse(XrHost.endsOnDisplayRemoved(androidXr = true, removedId = 7, glassesIds = setOf(2)))
        // The device's own display never counts.
        assertFalse(XrHost.endsOnDisplayRemoved(androidXr = true, removedId = 0, glassesIds = setOf(0, 2)))
        // A phone: the window leaving its panel's display handles it (onConfigurationChanged).
        assertFalse(XrHost.endsOnDisplayRemoved(androidXr = false, removedId = 2, glassesIds = setOf(2)))
    }

    @Test
    fun theGlassesUsbAttachOpensNothingOnAndroidXr() {
        val attach = "android.hardware.usb.action.USB_DEVICE_ATTACHED"
        assertTrue(XrHost.ignoresGlassesUsb(androidXr = true, action = attach))
        // A phone: the plug-in step, as before.
        assertFalse(XrHost.ignoresGlassesUsb(androidXr = false, action = attach))
        // Settings and the icon still open on Android XR.
        assertFalse(XrHost.ignoresGlassesUsb(androidXr = true, action = "com.hayeco.flipspaces.SETTINGS"))
        assertFalse(XrHost.ignoresGlassesUsb(androidXr = true, action = "android.intent.action.MAIN"))
    }

    @Test
    fun aClosedWindowWithItsSessionOpenIsEnded() {
        assertEquals(setOf(1), XrHost.closedSlots(open = setOf(0, 1), live = setOf(0, 2)))
    }

    @Test
    fun openWindowsAndEndedSessionsAreLeftAlone() {
        assertEquals(emptySet<Int>(), XrHost.closedSlots(open = setOf(0), live = setOf(0)))
        assertEquals(emptySet<Int>(), XrHost.closedSlots(open = emptySet(), live = emptySet()))
    }
}
