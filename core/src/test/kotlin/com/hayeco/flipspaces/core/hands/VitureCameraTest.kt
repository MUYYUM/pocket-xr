package com.hayeco.flipspaces.core.hands

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** VITURE glasses' cameras as the hands source: known by their Sonix ids, and ahead of any other USB camera. */
class VitureCameraTest {
    private val lumaCamera = Triple(0x0C45, 0x636B, true)
    private val beastCamera = Triple(0x0C45, 0x6368, true)
    private val vitureGlasses = Triple(0x35CA, 0x1211, false)
    private val webcam = Triple(0x046D, 0x085B, true)

    @Test
    fun knowsVituresCameras() {
        assertTrue(GlassesUsb.isVitureCamera(0x0C45, 0x636B))
        assertTrue(GlassesUsb.isVitureCamera(0x0C45, 0x6368))
        assertFalse("another Sonix camera", GlassesUsb.isVitureCamera(0x0C45, 0x6366))
        assertFalse("VITURE's own vendor id is the glasses, not the camera", GlassesUsb.isVitureCamera(0x35CA, 0x636B))
    }

    @Test
    fun theVitureCameraComesBeforeAnotherUsbCamera() {
        assertEquals(2, GlassesUsb.pickCamera(listOf(webcam, vitureGlasses, lumaCamera)))
        assertEquals(1, GlassesUsb.pickCamera(listOf(vitureGlasses, beastCamera)))
    }

    @Test
    fun xrealStaysFirstAndAnyCameraStaysLast() {
        val aura = Triple(0x3318, 0x043A, true)
        assertEquals(1, GlassesUsb.pickCamera(listOf(lumaCamera, aura)))
        assertEquals(0, GlassesUsb.pickCamera(listOf(webcam, vitureGlasses)))
        assertNull(GlassesUsb.pickCamera(listOf(vitureGlasses)))
    }
}
