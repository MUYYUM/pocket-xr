package com.hayeco.flipspaces.core.pointer

import com.hayeco.flipspaces.core.pointer.PointerSetupCard.Kind
import com.hayeco.flipspaces.core.pointer.PointerSetupCard.Show
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Unreleased (Crr66): when the trackpad shows the pointer's Set up card. */
class PointerSetupCardTest {
    private fun decide(on: Boolean = false, installed: Boolean = true, protected: String? = null, dismissed: Boolean = false, cover: Boolean = false) =
        PointerSetupCard.decide(on, installed, protected, dismissed, cover)

    @Test fun nothingWhileThePointerIsOn() {
        assertNull(decide(on = true))
        assertNull(decide(on = true, protected = "Netflix"))
        assertNull(decide(on = true, installed = false, protected = "Netflix", cover = true))
    }

    @Test fun aProtectedAppFullScreenShowsItsCard() {
        assertEquals(Show(Kind.PROTECTED, "Netflix", install = false), decide(protected = "Netflix"))
    }

    @Test fun theProtectedCardShowsEvenAfterNotNowOnTheOffCardAndOnTheCover() {
        assertEquals(Show(Kind.PROTECTED, "Netflix", install = false), decide(protected = "Netflix", dismissed = true))
        assertEquals(Show(Kind.PROTECTED, "Netflix", install = false), decide(protected = "Netflix", cover = true))
    }

    @Test fun withoutTheAddOnItsButtonInstallsIt() {
        assertEquals(Show(Kind.PROTECTED, "Netflix", install = true), decide(installed = false, protected = "Netflix"))
        assertEquals(Show(Kind.OFF, null, install = true), decide(installed = false))
    }

    @Test fun thePointerOffShowsTheOffCardOnTheMainScreen() {
        assertEquals(Show(Kind.OFF, null, install = false), decide())
    }

    @Test fun notNowAndTheCoverHideTheOffCard() {
        assertNull(decide(dismissed = true))
        assertNull(decide(cover = true))
    }
}
