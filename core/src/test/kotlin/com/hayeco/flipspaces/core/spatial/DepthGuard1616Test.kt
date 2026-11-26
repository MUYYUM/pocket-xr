package com.hayeco.flipspaces.core.spatial

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 1.6.16: AI 3D's power and heat guard. A map is only made when the picture changes, and heat slows the maps down
 * before stopping them, so a still window and a hot phone cost nothing.
 */
class DepthGuard1616Test {

    @Test
    fun aCoolPhoneWithAMovingPictureRunsAtTheSetting() {
        assertEquals(125L, DepthGuard.periodMs(125L, ThermalGuard.NONE))
        assertEquals(125L, DepthGuard.periodMs(125L, ThermalGuard.LIGHT))
        assertFalse(DepthGuard.hold(ThermalGuard.NONE, 0L))
        assertNull(DepthGuard.holdReason(ThermalGuard.LIGHT, 500L))
    }

    @Test
    fun moderateHeatHalvesTheMaps() {
        assertEquals(250L, DepthGuard.periodMs(125L, ThermalGuard.MODERATE))
        assertEquals(166L, DepthGuard.periodMs(83L, ThermalGuard.MODERATE))
        assertFalse(DepthGuard.hold(ThermalGuard.MODERATE, 0L))
        assertNull(DepthGuard.holdReason(ThermalGuard.MODERATE, 0L))
    }

    @Test
    fun severeHeatHoldsTheLastMap() {
        assertTrue(DepthGuard.hold(ThermalGuard.SEVERE, 0L))
        assertTrue(DepthGuard.hold(ThermalGuard.CRITICAL, 0L))
        assertEquals("heat", DepthGuard.holdReason(ThermalGuard.SEVERE, 0L))
    }

    @Test
    fun aStillWindowNeedsNoNewMapAfterTheHoldTime() {
        assertFalse(DepthGuard.hold(ThermalGuard.NONE, DepthGuard.STILL_MS - 1))
        assertTrue(DepthGuard.hold(ThermalGuard.NONE, DepthGuard.STILL_MS))
        assertEquals("still", DepthGuard.holdReason(ThermalGuard.NONE, DepthGuard.STILL_MS))
        assertEquals("still", DepthGuard.holdReason(ThermalGuard.LIGHT, 60_000L))
    }

    @Test
    fun heatIsNamedFirstSinceItOutlastsTheWindowBeingStill() {
        assertEquals("heat", DepthGuard.holdReason(ThermalGuard.CRITICAL, 60_000L))
    }
}
