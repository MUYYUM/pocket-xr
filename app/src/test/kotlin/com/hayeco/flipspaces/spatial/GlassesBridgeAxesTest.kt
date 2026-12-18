package com.hayeco.flipspaces.spatial

import com.hayeco.flipspaces.core.spatial.AxisMap
import com.hayeco.flipspaces.core.spatial.GravityAxes
import com.hayeco.flipspaces.core.spatial.Vec3
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

/** Crr66's VITURE Luma XR through bridgetest1 (30 Nov 2026): the SDK's raw samples, turned into Pocket XR's head axes. */
class GlassesBridgeAxesTest {
    private val head = AxisMap.XRIGHT_YUP_ZBACK

    /** Worn readings from his log, in g, as the SDK sent them. */
    private val worn = listOf(
        floatArrayOf(-0.26f, 0.01f, 0.97f),
        floatArrayOf(-0.43f, -0.04f, 0.91f),
        floatArrayOf(-0.21f, -0.05f, 0.99f),
        floatArrayOf(0.20f, -0.02f, 0.99f),
    )

    private fun accel(v: FloatArray) = GlassesBridgeLink.toMs2(GlassesBridgeLink.sdkToHead(v[0], v[1], v[2]))

    @Test fun gravityIsOneGAndUp() {
        for (v in worn) {
            val a = accel(v)
            assertEquals("$a", 9.81f, a.length, 0.6f)
            assertTrue("$a", GravityAxes.angleFromUp(a, head) < 30f)
            // His start gate never passed on 1.00 m/s2; the gravity check now keeps the layout.
            assertNull(GravityAxes.check(GravityAxes.Rest(a, "recentre"), head, head).axes)
        }
    }

    @Test fun lookingDownLeansUpToTheBackWithNoRoll() {
        val a = accel(floatArrayOf(-0.26f, 0.01f, 0.97f))
        assertTrue("$a", a.z > 0f)
        assertTrue("$a", abs(a.x) / a.length < 0.05f)
    }

    @Test fun aTurnIsAboutUpAndANodAboutTheSide() {
        // A turn about the sensor's z (its up) is a turn about the head's up, not a roll.
        val turn = GlassesBridgeLink.sdkToHead(0f, 0f, 1f)
        assertEquals(0f, abs(turn.x), 1e-6f)
        assertEquals(1f, turn.y, 1e-6f)
        assertEquals(0f, abs(turn.z), 1e-6f)
        // A nod about the sensor's y (its left) is about the head's side axis, not a turn.
        val nod = GlassesBridgeLink.sdkToHead(0f, 1f, 0f)
        assertEquals(1f, abs(nod.x), 1e-6f)
        assertEquals(0f, nod.y, 1e-6f)
    }

    @Test fun mPerS2IsLeftAlone() {
        val a = GlassesBridgeLink.toMs2(Vec3(0f, 9.7f, 1f))
        assertEquals(9.7f, a.y, 1e-6f)
    }
}
