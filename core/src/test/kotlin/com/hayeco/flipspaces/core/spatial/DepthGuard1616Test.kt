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

    @Test
    fun ecoModeCapsAi3dRateScalesThermalAndHoldsStillEarlier() {
        assertEquals(83L, DepthGuard.effectivePeriodMs(33L, ThermalGuard.NONE, ecoMode = true))
        assertEquals(125L, DepthGuard.effectivePeriodMs(125L, ThermalGuard.NONE, ecoMode = true))
        assertEquals(124L, DepthGuard.effectivePeriodMs(33L, ThermalGuard.LIGHT, ecoMode = true))
        assertEquals(207L, DepthGuard.effectivePeriodMs(33L, ThermalGuard.MODERATE, ecoMode = true))
        assertEquals(50L, DepthGuard.effectivePeriodMs(40L, ThermalGuard.LIGHT, ecoMode = false))
        assertEquals(80L, DepthGuard.effectivePeriodMs(40L, ThermalGuard.MODERATE, ecoMode = false))

        assertTrue(DepthGuard.hold(ThermalGuard.NONE, DepthGuard.ECO_STILL_MS, ecoMode = true))
        assertFalse(DepthGuard.hold(ThermalGuard.NONE, DepthGuard.ECO_STILL_MS, ecoMode = false))
        assertEquals("still", DepthGuard.holdReason(ThermalGuard.NONE, DepthGuard.ECO_STILL_MS, ecoMode = true))
        assertNull(DepthGuard.holdReason(ThermalGuard.NONE, DepthGuard.ECO_STILL_MS, ecoMode = false))
        assertEquals("heat", DepthGuard.holdReason(ThermalGuard.SEVERE, 0L, ecoMode = true))
    }

    @Test
    fun adaptivePomStepsAndMotionAdaptivePeriodWork() {
        assertEquals(10, DepthGuard.pomSteps(0.032f, ecoMode = true))
        assertEquals(10, DepthGuard.pomSteps(0.075f, ecoMode = true))
        assertEquals(14, DepthGuard.pomSteps(0.032f, ecoMode = false))
        assertEquals(18, DepthGuard.pomSteps(0.045f, ecoMode = false))

        // Slow-moving scene doubles inference period (lets 60Hz motion field carry depth)
        assertEquals(166L, DepthGuard.motionAdaptivePeriodMs(83L, shiftPx = 0.1f, lumaDiff = 0.01f))
        // Active scene or cut keeps base period
        assertEquals(83L, DepthGuard.motionAdaptivePeriodMs(83L, shiftPx = 0.6f, lumaDiff = 0.01f))
        assertEquals(83L, DepthGuard.motionAdaptivePeriodMs(83L, shiftPx = 0.1f, lumaDiff = 0.05f))
    }
}
