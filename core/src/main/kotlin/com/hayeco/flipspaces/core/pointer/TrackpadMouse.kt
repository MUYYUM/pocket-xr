package com.hayeco.flipspaces.core.pointer

/**
 * 1.6.78 (a tester on a VITURE neckband, issue #273: a VITURE V1231 on Android 13, with its own small screen, a mouse
 * and no touchscreen): while the Space was up the trackpad hid Android's arrow over its screen, sent every mouse event
 * on it to the Space's pointer and captured the pointer on the phone's display. On a phone a finger still works the
 * trackpad, but with only a mouse its own buttons (Menu, Send logs) could not be reached. So the trackpad's screen
 * takes the mouse for the Space only when the device has a touchscreen; without one its arrow and clicks stay Android's.
 * The Space's own capture on the glasses is not decided here and stays.
 */
object TrackpadMouse {
    /** Android's InputDevice.SOURCE_TOUCHSCREEN: the touchscreen bit with the pointer class. */
    const val SOURCE_TOUCHSCREEN = 0x00001002

    /** Whether any of the input devices' sources (InputDevice.getSources, one a device) is a touchscreen. */
    fun hasTouchscreen(deviceSources: List<Int>): Boolean =
        deviceSources.any { it and SOURCE_TOUCHSCREEN == SOURCE_TOUCHSCREEN }

    /**
     * Whether the trackpad's screen hides Android's arrow, sends its mouse events to the Space's pointer and captures the
     * pointer there: only while the Space is up and a finger can still work the trackpad.
     */
    fun padTakesMouse(spaceUp: Boolean, touchscreen: Boolean): Boolean = spaceUp && touchscreen
}
