package com.hayeco.flipspaces.core.spatial

import com.hayeco.flipspaces.core.spatial.LauncherAtStart.Why
import org.junit.Assert.assertEquals
import org.junit.Test

/** 1.6.38 (Mike, 28 Nov 2026): the launcher opens by itself when a Space starts empty, not on a re-plug. */
class LauncherAtStartTest {
    @Test
    fun theFirstSpaceOfTheRunWithNoWindowsOpensIt() {
        assertEquals(Why.EMPTY_START, LauncherAtStart.decide(windows = 0, open = false, sinceLastSpaceMs = null, openInLastSpace = false))
    }

    @Test
    fun aSpaceBackAfterTenSecondsIsANewStart() {
        assertEquals(Why.EMPTY_START, LauncherAtStart.decide(0, false, LauncherAtStart.NEW_START_MS, false))
        assertEquals(Why.EMPTY_START, LauncherAtStart.decide(0, false, 60_000L, true))
    }

    @Test
    fun notWithWindowsOpen() {
        assertEquals(Why.NONE, LauncherAtStart.decide(windows = 2, open = false, sinceLastSpaceMs = null, openInLastSpace = false))
        assertEquals(Why.NONE, LauncherAtStart.decide(1, false, 30_000L, false))
    }

    @Test
    fun notWhenItIsOpenAlready() {
        assertEquals(Why.NONE, LauncherAtStart.decide(0, true, null, false))
        assertEquals(Why.NONE, LauncherAtStart.decide(0, true, 2_000L, true))
    }

    @Test
    fun aRePlugDoesNotReopenALauncherTheUserClosed() {
        // The glasses switched to 3D 3 s after the user closed the launcher in an empty Space.
        assertEquals(Why.NONE, LauncherAtStart.decide(windows = 0, open = false, sinceLastSpaceMs = 3_000L, openInLastSpace = false))
    }

    @Test
    fun aRePlugKeepsALauncherThatWasOpen() {
        // The first plug-in opened it, then the glasses' 3D switch started the Space again.
        assertEquals(Why.KEPT, LauncherAtStart.decide(windows = 0, open = false, sinceLastSpaceMs = 1_500L, openInLastSpace = true))
        assertEquals(Why.KEPT, LauncherAtStart.decide(3, false, 9_999L, true))
    }
}
