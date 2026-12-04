package com.hayeco.flipspaces.core.spatial

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 1.6.50: the RayNeo Air 4 Pro and Air 3S Pro (USB 1BBB:AF50) lie unlike the GT, from a new user's Send logs (Galaxy Z
 * Fold 6, 30 Nov 2026: the picture tilted about 90 degrees). Gravity readings are the log's own, in m/s2.
 */
class RayNeoAirAxes1650Test {
    private val air = RayNeoProtocol.defaultAxes(RayNeoProtocol.VENDOR)
    private val gt = RayNeoProtocol.defaultAxes(RayNeoProtocol.VENDOR_GT)

    /** The worn readings at the starts and recentres of the log. */
    private val worn = listOf(
        Vec3(-0.23f, 9.08f, 3.69f),
        Vec3(0.48f, 9.01f, 3.82f),
        Vec3(-0.28f, 8.85f, 4.20f),
        Vec3(0.09f, 9.33f, 3.08f),
        Vec3(-0.38f, 7.36f, 6.46f),
    )

    @Test fun eachVendorHasItsOwnLayout() {
        assertEquals(AxisMap.XRIGHT_YUP_ZBACK, air)
        assertEquals(AxisMap.XFRONT_YLEFT_ZUP, gt)
        // None plugged in: the GT's, as before.
        assertEquals(AxisMap.XFRONT_YLEFT_ZUP, RayNeoProtocol.defaultAxes(null))
    }

    @Test fun theAirsGravityIsUpOnItsOwnLayoutAndSidewaysOnTheGts() {
        for (g in worn) {
            assertTrue("$g on the Air's layout", GravityAxes.angleFromUp(g, air) < 45f)
            // On the GT's layout the same reading is 60 to 75 degrees off up, the tilted picture the user saw.
            assertTrue("$g on the GT's layout", GravityAxes.angleFromUp(g, gt) > 45f)
        }
    }

    @Test fun theHeadLooksDownAndIsNotRolled() {
        val h = air.apply(Vec3(-0.23f, 9.08f, 3.69f))
        // Up leans to the head's back (looking down at the phone), hardly to a side.
        assertTrue("$h", h.z > 0f)
        assertTrue("$h", kotlin.math.abs(h.x) / h.length < 0.05f)
    }

    @Test fun theGravityCheckKeepsTheAirsLayout() {
        for (g in worn) {
            val v = GravityAxes.check(GravityAxes.Rest(g, "recentre"), air, air, knownLayout = GlassesModel.RAYNEO.layoutKnown)
            assertNull(v.line, v.axes)
        }
    }
}
