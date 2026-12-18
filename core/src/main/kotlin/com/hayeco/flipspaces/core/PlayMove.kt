package com.hayeco.flipspaces.core

/**
 * Unreleased (Mike, 12 Dec 2026: Pocket XR is on Google Play's Production track, and only a copy from Play can be
 * reviewed there): the card in the trackpad's Menu of a copy from GitHub, next to the update row. It replaces 1.6.68's
 * card asking sideload users to join the Play closed test. Open Google Play opens Pocket XR's Play page and ends the card.
 * Not now hides it for 7 days, Don't show again for good. Never in the Play build (BuildConfig.PLAY_BUILD). It is kept
 * under new keys, so a phone that answered the old testers card sees this one once.
 */
object PlayMove {
    const val PLAY_URL = "https://play.google.com/store/apps/details?id=com.hayeco.flipspaces"

    val TITLE: String get() = UiText.get("core_play_move_title", "Pocket XR is on Google Play")
    val BODY: String get() = UiText.get("core_play_move_body", "Get updates through Play and leave a review there. Save your settings first (Help and more, Save settings to a file), uninstall this copy, then restore them in the Play version.")
    val OPEN_PLAY: String get() = UiText.get("core_play_move_open", "Open Google Play")
    val NOT_NOW: String get() = UiText.get("core_play_move_not_now", "Not now")
    val HIDE: String get() = UiText.get("core_play_move_hide", "Don't show again")

    /** How long Not now hides the card. */
    const val SNOOZE_MS = 7L * 24 * 60 * 60 * 1000

    /** What is saved: Not now's end (0 for none), and whether the card is gone for good. */
    data class State(val snoozedUntil: Long = 0L, val done: Boolean = false)

    fun shows(playBuild: Boolean, state: State, nowMs: Long): Boolean = !playBuild && !state.done && nowMs >= state.snoozedUntil

    /** Play's page opened: the card is done. */
    fun opened(state: State): State = state.copy(done = true)

    fun notNow(state: State, nowMs: Long): State = state.copy(snoozedUntil = nowMs + SNOOZE_MS)

    fun hide(state: State): State = state.copy(done = true)
}
