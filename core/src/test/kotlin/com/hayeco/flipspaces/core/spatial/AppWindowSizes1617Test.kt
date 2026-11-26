package com.hayeco.flipspaces.core.spatial

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 1.6.17: the size each app's window opens at ([AppWindowSizes]). */
class AppWindowSizes1617Test {
    @Test
    fun anAppWithNoWindowYetHasNoSize() {
        assertNull(AppWindowSizes().of("com.example.app"))
    }

    @Test
    fun aSizeWrittenIsReadBack() {
        val sizes = AppWindowSizes()
        sizes.note("com.example.app", 44f, 25f, 1.6f)
        val s = sizes.of("com.example.app")!!
        assertEquals(44f, s.widthDeg, 0.01f)
        assertEquals(25f, s.heightDeg, 0.01f)
        assertEquals(1.6f, s.distanceM, 0.01f)
    }

    @Test
    fun notingTheSameSizeAgainSaysNothingChanged() {
        val sizes = AppWindowSizes()
        assertTrue(sizes.note("a", 40f, 22.5f, 1.4f))
        assertFalse(sizes.note("a", 40f, 22.5f, 1.4f))
        assertTrue(sizes.note("a", 50f, 22.5f, 1.4f))
    }

    @Test
    fun aRoundTripKeepsEveryApp() {
        val sizes = AppWindowSizes()
        sizes.note("com.one", 44f, 25f, 1.6f)
        sizes.note("com.two", 60f, 34f, 2.2f)
        val back = AppWindowSizes(sizes.encode())
        assertEquals(44f, back.of("com.one")!!.widthDeg, 0.01f)
        assertEquals(2.2f, back.of("com.two")!!.distanceM, 0.01f)
    }

    @Test
    fun brokenLinesAndOutOfRangeNumbersAreDroppedOrClamped() {
        val sizes = AppWindowSizes("nonsense\ncom.bad|1|2\ncom.wide|500|500|99\n")
        assertNull(sizes.of("nonsense"))
        assertNull(sizes.of("com.bad"))
        val wide = sizes.of("com.wide")!!
        assertEquals(PanelLimits.MAX_WIDTH_DEG, wide.widthDeg, 0.01f)
        assertEquals(PanelLimits.MAX_HEIGHT_DEG, wide.heightDeg, 0.01f)
        assertEquals(PanelLimits.MAX_DISTANCE, wide.distanceM, 0.01f)
    }
}
