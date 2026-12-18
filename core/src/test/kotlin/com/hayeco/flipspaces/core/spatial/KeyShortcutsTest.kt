package com.hayeco.flipspaces.core.spatial

import com.hayeco.flipspaces.core.spatial.KeyShortcut.Companion.META_ALT_LEFT_ON
import com.hayeco.flipspaces.core.spatial.KeyShortcut.Companion.META_ALT_ON
import com.hayeco.flipspaces.core.spatial.KeyShortcut.Companion.META_ALT_RIGHT_ON
import com.hayeco.flipspaces.core.spatial.KeyShortcut.Companion.META_CTRL_LEFT_ON
import com.hayeco.flipspaces.core.spatial.KeyShortcut.Companion.META_CTRL_ON
import com.hayeco.flipspaces.core.spatial.KeyShortcut.Companion.META_META_ON
import com.hayeco.flipspaces.core.spatial.KeyShortcut.Companion.META_SHIFT_ON
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Unreleased (a tester with a Dell keyboard: desktop-like shortcuts): Ctrl+Alt and a letter ([KeyShortcut]). */
class KeyShortcutsTest {
    private val ctrlAlt = META_CTRL_ON or META_CTRL_LEFT_ON or META_ALT_ON or META_ALT_LEFT_ON

    @Test
    fun ctrlAltAndALetterIsTheSpacesOwn() {
        assertEquals(KeyShortcut.RECENTER, KeyShortcut.match(46, ctrlAlt))
        assertEquals(KeyShortcut.ADJUST_ALL, KeyShortcut.match(29, ctrlAlt))
        assertEquals(KeyShortcut.ARRANGE, KeyShortcut.match(35, ctrlAlt))
        assertEquals(KeyShortcut.LAUNCHER, KeyShortcut.match(40, ctrlAlt))
        assertEquals(KeyShortcut.CLOSE_WINDOW, KeyShortcut.match(51, ctrlAlt))
        // Right Ctrl with right Alt too.
        assertEquals(KeyShortcut.RECENTER, KeyShortcut.match(46, META_CTRL_ON or META_ALT_ON or META_ALT_RIGHT_ON))
        // Unreleased (a tester): Ctrl+Alt with Left or Right cycles the windows.
        assertEquals(KeyShortcut.PREVIOUS_WINDOW, KeyShortcut.match(21, ctrlAlt))
        assertEquals(KeyShortcut.NEXT_WINDOW, KeyShortcut.match(22, ctrlAlt))
        // Another letter with Ctrl+Alt goes to the app.
        assertNull(KeyShortcut.match(31, ctrlAlt))
    }

    @Test
    fun typingAndTheAppsOwnShortcutsAreLeftAlone() {
        // R alone, Ctrl+R (reload), Alt+R, and AltGr+R (Alt on the right with no Ctrl, how European layouts type).
        assertNull(KeyShortcut.match(46, 0))
        assertNull(KeyShortcut.match(46, META_CTRL_ON or META_CTRL_LEFT_ON))
        assertNull(KeyShortcut.match(46, META_ALT_ON or META_ALT_LEFT_ON))
        assertNull(KeyShortcut.match(46, META_ALT_ON or META_ALT_RIGHT_ON))
        // Shift or Win held as well.
        assertNull(KeyShortcut.match(46, ctrlAlt or META_SHIFT_ON))
        assertNull(KeyShortcut.match(46, ctrlAlt or META_META_ON))
    }

    @Test
    fun arrowsStayTheAppsWithoutCtrlAndAlt() {
        // A bare arrow moves the caret or scrolls a page; Ctrl+arrow jumps a word, Alt+Left is a browser's Back,
        // Shift+Ctrl+Alt selects in some editors, and Win+arrows are DeX's.
        for (arrow in listOf(21, 22)) {
            assertNull(KeyShortcut.match(arrow, 0))
            assertNull(KeyShortcut.match(arrow, META_CTRL_ON or META_CTRL_LEFT_ON))
            assertNull(KeyShortcut.match(arrow, META_ALT_ON or META_ALT_LEFT_ON))
            assertNull(KeyShortcut.match(arrow, ctrlAlt or META_SHIFT_ON))
            assertNull(KeyShortcut.match(arrow, ctrlAlt or META_META_ON))
            assertNull(KeyShortcut.match(arrow, META_META_ON))
        }
        // Up and Down with Ctrl+Alt are not the Space's.
        assertNull(KeyShortcut.match(19, ctrlAlt))
        assertNull(KeyShortcut.match(20, ctrlAlt))
    }

    @Test
    fun theKeysAreWrittenForPeople() {
        assertEquals("Ctrl+Alt+R", KeyShortcut.RECENTER.keys)
        assertEquals("Ctrl+Alt+W", KeyShortcut.CLOSE_WINDOW.keys)
        assertEquals("Ctrl+Alt+Left", KeyShortcut.PREVIOUS_WINDOW.keys)
        assertEquals("Ctrl+Alt+Right", KeyShortcut.NEXT_WINDOW.keys)
    }
}
