package com.hayeco.flipspaces.core.spatial

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** This phone's own screen in a window: the mirror display's flags and the picture's size in the window. */
class PhoneScreenMirrorTest {
    @Test
    fun theDisplayMirrorsAndHoldsNoApps() {
        // DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR is 1 << 4.
        assertEquals(16, PhoneScreenMirror.FLAGS)
        // Own content only would turn the mirror off; public would let apps be started on it.
        assertEquals(0, PhoneScreenMirror.FLAGS and PanelDisplays.FLAG_OWN_CONTENT_ONLY)
        assertEquals(0, PhoneScreenMirror.FLAGS and PanelDisplays.FLAG_PUBLIC)
        assertEquals(0, PhoneScreenMirror.FLAGS and (PanelDisplays.FLAG_TRUSTED or PanelDisplays.FLAG_SUPPORTS_TOUCH))
        // A window's display has none of it.
        for (sdk in 30..36) assertEquals(0, PanelDisplays.flags(sdk) and PhoneScreenMirror.FLAG_AUTO_MIRROR)
    }

    @Test
    fun itsNameIsOneOfPocketXrsOwnDisplays() {
        assertTrue(PanelDisplays.isPanelName(PanelDisplays.displayName(PhoneScreenMirror.LABEL)))
    }

    @Test
    fun neverOnThePhonesOwnScreen() {
        assertFalse(PhoneScreenMirror.allowedOn(PhoneScreenMirror.PHONE_DISPLAY))
        assertFalse(PhoneScreenMirror.allowedOn(-1)) // no display yet
        assertTrue(PhoneScreenMirror.allowedOn(2))
        assertTrue(PhoneScreenMirror.allowedOn(75))
    }

    @Test
    fun aQuarterTurnSwapsTheSides() {
        assertEquals(1080 to 2340, PhoneScreenMirror.standing(1080, 2340, 0))
        assertEquals(2340 to 1080, PhoneScreenMirror.standing(1080, 2340, 1))
        assertEquals(1080 to 2340, PhoneScreenMirror.standing(1080, 2340, 2))
        assertEquals(2340 to 1080, PhoneScreenMirror.standing(1080, 2340, 3))
    }

    @Test
    fun anUprightPhoneInAWideWindowIsAsTallAsTheWindow() {
        // A window's usual display, 1760 x 990, and a 1080 x 2340 phone: 456 wide (990 * 1080 / 2340 = 456.9, even).
        assertEquals(456 to 990, PhoneScreenMirror.size(1760, 990, 1080, 2340))
    }

    @Test
    fun aPhoneOnItsSideInATallWindowIsAsWideAsTheWindow() {
        assertEquals(990 to 456, PhoneScreenMirror.size(990, 1760, 2340, 1080))
    }

    @Test
    fun aWindowOfThePhonesShapeIsFilled() {
        assertEquals(540 to 1170, PhoneScreenMirror.size(540, 1170, 1080, 2340))
    }

    @Test
    fun sizesAreEvenAndNeverTiny() {
        val (w, h) = PhoneScreenMirror.size(333, 333, 1081, 2341)!!
        assertEquals(0, w % 2)
        assertEquals(0, h % 2)
        assertEquals(PhoneScreenMirror.MIN_SIDE to 400, PhoneScreenMirror.size(4000, 400, 10, 4000))
    }

    @Test
    fun noSizeYetGivesNone() {
        assertNull(PhoneScreenMirror.size(0, 990, 1080, 2340))
        assertNull(PhoneScreenMirror.size(1760, 990, 0, 2340))
        assertNull(PhoneScreenMirror.size(1760, -1, 1080, 2340))
    }
}
