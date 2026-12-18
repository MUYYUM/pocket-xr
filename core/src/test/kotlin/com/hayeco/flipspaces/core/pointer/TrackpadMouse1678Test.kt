package com.hayeco.flipspaces.core.pointer

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 1.6.78 (a tester on a VITURE neckband, issue #273): a mouse-only device keeps Android's arrow on the trackpad. */
class TrackpadMouse1678Test {
    private val keyboard = 0x00000101
    private val mouse = 0x00002002
    private val stylus = 0x00004002
    private val touchpad = 0x00100008

    @Test fun aPhoneWithATouchscreenHasOne() {
        assertTrue(TrackpadMouse.hasTouchscreen(listOf(keyboard, TrackpadMouse.SOURCE_TOUCHSCREEN or stylus, mouse)))
        assertTrue(TrackpadMouse.hasTouchscreen(listOf(TrackpadMouse.SOURCE_TOUCHSCREEN)))
    }

    @Test fun aMouseStylusOrTouchpadIsNoTouchscreen() {
        // The mouse and the stylus share the pointer class bit with the touchscreen, but not its own bit.
        assertFalse(TrackpadMouse.hasTouchscreen(listOf(keyboard, mouse, stylus, touchpad)))
        assertFalse(TrackpadMouse.hasTouchscreen(emptyList()))
    }

    @Test fun thePadTakesTheMouseOnlyWithTheSpaceUpAndATouchscreen() {
        assertTrue(TrackpadMouse.padTakesMouse(spaceUp = true, touchscreen = true))
        // The neckband: a mouse alone, so its arrow and clicks stay Android's on the trackpad's screen.
        assertFalse(TrackpadMouse.padTakesMouse(spaceUp = true, touchscreen = false))
        assertFalse(TrackpadMouse.padTakesMouse(spaceUp = false, touchscreen = true))
        assertFalse(TrackpadMouse.padTakesMouse(spaceUp = false, touchscreen = false))
    }
}
