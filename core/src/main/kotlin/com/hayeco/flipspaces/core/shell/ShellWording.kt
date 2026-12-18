package com.hayeco.flipspaces.core.shell

import com.hayeco.flipspaces.core.UiText

/**
 * Unreleased (built-in helper, stage 2): text that names the shell backend says "Pocket XR helper" while the built-in
 * helper is in use, so a user who never installed Shizuku is not told to start it. The app sets [builtIn]; until then
 * (and in core's tests) the Shizuku words stay, exactly as before.
 *
 * A helper string is named like the Shizuku one with [HELPER_SUFFIX] (core_shizuku_not_running_helper).
 */
object ShellWording {
    const val HELPER_SUFFIX = "_helper"

    /** True while the built-in helper is the backend. Set once by the app at start. */
    @Volatile var builtIn: () -> Boolean = { false }

    /** [builtIn], read safely: a failure while the app is starting keeps the Shizuku words. */
    fun helper(): Boolean = runCatching { builtIn() }.getOrDefault(false)

    fun helperKey(key: String): String = key + HELPER_SUFFIX

    /** [UiText.get] for the backend in use: [key] and [english] for Shizuku, the helper's key and [helperEnglish] else. */
    fun get(key: String, english: String, helperEnglish: String, useHelper: Boolean = helper()): String =
        if (useHelper) UiText.get(helperKey(key), helperEnglish) else UiText.get(key, english)

    /** [get], then its %1$s arguments filled in. */
    fun format(key: String, english: String, helperEnglish: String, vararg args: Any?): String =
        String.format(get(key, english, helperEnglish), *args)
}

/** What a failed helper start needs from the user, read from [HelperStartFailure.fixFor]. */
enum class HelperStartFix {
    /** It started (no failure). */
    NONE,

    /** Wireless debugging is off, or the phone is not on Wi-Fi: open Wireless debugging. */
    WIRELESS_DEBUGGING,

    /** Not paired, the pairing was forgotten, or another failure: the helper's setup screen, which shows it in full. */
    SET_UP,
}

/**
 * Unreleased (built-in helper, stage 2): a one-tap "Start helper" (a banner, the trackpad) that fails says what to do
 * next. [problem] is the app's BuiltInShell.problem text ("IllegalStateException: Wireless debugging was not found in
 * 10 s. Is it on, and is the phone on Wi-Fi?"); those sentences are the app's own, in English, never translated.
 */
object HelperStartFailure {
    private val WIRELESS_OFF = listOf(
        "Wireless debugging was not found",
        "ADB connection to port",
        "ConnectException",
    )

    fun fixFor(problem: String?): HelperStartFix = when {
        problem.isNullOrBlank() -> HelperStartFix.NONE
        WIRELESS_OFF.any { problem.contains(it, ignoreCase = true) } -> HelperStartFix.WIRELESS_DEBUGGING
        else -> HelperStartFix.SET_UP
    }
}
