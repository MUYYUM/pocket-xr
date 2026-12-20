package com.hayeco.flipspaces.core.spatial

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PanelReadyGateTest {
    @Test
    fun copiesThePickedImageWhenFinished() {
        val g = PanelReadyGate()
        assertEquals(1, g.choose(1) { true })
        assertEquals(1, g.picked)
    }

    @Test
    fun fallsBackToTheNewestOlderFinishedImage() {
        val g = PanelReadyGate()
        assertEquals(0, g.choose(1) { it == 0 })
        assertEquals(1, g.older)
    }

    @Test
    fun keepsTheLastPictureWhenNoneIsFinished() {
        val g = PanelReadyGate()
        assertNull(g.choose(1) { false })
        assertEquals(1, g.skipped)
    }

    @Test
    fun nothingWantedIsNothingCopied() {
        val g = PanelReadyGate()
        assertNull(g.choose(null) { true })
        assertEquals(0, g.skipped)
    }

    @Test
    fun copiesAnywayAfterTooManySkips() {
        val g = PanelReadyGate(maxSkips = 3)
        repeat(3) { assertNull(g.choose(0) { false }) }
        assertEquals(0, g.choose(0) { false })
        assertEquals(1, g.forced)
        assertEquals(4, g.longestStreak)
        assertNull(g.choose(0) { false }) // streak starts again
    }

    @Test
    fun lineReportsAndClears() {
        val g = PanelReadyGate()
        g.choose(0) { true }
        g.choose(0) { false }
        val line = g.line()
        assertTrue(line, line.startsWith("ready check: 1 copied as picked, 0 an older finished picture instead, 1 refreshes kept"))
        assertTrue(g.line().startsWith("ready check: 0 copied as picked"))
    }
}
