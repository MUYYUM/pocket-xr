package com.hayeco.flipspaces

import android.app.Application
import android.content.Context
import android.view.View
import androidx.test.core.app.ApplicationProvider
import com.hayeco.flipspaces.core.pointer.SpacePrompt
import com.hayeco.flipspaces.core.pointer.TrackpadSettings
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.lang.reflect.Proxy

/**
 * 1.6.75 (a YouTube viewer could not find how to start the Space; Mike: wallpapers far easier to find): the trackpad's
 * own Open the Space prompt, and the Menu's Open the Space and Wallpaper tiles, each reaching the host.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class FindSpaceWallpaper175Test {
    private val app: Application = ApplicationProvider.getApplicationContext()
    private val calls = ArrayList<String>()

    @After
    fun tearDown() {
        app.getSharedPreferences("trackpad", Context.MODE_PRIVATE).edit().clear().apply()
    }

    private fun host(answers: Map<String, Any?>): PadHost =
        Proxy.newProxyInstance(PadHost::class.java.classLoader, arrayOf(PadHost::class.java)) { proxy, m, args ->
            val t = m.returnType
            if (t == Void.TYPE) calls += m.name
            when {
                m.name == "equals" -> proxy === args?.get(0)
                m.name == "hashCode" -> System.identityHashCode(proxy)
                m.name == "toString" -> "test host"
                m.name in answers -> answers[m.name]
                m.name == "focusedTextSize" || m.name == "focusedSideBySide" || m.name == "focusedSwipeScroll" || m.name == "focusedShape" -> null
                t == java.lang.Boolean.TYPE -> false
                t == Integer.TYPE -> 0
                t == java.lang.Float.TYPE -> 0f
                t == java.lang.Long.TYPE -> 0L
                t == java.lang.Double.TYPE -> 0.0
                t == List::class.java -> emptyList<Any>()
                t == String::class.java -> ""
                t.isEnum -> t.enumConstants!![0]
                else -> null
            }
        } as PadHost

    private fun screen(answers: Map<String, Any?>, cover: Boolean = false) =
        PadScreen(app, host(answers)).apply { configure(TrackpadSettings(), cover) }

    private fun tiles(screen: PadScreen) =
        screen.menuRowTags().filter { it.startsWith(PadScreen.MENU_TILE) }.map { it.removePrefix(PadScreen.MENU_TILE) }

    private val waiting = mapOf<String, Any?>("glassesConnected" to true, "spacePrompt" to SpacePrompt.OPEN)

    @Test
    fun withTheGlassesInTheTrackpadOffersToOpenTheSpace() {
        val s = screen(waiting)
        assertEquals(SpacePrompt.OPEN, s.spacePromptShown)
        s.pressOpenSpace()
        assertTrue("openSpace" in calls)
    }

    @Test
    fun withoutGlassesItSaysToPlugThemIn() {
        val s = screen(mapOf("spacePrompt" to SpacePrompt.PLUG_IN))
        assertEquals(SpacePrompt.PLUG_IN, s.spacePromptShown)
        assertEquals(View.GONE, s.findViewWithTag<View>(PadScreen.SPACE_PROMPT_OPEN).visibility)
    }

    @Test
    fun nothingOnTheCoverOrWithTheSpaceUp() {
        assertEquals(SpacePrompt.NONE, screen(waiting, cover = true).spacePromptShown)
        assertEquals(SpacePrompt.NONE, screen(mapOf("spaceActive" to true, "glassesConnected" to true)).spacePromptShown)
    }

    @Test
    fun openTheSpaceIsTheMenusFirstTileWhileTheGlassesWait() {
        val s = screen(waiting).apply { openDrawer() }
        assertEquals(listOf("open_space", "wallpaper", "phone_home", "settings"), tiles(s))
        assertTrue(s.menuRow(PadScreen.MENU_TILE + "open_space")!!.performClick())
        assertTrue("openSpace" in calls)
    }

    @Test
    fun theWallpaperTileOpensThePicker() {
        val s = screen(mapOf("spaceActive" to true)).apply { openDrawer() }
        assertTrue("wallpaper" in tiles(s))
        assertTrue(s.menuRow(PadScreen.MENU_TILE + "wallpaper")!!.performClick())
        assertTrue("openWallpaper" in calls)
    }
}
