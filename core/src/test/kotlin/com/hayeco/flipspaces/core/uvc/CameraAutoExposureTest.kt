package com.hayeco.flipspaces.core.uvc

import com.hayeco.flipspaces.core.uvc.CameraAutoExposure.APERTURE_PRIORITY
import com.hayeco.flipspaces.core.uvc.CameraAutoExposure.AUTO
import com.hayeco.flipspaces.core.uvc.CameraAutoExposure.MANUAL
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** 16 December 2026: auto exposure for glasses cameras that start in manual exposure (a Luma Ultra's dark preview). */
class CameraAutoExposureTest {
    @Test fun manualWithAperturePriorityOfferedTurnsItOn() {
        assertEquals(APERTURE_PRIORITY, CameraAutoExposure.plan(MANUAL, MANUAL or APERTURE_PRIORITY))
        assertEquals(APERTURE_PRIORITY, CameraAutoExposure.plan(MANUAL, MANUAL or AUTO or APERTURE_PRIORITY))
    }

    @Test fun manualWithOnlyAutoOfferedTurnsAutoOn() {
        assertEquals(AUTO, CameraAutoExposure.plan(MANUAL, MANUAL or AUTO))
    }

    @Test fun leavesACameraAlreadyOnAuto() {
        assertNull(CameraAutoExposure.plan(AUTO, MANUAL or AUTO))
        assertNull(CameraAutoExposure.plan(APERTURE_PRIORITY, MANUAL or APERTURE_PRIORITY))
    }

    @Test fun leavesTheCameraAloneWithoutAnswersOrAutoModes() {
        assertNull(CameraAutoExposure.plan(null, MANUAL or AUTO))
        assertNull(CameraAutoExposure.plan(MANUAL, null))
        assertNull(CameraAutoExposure.plan(MANUAL, MANUAL))
    }

    @Test fun namesModes() {
        assertEquals("aperture priority", CameraAutoExposure.modeName(APERTURE_PRIORITY))
        assertEquals("?", CameraAutoExposure.modeName(null))
        assertEquals("0x10", CameraAutoExposure.modeName(0x10))
    }
}
