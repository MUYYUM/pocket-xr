package com.hayeco.flipspaces.platform.helper

import android.content.Context
import androidx.annotation.StringRes
import com.hayeco.flipspaces.Log
import com.hayeco.flipspaces.core.shell.HelperStatus
import com.hayeco.flipspaces.platform.ShellAccess

/**
 * Unreleased (built-in helper, stage 2): the one-tap fixes outside the tour and the setup screen (the flat home's
 * banner, the trackpad's note, the Spatial windows screen) when Pocket XR's own helper is the backend, instead of
 * opening Shizuku or its Play page. Both buttons do the next missing step themselves ([HelperSetup]), so "Start helper"
 * after a restart opens Wireless debugging if it is off and starts the helper once it is on.
 */
object HelperFix {
    private const val TAG = "FlipSpaces/ShellHelper"

    /** [shizuku] or [helper] (string resources), for the backend in use. */
    @StringRes
    fun res(@StringRes shizuku: Int, @StringRes helper: Int): Int = if (ShellAccess.builtIn()) helper else shizuku

    /** "Start helper": the next missing step, done in place (no screen opens unless it has to). */
    fun start(context: Context) {
        Log.i(TAG, "one-tap start")
        HelperSetup.go(context, "one-tap start")
    }

    /**
     * "Set up helper": the setup screen, which does the next step as soon as it opens (it can ask for the notification
     * permission the pairing code needs). Running already: just the screen, showing Ready.
     */
    fun openSetup(context: Context) {
        val running = BuiltInShell.helperStatus(context.applicationContext) == HelperStatus.RUNNING
        Log.i(TAG, "one-tap set up (${if (running) "running" else "next step"})")
        HelperSetup.openScreen(context, go = !running)
    }
}
