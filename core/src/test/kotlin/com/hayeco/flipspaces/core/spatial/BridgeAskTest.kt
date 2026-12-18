package com.hayeco.flipspaces.core.spatial

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * Bridge test 3: what Pocket XR asks VITURE glasses switched through the Glasses Bridge ([ViewModeChoice.bridgeAsk]),
 * from the modes Crr66's Luma XR offered (logs of 27 to 30 Nov 2026): one at a time, with 640x480 always beside it.
 */
class BridgeAskTest {
    private val in2d = listOf(Triple(1920, 1080, 60f), Triple(640, 480, 60f))
    private val in2d1200 = listOf(Triple(1920, 1200, 60f), Triple(640, 480, 60f))
    private val in3d = listOf(Triple(3840, 1080, 60f), Triple(640, 480, 60f))

    @Test
    fun theButtonTurnedOffWithTheGlassesIn3dAsksThemFor2d() {
        // The bug: the plan read this as a 2D canvas on the wide mode and asked nothing.
        assertEquals(false, ViewModeChoice.bridgeAsk(GlassesView.FLAT_2D, in3d))
    }

    @Test
    fun theButtonTurnedOnWithTheGlassesIn2dAsksThemFor3d() {
        assertEquals(true, ViewModeChoice.bridgeAsk(GlassesView.SBS_3D, in2d))
        assertEquals(true, ViewModeChoice.bridgeAsk(GlassesView.SBS_3D, in2d1200))
    }

    @Test
    fun glassesAlreadyShowingTheViewAreNotAsked() {
        assertNull(ViewModeChoice.bridgeAsk(GlassesView.FLAT_2D, in2d))
        assertNull(ViewModeChoice.bridgeAsk(GlassesView.SBS_3D, in3d))
    }

    @Test
    fun only640x480IsNotAFlatModeToSwitchFrom() {
        // While the display re-plugs, only the fallback may be listed: nothing is asked on that.
        assertNull(ViewModeChoice.bridgeAsk(GlassesView.SBS_3D, listOf(Triple(640, 480, 60f))))
        assertNull(ViewModeChoice.bridgeAsk(GlassesView.FLAT_2D, listOf(Triple(640, 480, 60f))))
    }

    @Test
    fun theGlassesOwnSwitchIsFollowedBeforeAnythingIsAsked() {
        // The hardware switch to 3D with the view in 2D: followGlasses turns the view to 3D first, so no 2D ask goes out.
        val followed = ViewModeChoice.followGlasses(GlassesView.FLAT_2D, in3d, WideKind.BY_VIEW, glassesMenuOnly = true)
        assertEquals(GlassesView.SBS_3D, followed)
        assertNull(ViewModeChoice.bridgeAsk(followed!!, in3d))
        // And back to 2D with the glasses' own switch.
        val back = ViewModeChoice.followGlasses(GlassesView.SBS_3D, in2d, WideKind.BY_VIEW, glassesMenuOnly = true)
        assertEquals(GlassesView.FLAT_2D, back)
        assertNull(ViewModeChoice.bridgeAsk(back!!, in2d))
    }
}
