package com.hayeco.flipspaces

import android.app.Application
import android.content.Intent
import android.widget.TextView
import androidx.test.core.app.ApplicationProvider
import com.hayeco.flipspaces.core.PlayMove
import com.hayeco.flipspaces.core.ReviewAsk
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeFalse
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.lang.reflect.Proxy

/**
 * Unreleased (Mike, 12 Dec 2026): the "Pocket XR is on Google Play" card in the trackpad's Menu ([PadScreen], [PlayMove]),
 * shown in a plain build and never in one made with -Ppocketxr.play=true, and the Play build's "Rate Pocket XR on Google
 * Play" row ([ReviewAsk.RATE_ROW]), the other way round. Run both: `gradle :app:testDebugUnitTest` and
 * `gradle :app:testDebugUnitTest -Ppocketxr.play=true`.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class PlayMoveCardTest {
    private val app: Application = ApplicationProvider.getApplicationContext()
    private val prefs = TrackpadPrefs(app)

    /** A Menu with a host that answers every question with a plain default (as [SupportMenuRowTest]'s). */
    private fun menu(): PadScreen {
        val host = Proxy.newProxyInstance(PadHost::class.java.classLoader, arrayOf(PadHost::class.java)) { proxy, m, args ->
            val t = m.returnType
            when {
                m.name == "equals" -> proxy === args?.get(0)
                m.name == "hashCode" -> System.identityHashCode(proxy)
                m.name == "toString" -> "test host"
                m.name == "focusedTextSize" || m.name == "focusedSideBySide" || m.name == "focusedSwipeScroll" || m.name == "focusedShape" -> null
                t == java.lang.Boolean.TYPE -> false
                t == Integer.TYPE -> 0
                t == java.lang.Float.TYPE -> 0f
                t == java.lang.Long.TYPE -> 0L
                t == java.lang.Double.TYPE -> 0.0
                t == List::class.java -> emptyList<Any>()
                t == Pair::class.java -> Pair(2f, "2 m")
                t.isEnum -> t.enumConstants!![0]
                else -> null
            }
        } as PadHost
        return PadScreen(app, host).apply {
            showUpdate("99.0.0", onUpdate = {}, onLater = {})
            openDrawer()
        }
    }

    private fun PadScreen.press(tag: String) = assertTrue(tag, menuRow(tag)!!.performClick())

    /** Help and more open, where the Rate row is. */
    private fun helpOpen() = app.getSharedPreferences("trackpad", android.content.Context.MODE_PRIVATE).edit()
        .putBoolean(com.hayeco.flipspaces.core.pointer.TrackpadMenu.Section.HELP.key, true).commit()

    @Test
    fun aGitHubCopySeesTheCardOverTheUpdateRow() {
        assumeFalse(BuildConfig.PLAY_BUILD)
        val m = menu()
        assertNotNull(m.menuRow(PadScreen.MENU_PLAY_MOVE))
        // In the Menu's header: right under the Ko-fi pill, over the update row and the quick tiles.
        val tags = m.menuRowTags()
        assertEquals(tags.indexOf(PadScreen.MENU_KO_FI) + 1, tags.indexOf(PadScreen.MENU_PLAY_MOVE))
        assertTrue(tags.indexOf(PadScreen.MENU_PLAY_MOVE) < tags.indexOf(PadScreen.MENU_UPDATE))
        assertTrue(tags.indexOf(PadScreen.MENU_UPDATE) < tags.indexOfFirst { it.startsWith(PadScreen.MENU_TILE) })
        assertEquals(PlayMove.OPEN_PLAY, (m.menuRow(PadScreen.MENU_PLAY_MOVE_OPEN) as TextView).text)
        assertNotNull(m.menuRow(PadScreen.MENU_PLAY_MOVE_NOT_NOW))
        assertNotNull(m.menuRow(PadScreen.MENU_PLAY_MOVE_HIDE))
    }

    @Test
    fun thePlayBuildNeverShowsIt() {
        assumeTrue(BuildConfig.PLAY_BUILD)
        assertNull(menu().menuRow(PadScreen.MENU_PLAY_MOVE))
    }

    @Test
    fun openGooglePlayOpensThePlayPageAndEndsIt() {
        assumeFalse(BuildConfig.PLAY_BUILD)
        val m = menu()
        m.press(PadScreen.MENU_PLAY_MOVE_OPEN)
        val opened = shadowOf(app).nextStartedActivity
        assertEquals(Intent.ACTION_VIEW, opened.action)
        assertEquals(PlayMove.PLAY_URL, opened.dataString)
        assertTrue(prefs.playMove.done)
        assertNull(m.menuRow(PadScreen.MENU_PLAY_MOVE))
        assertNull(menu().menuRow(PadScreen.MENU_PLAY_MOVE))
    }

    @Test
    fun notNowHidesItForSevenDays() {
        assumeFalse(BuildConfig.PLAY_BUILD)
        val before = System.currentTimeMillis()
        val m = menu()
        m.press(PadScreen.MENU_PLAY_MOVE_NOT_NOW)
        assertNull(m.menuRow(PadScreen.MENU_PLAY_MOVE))
        assertNull(menu().menuRow(PadScreen.MENU_PLAY_MOVE))
        assertTrue(prefs.playMove.snoozedUntil >= before + PlayMove.SNOOZE_MS)
        assertFalse(prefs.playMove.done)
        // Seven days on, it is back.
        prefs.playMove = prefs.playMove.copy(snoozedUntil = System.currentTimeMillis() - 1)
        assertNotNull(menu().menuRow(PadScreen.MENU_PLAY_MOVE))
    }

    @Test
    fun dontShowAgainHidesItForGood() {
        assumeFalse(BuildConfig.PLAY_BUILD)
        val m = menu()
        m.press(PadScreen.MENU_PLAY_MOVE_HIDE)
        assertNull(m.menuRow(PadScreen.MENU_PLAY_MOVE))
        assertTrue(prefs.playMove.done)
        assertNull(shadowOf(app).nextStartedActivity)
        assertNull(menu().menuRow(PadScreen.MENU_PLAY_MOVE))
    }

    @Test
    fun anAnswerToTheOldTestersCardStillShowsThisOne() {
        assumeFalse(BuildConfig.PLAY_BUILD)
        app.getSharedPreferences("trackpad", android.content.Context.MODE_PRIVATE).edit().putBoolean("PlayTestersDone", true).commit()
        assertNotNull(menu().menuRow(PadScreen.MENU_PLAY_MOVE))
    }

    @Test
    fun itsOwnKeysLeaveTheTrackpadSettingsAlone() {
        val settings = prefs.settings
        prefs.playMove = PlayMove.State(snoozedUntil = 5L, done = true)
        assertEquals(settings, prefs.settings)
        assertEquals(PlayMove.State(snoozedUntil = 5L, done = true), prefs.playMove)
    }

    @Test
    fun thePlayBuildHasTheRateRowInHelp() {
        assumeTrue(BuildConfig.PLAY_BUILD)
        helpOpen()
        val m = menu()
        val row = m.menuRow(PadScreen.MENU_RATE)
        assertNotNull(row)
        row!!.performClick()
        val opened = shadowOf(app).nextStartedActivity
        assertEquals(Intent.ACTION_VIEW, opened.action)
        assertEquals("market://details?id=${app.packageName}", opened.dataString)
    }

    @Test
    fun aGitHubCopyHasNoRateRow() {
        assumeFalse(BuildConfig.PLAY_BUILD)
        helpOpen()
        assertNull(menu().menuRow(PadScreen.MENU_RATE))
    }
}
