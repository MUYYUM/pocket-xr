package com.hayeco.flipspaces

import android.app.Activity

/**
 * Unreleased: Google Play's in-app rating sheet exists only in the Play build (src/playtip). A copy from GitHub can't
 * show it, so it carries no Play review library; this keeps the call the same in both ([ReviewMoment] never calls it
 * here).
 */
object ReviewPrompt {
    fun launch(activity: Activity, done: (Boolean) -> Unit) = done(false)
}
