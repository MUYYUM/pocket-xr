package com.hayeco.flipspaces

import android.app.Activity
import android.app.Application
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.Display
import com.hayeco.flipspaces.core.ReviewAsk
import com.hayeco.flipspaces.core.UpdateCheck
import com.hayeco.flipspaces.core.spatial.FoldPosture
import com.hayeco.flipspaces.spatial.SpaceSession
import java.lang.ref.WeakReference

/**
 * Unreleased (Mike, 12 Dec 2026: ask Pocket XR's users for a Google Play review): watches each Space session and, right
 * after a good one closes, asks Google Play for its own rating sheet over the Pocket XR screen on the phone
 * ([ReviewAsk] says when; [ReviewPrompt] asks Play, in the Play build only). Nothing is asked first and nothing is drawn
 * over Play's sheet, as Play's rules say.
 *
 * A Space that closes and opens again within [SETTLE_MS] (a screen recreated on a fold or a display change) is not an
 * end. A good session that ends with no Pocket XR screen on the phone is kept for [DUE_MS], and the sheet comes the next
 * time a Pocket XR screen opens on the phone within that time; after it, the moment has passed.
 */
object ReviewMoment : Application.ActivityLifecycleCallbacks {
    private const val TAG = "FlipSpaces/Review"
    private const val PREFS = "review_ask"
    private const val KEY_GOOD = "goodSessions"
    private const val KEY_ASKED = "asked"
    private const val KEY_FAILURES = "failures"

    /** How long a closed Space must stay closed to count as the end of a session. */
    const val SETTLE_MS = 5_000L

    /** How long a good session's ask waits for a Pocket XR screen on the phone. */
    const val DUE_MS = 10L * 60 * 1000

    private val main = Handler(Looper.getMainLooper())
    private var app: Context? = null
    private var openedAt = 0L
    private var closedAt = 0L
    private var due: Pair<ReviewAsk.Session, Long>? = null
    private var resumed: WeakReference<Activity>? = null
    private var asking = false

    /** From [FlipSpacesApp.onCreate], main process only. The Play build alone watches: no other build can ask. */
    fun start(application: Application) {
        if (!BuildConfig.PLAY_BUILD || app != null) return
        app = application
        application.registerActivityLifecycleCallbacks(this)
        SpaceSession.activeListeners += { active -> main.post { changed(active) } }
        if (SpaceSession.active) changed(true)
    }

    private fun prefs(context: Context) = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private fun state(context: Context): ReviewAsk.State = prefs(context).let {
        ReviewAsk.State(it.getInt(KEY_GOOD, 0), it.getBoolean(KEY_ASKED, false), it.getInt(KEY_FAILURES, 0))
    }

    private fun keep(context: Context, s: ReviewAsk.State) {
        prefs(context).edit().putInt(KEY_GOOD, s.goodSessions).putBoolean(KEY_ASKED, s.asked).putInt(KEY_FAILURES, s.failures).apply()
    }

    private val settle = Runnable { ended() }

    private fun changed(active: Boolean) {
        val now = SystemClock.elapsedRealtime()
        if (active) {
            main.removeCallbacks(settle)
            // A new session; back within SETTLE_MS, the same one goes on.
            if (openedAt == 0L) {
                openedAt = now
                SpaceSession.mostWindows = SpaceSession.windowCount
            }
            closedAt = 0L
        } else if (openedAt != 0L) {
            closedAt = now
            main.removeCallbacks(settle)
            main.postDelayed(settle, SETTLE_MS)
        }
    }

    private fun ended() {
        val context = app ?: return
        if (SpaceSession.active || openedAt == 0L) return
        val session = ReviewAsk.Session(openMs = closedAt - openedAt, mostWindows = SpaceSession.mostWindows)
        openedAt = 0L
        closedAt = 0L
        val before = state(context)
        if (before.asked) return
        val after = ReviewAsk.closed(before, session)
        keep(context, after)
        Log.i(TAG, "Space closed after ${session.openMs / 1000} s with at most ${session.mostWindows} windows: " +
            "${if (ReviewAsk.good(session)) "a good session" else "not counted"} (${after.goodSessions} good so far)")
        if (!ReviewAsk.good(session)) return
        due = session to SystemClock.elapsedRealtime()
        resumed?.get()?.let { tryAsk(it) }
    }

    private fun tryAsk(activity: Activity) {
        val (session, at) = due ?: return
        if (SystemClock.elapsedRealtime() - at > DUE_MS) {
            due = null
            return
        }
        if (asking || activity.isFinishing || activity.isDestroyed || SpaceSession.active) return
        // Not a Pocket XR screen on the glasses: only the phone's screen, where Play's sheet is read and tapped.
        if (activity.display?.displayId != Display.DEFAULT_DISPLAY) return
        val state = state(activity)
        val c = activity.resources.configuration
        val cover = FoldPosture.isCoverSize(c.screenWidthDp.toFloat(), c.screenHeightDp.toFloat())
        val installedAgo = runCatching {
            System.currentTimeMillis() - activity.packageManager.getPackageInfo(activity.packageName, 0).firstInstallTime
        }.getOrDefault(0L)
        val fromPlay = UpdateCheck.fromPlay(UpdateChecker.installer(activity, activity.packageName))
        due = null
        if (!ReviewAsk.shouldAsk(BuildConfig.PLAY_BUILD, fromPlay, state, session, installedAgo, CrashCatcher.pending(activity), cover)) {
            Log.i(TAG, "no review ask: from Play $fromPlay, asked ${state.asked}, failures ${state.failures}, " +
                "good sessions ${state.goodSessions}, installed ${installedAgo / 3_600_000} h ago, cover $cover")
            return
        }
        asking = true
        Log.i(TAG, "asking Google Play for its rating sheet")
        ReviewPrompt.launch(activity) { ok ->
            main.post {
                asking = false
                val now = state(activity)
                keep(activity, if (ok) ReviewAsk.askedFor(now) else ReviewAsk.failed(now))
                Log.i(TAG, if (ok) "Google Play's rating sheet asked for (Play decides whether it shows)" else "Google Play did not answer; a later good session tries again")
            }
        }
    }

    /** The Menu's Rate row: Pocket XR's page in the Play Store app, or on the web without it. */
    fun openPlayPage(context: Context) {
        val pkg = context.packageName
        val store = Intent(Intent.ACTION_VIEW, Uri.parse("market://details?id=$pkg"))
            .setPackage(UpdateCheck.PLAY_INSTALLER).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (runCatching { context.startActivity(store) }.isSuccess) return
        SupportLink.openUrl(context, "https://play.google.com/store/apps/details?id=$pkg")
    }

    override fun onActivityResumed(activity: Activity) {
        resumed = WeakReference(activity)
        // Let the screen settle first (its own notes, the crash offer), then ask if a good session just ended.
        if (due != null) main.postDelayed({ if (resumed?.get() === activity) tryAsk(activity) }, 1_000L)
    }

    override fun onActivityPaused(activity: Activity) {
        if (resumed?.get() === activity) resumed = null
    }

    override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) = Unit
    override fun onActivityStarted(activity: Activity) = Unit
    override fun onActivityStopped(activity: Activity) = Unit
    override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit
    override fun onActivityDestroyed(activity: Activity) = Unit
}
