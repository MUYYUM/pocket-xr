package com.hayeco.flipspaces.core.pointer

/**
 * Unreleased (Crr66, 1 Dec 2026, Galaxy S20, Pocket XR from Google Play: Netflix went full screen on the glasses, which
 * said "check your phone", but the phone showed only the trackpad; the notification with Set up was missed, and he could
 * not find where the pointer's setting lives): the trackpad itself shows a card with the pointer's Set up while the
 * pointer is off.
 *
 * Two kinds. [Kind.PROTECTED]: an app that protects its video has just gone full screen on the glasses, where only the
 * pointer can tap; it shows on the main screen and the cover screen, and Not now only hides it until the next such app.
 * [Kind.OFF]: the pointer is off at any other time; main screen only (as the update banner), and Not now hides it until
 * Android turns the pointer off again in an update ([com.hayeco.flipspaces.core.UpdateAccess]).
 */
object PointerSetupCard {
    enum class Kind { PROTECTED, OFF }

    /**
     * What the card shows: its [kind], the protected app's [label] for [Kind.PROTECTED], whether its button installs the
     * add-on, and whether it gives the restricted settings steps with an App info button ([RestrictedSettings]).
     */
    data class Show(val kind: Kind, val label: String?, val install: Boolean, val restricted: Boolean = false)

    /**
     * The card for this moment, or null for none.
     * [pointerOn]: the pointer service is on (linked, or switched on in Settings and not bound yet).
     * [addonInstalled]: the add-on is there (always in the Google Play build, which carries it).
     * [protectedLabel]: the protected app full screen on the glasses whose card was not yet put away, else null.
     * [offDismissed]: Not now was pressed on the [Kind.OFF] card since the pointer was last lost.
     * [cover]: the trackpad is on a cover screen.
     * [restricted]: Android greys out the pointer's switch until Allow restricted settings ([RestrictedSettings.applies]);
     * it only counts when the add-on is there (there is no switch to grey out before).
     */
    fun decide(pointerOn: Boolean, addonInstalled: Boolean, protectedLabel: String?, offDismissed: Boolean, cover: Boolean, restricted: Boolean = false): Show? {
        if (pointerOn) return null
        val install = !addonInstalled
        val steps = restricted && addonInstalled
        if (protectedLabel != null) return Show(Kind.PROTECTED, protectedLabel, install, steps)
        if (offDismissed || cover) return null
        return Show(Kind.OFF, null, install, steps)
    }
}
