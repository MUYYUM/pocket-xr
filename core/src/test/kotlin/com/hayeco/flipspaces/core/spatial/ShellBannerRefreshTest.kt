package com.hayeco.flipspaces.core.spatial

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Unreleased: the flat banner follows the helper starting and stopping. */
class ShellBannerRefreshTest {
    private val helperDown = FlatBanner("Flat mode: the Pocket XR helper isn't running", "Start it", FlatFix.OPEN_SHIZUKU)

    @Test
    fun theHelperStartingClearsItsBannerAndOpensTheSpace() {
        val step = ShellBannerRefresh.decide(helperDown, null, GlassesSurface.SPACE, glassesPlugged = true, spaceUp = false)
        assertEquals(ShellBannerRefresh.Step(null, reopenSpace = true), step)
    }

    @Test
    fun aSpaceAlreadyUpIsNotOpenedAgain() {
        assertEquals(ShellBannerRefresh.Step(null, false), ShellBannerRefresh.decide(helperDown, null, GlassesSurface.SPACE, true, spaceUp = true))
    }

    @Test
    fun withoutGlassesOnlyTheBannerGoes() {
        assertEquals(ShellBannerRefresh.Step(null, false), ShellBannerRefresh.decide(helperDown, null, GlassesSurface.SPACE, false, false))
    }

    @Test
    fun stillFlatForAnotherReasonKeepsTheFlatHome() {
        val headOnly = FlatBanner("Flat mode: no head tracking", "Plug in", null)
        assertEquals(ShellBannerRefresh.Step(headOnly, false), ShellBannerRefresh.decide(helperDown, headOnly, GlassesSurface.FLAT_HOME, true, false))
    }

    @Test
    fun aBannerWithNoShellFixIsLeftAlone() {
        assertNull(ShellBannerRefresh.decide(FlatBanner("The Space was refused", "why", null), null, GlassesSurface.SPACE, true, false))
        assertNull(ShellBannerRefresh.decide(null, null, GlassesSurface.SPACE, true, false))
    }
}
