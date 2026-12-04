package com.hayeco.flipspaces.core.spatial

/**
 * 1.6.42 (Mike, 29 Nov 2026, XREAL Aura in 3D: Netflix "shows messed up split screen"; his log: "Full screen start of
 * .ui.launch.UIWebViewActivity on display 218: launch bounds of the whole display (3840x1080)"): an app that protects its
 * video opens full screen on the glasses' own display, where nothing of Pocket XR's can copy it into both halves. With
 * the glasses in 3D side by side, each eye saw a different half of it. So on glasses Pocket XR switches, 2D is asked for
 * first, the app opens once the glasses show it, and the view's own 2D / 3D comes back when the app closes.
 */
object ProtectedFlat {
    /** How long the app waits for the glasses to show 2D before it opens anyway. */
    const val WAIT_MS = 12_000L

    /** A Space that starts while the app is gone this long after it opened lets go of the 2D it held. */
    const val GONE_MS = 5_000L

    enum class Step { OPEN_NOW, SWITCH_TO_2D_FIRST, OPEN_SPLIT }

    /**
     * What opening a protected app does: [sideBySide] is the Space's picture as two eyes on a 3840 wide display,
     * [switchable] whether Pocket XR can switch these glasses to 2D (XREAL over the control link, with the user's
     * automatic 2D / 3D on).
     */
    fun onOpen(sideBySide: Boolean, switchable: Boolean): Step = when {
        !sideBySide -> Step.OPEN_NOW
        switchable -> Step.SWITCH_TO_2D_FIRST
        else -> Step.OPEN_SPLIT
    }

    /** The view the Space asks of the glasses: 2D while a protected app is waiting for it or open ([holding]). */
    fun view(stored: GlassesView, holding: Boolean): GlassesView = if (holding) GlassesView.FLAT_2D else stored

    /** Whether [plan] is the glasses showing 2D as one picture, which a protected app can open on. */
    fun flatShown(plan: ViewPlan): Boolean =
        plan.wanted == GlassesView.FLAT_2D && plan.met && plan.draws == StereoMode.MONO && !plan.canvas

    /** Why the waiting app opens now, or null while it waits: the glasses show 2D, or [WAIT_MS] went by. */
    fun openNow(flat: Boolean, waitedMs: Long): String? = when {
        flat -> "the glasses show 2D"
        waitedMs >= WAIT_MS -> "2D did not come in ${WAIT_MS / 1000} s, so it opens as it is"
        else -> null
    }
}
