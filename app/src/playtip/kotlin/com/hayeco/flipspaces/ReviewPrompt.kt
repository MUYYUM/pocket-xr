package com.hayeco.flipspaces

import android.app.Activity
import com.google.android.play.core.review.ReviewManagerFactory

/**
 * Unreleased (Mike, 12 Dec 2026): Google Play's own rating sheet (the Play In-App Review API), asked for by [ReviewMoment]
 * after a good Space session. Play draws it over the activity, as it is; Play's quota decides whether it shows, and Play
 * never says whether the user rated. [done] is true once Play took the request, false when Play could not be reached.
 * The library talks to the Play Store app on the phone; Pocket XR sends nothing of its own about it.
 */
object ReviewPrompt {
    fun launch(activity: Activity, done: (Boolean) -> Unit) {
        val manager = ReviewManagerFactory.create(activity)
        manager.requestReviewFlow().addOnCompleteListener { request ->
            if (!request.isSuccessful) {
                Log.w("FlipSpaces/Review", "Play's review request failed", request.exception)
                return@addOnCompleteListener done(false)
            }
            if (activity.isFinishing || activity.isDestroyed) return@addOnCompleteListener done(false)
            manager.launchReviewFlow(activity, request.result).addOnCompleteListener { done(true) }
        }
    }
}
