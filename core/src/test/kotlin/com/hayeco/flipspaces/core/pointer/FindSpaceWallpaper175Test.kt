package com.hayeco.flipspaces.core.pointer

import com.hayeco.flipspaces.core.pointer.TrackpadMenu.Item
import com.hayeco.flipspaces.core.pointer.TrackpadMenu.State
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 1.6.75 (a YouTube viewer could not find how to start the Space; Mike: wallpapers far easier to find): Open the Space
 * and Wallpaper as quick tiles, and the trackpad's own prompt while no Space runs.
 */
class FindSpaceWallpaper175Test {
    @Test
    fun openTheSpaceIsTheFirstTileWhileTheGlassesWaitForIt() {
        val quick = TrackpadMenu.sections(State(glassesConnected = true)).first()
        assertEquals(listOf(Item.OPEN_SPACE, Item.WALLPAPER, Item.PHONE_HOME, Item.SETTINGS), quick.second)
    }

    @Test
    fun openTheSpaceGoesOnceItIsUpOrWithoutGlasses() {
        assertFalse(Item.OPEN_SPACE in TrackpadMenu.items(State(glassesConnected = true, spaceActive = true)))
        assertFalse(Item.OPEN_SPACE in TrackpadMenu.items(State()))
    }

    @Test
    fun wallpaperIsAlwaysInTheMenuTheCoverToo() {
        assertTrue(Item.WALLPAPER in TrackpadMenu.items(State()))
        assertTrue(Item.WALLPAPER in TrackpadMenu.items(State(spaceActive = true)))
        assertTrue(Item.WALLPAPER in TrackpadMenu.items(State(cover = true)))
    }

    @Test
    fun theQuickTilesStillFitTwoRowsInASession() {
        val session = State(spaceActive = true, steadyOffered = true, glassesConnected = true)
        assertEquals(2 * TrackpadMenu.TILES_ACROSS, TrackpadMenu.sections(session).first().second.size)
    }

    @Test
    fun thePromptSaysWhatIsMissing() {
        assertEquals(SpacePrompt.OPEN, SpacePrompt.of(cover = false, spaceActive = false, glassesConnected = true))
        assertEquals(SpacePrompt.PLUG_IN, SpacePrompt.of(cover = false, spaceActive = false, glassesConnected = false))
        assertEquals(SpacePrompt.NONE, SpacePrompt.of(cover = false, spaceActive = true, glassesConnected = true))
        // The cover has no room; its Menu has the tile.
        assertEquals(SpacePrompt.NONE, SpacePrompt.of(cover = true, spaceActive = false, glassesConnected = true))
        // On Android XR the system owns the glasses' display.
        assertEquals(SpacePrompt.NONE, SpacePrompt.of(cover = false, spaceActive = false, glassesConnected = false, systemOwnsGlasses = true))
    }
}
