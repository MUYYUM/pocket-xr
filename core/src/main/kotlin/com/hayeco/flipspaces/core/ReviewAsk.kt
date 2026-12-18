package com.hayeco.flipspaces.core

/**
 * Unreleased (Mike, 12 Dec 2026: ask Pocket XR's users for a Google Play review, "in a very smart way"): when the Play
 * build asks for Google Play's own rating sheet (the Play In-App Review API, app/src/playtip ReviewPrompt).
 *
 * Play's rules (developer.android.com/guide/playcore/in-app-review, read 12 Dec 2026): no question before the sheet
 * (no "Enjoying Pocket XR?"), the sheet as Play draws it, and no button that calls it, as Play's own quota may show
 * nothing. So it is asked for once, by Pocket XR itself, at a good moment:
 *
 * - only in the Play build, on a copy Google Play installed (a sideloaded or GitHub copy gets no sheet from Play);
 * - right after a Space closes, on the phone, so it never comes up while the glasses are in use;
 * - only after a good session: the Space open for [GOOD_SESSION_MS] or more with at least one window in it;
 * - not on a first day: Pocket XR installed [SETTLED_MS] or more ago, or [GOOD_SESSIONS_FIRST] good sessions already;
 * - never after a crash that has not been dealt with, never on the Flip's cover screen;
 * - once. A failed request (Play not answering) is tried again after a later good session, at most [MAX_TRIES] times.
 *
 * Play may still show nothing (its quota, about once a month at most); that is Play's call, and the ask is still spent.
 */
object ReviewAsk {
    /** A session long enough to have seen what Pocket XR does. */
    const val GOOD_SESSION_MS = 10L * 60 * 1000

    /** A copy installed this long ago is past its first day of setting up. */
    const val SETTLED_MS = 2L * 24 * 60 * 60 * 1000

    /** Good sessions that count as settled on a copy installed less than [SETTLED_MS] ago. */
    const val GOOD_SESSIONS_FIRST = 2

    /** Requests to Play that may fail before the ask is given up. */
    const val MAX_TRIES = 3

    /** What is kept: good sessions seen, Play's sheet asked for, and requests that failed. */
    data class State(val goodSessions: Int = 0, val asked: Boolean = false, val failures: Int = 0)

    /** One Space session as it closed. */
    data class Session(val openMs: Long, val mostWindows: Int)

    /** Whether [session] was a good one. */
    fun good(session: Session): Boolean = session.openMs >= GOOD_SESSION_MS && session.mostWindows >= 1

    /** [state] after a Space closed with [session]. */
    fun closed(state: State, session: Session): State = if (good(session)) state.copy(goodSessions = state.goodSessions + 1) else state

    /**
     * Whether to ask Play for its sheet now, right after a Space closed with [session] ([state] already counts it).
     * [installedAgoMs]: time since Pocket XR was first installed on this phone.
     */
    fun shouldAsk(
        playBuild: Boolean,
        fromPlay: Boolean,
        state: State,
        session: Session,
        installedAgoMs: Long,
        crashPending: Boolean,
        coverScreen: Boolean,
    ): Boolean = playBuild && fromPlay && !state.asked && state.failures < MAX_TRIES && good(session) &&
        !crashPending && !coverScreen && (installedAgoMs >= SETTLED_MS || state.goodSessions >= GOOD_SESSIONS_FIRST)

    /** Play's sheet was asked for: never again from Pocket XR. */
    fun askedFor(state: State): State = state.copy(asked = true)

    /** Play could not be reached this time; a later good session tries again. */
    fun failed(state: State): State = state.copy(failures = state.failures + 1)

    /** The Menu's "Rate Pocket XR" row (Help and more), in the Play build: it opens Pocket XR's Play page. */
    val RATE_ROW: String get() = UiText.get("core_review_row", "Rate Pocket XR on Google Play")
    val RATE_SUBTITLE: String get() = UiText.get("core_review_row_subtitle", "A few words help other people find it")
}
