package com.hayeco.flipspaces.core.spatial

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** [SpaceUnplug.adoptGlasses]: Mike's Flip 7 and Aura log of 13 Dec 2026, Full SBS 3D lost after the Space moved. */
class SpaceAdoptGlassesTest {
    @Test
    fun `a Space opened on the phone and now on the glasses takes their display`() {
        // 00:26:55: started on the phone (display 0), then brought to the front on the glasses (display 721).
        assertTrue(SpaceUnplug.adoptGlasses(openedOn = 0, nowOn = 721, glassesId = 721))
        // 00:27:12: the glasses came back as display 732 and Android moved the Space there.
        assertTrue(SpaceUnplug.adoptGlasses(openedOn = 0, nowOn = 732, glassesId = 732))
    }

    @Test
    fun `a Space opened on an earlier glasses display takes the new one`() {
        assertTrue(SpaceUnplug.adoptGlasses(openedOn = 721, nowOn = 732, glassesId = 732))
    }

    @Test
    fun `a Space already opened on the glasses stays as it is`() {
        assertFalse(SpaceUnplug.adoptGlasses(openedOn = 721, nowOn = 721, glassesId = 721))
    }

    @Test
    fun `a Space not on the glasses display is left alone`() {
        // On the phone with the glasses there: the move to the phone has its own close.
        assertFalse(SpaceUnplug.adoptGlasses(openedOn = 721, nowOn = 0, glassesId = 721))
        assertFalse(SpaceUnplug.adoptGlasses(openedOn = 0, nowOn = 0, glassesId = 721))
        // On some other display.
        assertFalse(SpaceUnplug.adoptGlasses(openedOn = 0, nowOn = 5, glassesId = 721))
    }

    @Test
    fun `no glasses or no display adopts nothing`() {
        assertFalse(SpaceUnplug.adoptGlasses(openedOn = 0, nowOn = 721, glassesId = null))
        assertFalse(SpaceUnplug.adoptGlasses(openedOn = 0, nowOn = null, glassesId = 721))
        // The phone is never taken as the glasses.
        assertFalse(SpaceUnplug.adoptGlasses(openedOn = 721, nowOn = 0, glassesId = 0))
    }

    @Test
    fun `once taken the Space closes with the glasses like one opened there`() {
        val adopted = 732
        assertTrue(SpaceUnplug.openedOffPhone(adopted))
        assertTrue(SpaceUnplug.closeOnRemoved(adopted, 732))
        assertTrue(SpaceUnplug.closeOnMove(adopted, 0))
        assertTrue(SpaceUnplug.holdOnOpen(adopted))
    }
}
