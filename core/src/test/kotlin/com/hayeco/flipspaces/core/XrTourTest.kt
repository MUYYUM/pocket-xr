package com.hayeco.flipspaces.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The Android XR tour (Mike, 29 Nov 2026). */
class XrTourTest {
    @Test
    fun stepsInOrder() {
        assertEquals(listOf(XrTour.Step.WELCOME, XrTour.Step.COMPUTER, XrTour.Step.FIND, XrTour.Step.WINDOWS, XrTour.Step.DONE), XrTour.STEPS)
    }

    @Test
    fun nextAndBackStopAtTheEnds() {
        assertEquals(XrTour.Step.COMPUTER, XrTour.next(XrTour.Step.WELCOME))
        assertEquals(XrTour.Step.FIND, XrTour.back(XrTour.Step.WINDOWS))
        assertNull(XrTour.next(XrTour.Step.DONE))
        assertNull(XrTour.back(XrTour.Step.WELCOME))
    }

    @Test
    fun eachComputerHasItsOwnApp() {
        assertEquals("https://github.com/pocket-xr/pocket-xr-windows/releases/latest", XrTour.Computer.WINDOWS.url)
        assertEquals("https://github.com/pocket-xr/pocket-xr-mac/releases/latest", XrTour.Computer.MAC.url)
        assertEquals("https://github.com/pocket-xr/pocket-xr-deck/releases/latest", XrTour.Computer.LINUX.url)
        assertEquals(3, XrTour.Computer.entries.map { it.url }.toSet().size)
    }

    @Test
    fun opensByItselfOnlyTheFirstTime() {
        assertTrue(XrTour.opensByItself(seen = false))
        assertFalse(XrTour.opensByItself(seen = true))
    }

    @Test
    fun findStep() {
        assertEquals(XrTour.Find.LOOKING, XrTour.find(found = 0, ready = 0))
        assertEquals(XrTour.Find.FOUND, XrTour.find(found = 2, ready = 0))
        assertEquals(XrTour.Find.PAIRED, XrTour.find(found = 0, ready = 1))
        assertEquals(XrTour.Find.PAIRED, XrTour.find(found = 1, ready = 1))
    }
}
