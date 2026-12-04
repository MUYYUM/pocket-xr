package com.hayeco.flipspaces.platform

import android.app.Activity
import android.app.AlertDialog
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import com.hayeco.flipspaces.Log
import com.hayeco.flipspaces.R

/**
 * Unreleased (Crr66, 30 Nov 2026: two "Pocket XR pointer" entries in Accessibility, one on and one greyed out): the
 * Google Play build carries the add-on's services itself ([AddonLink.BUILT_IN]), so someone who moved from the GitHub
 * copy keeps the separate add-on app for nothing. Its pointer shows as a second, greyed out entry (Android's restricted
 * settings for an app installed outside the store). On the phone screen this offers once to remove it: Remove opens the
 * add-on's App info, where Uninstall is one tap (no delete permission needed); Not now never asks again. After Remove it
 * asks again only at the next app start, should the person have backed out of App info.
 */
object OldAddonNotice {
    private const val PREFS = "old_addon_notice"
    private const val DECLINED = "declined"

    private var shownThisRun = false

    /** Whether to ask: the Play build, the old add-on still installed, not declined, not asked yet in this run. */
    internal fun shouldAsk(builtIn: Boolean, addonInstalled: Boolean, declined: Boolean, shownThisRun: Boolean): Boolean =
        builtIn && addonInstalled && !declined && !shownThisRun

    fun offer(activity: Activity) {
        val prefs = activity.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val ask = shouldAsk(AddonLink.BUILT_IN, oldAddonInstalled(activity), prefs.getBoolean(DECLINED, false), shownThisRun)
        if (!ask) return
        shownThisRun = true
        Log.i("FlipSpacesAddon", "the old add-on app is installed beside the Play build; offering to remove it")
        AlertDialog.Builder(activity, android.R.style.Theme_DeviceDefault_Dialog_Alert)
            .setTitle(R.string.home_old_addon_title)
            .setMessage(R.string.home_old_addon_message)
            .setPositiveButton(R.string.home_old_addon_remove) { _, _ -> openAppInfo(activity) }
            .setNegativeButton(R.string.home_old_addon_not_now) { _, _ -> prefs.edit().putBoolean(DECLINED, true).apply() }
            .setCancelable(true)
            .show()
    }

    private fun oldAddonInstalled(context: Context): Boolean =
        runCatching { context.packageManager.getPackageInfo(AddonLink.ADDON_PACKAGE, 0); true }
            .getOrElse { if (it is PackageManager.NameNotFoundException) false else throw it }

    private fun openAppInfo(activity: Activity) {
        val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${AddonLink.ADDON_PACKAGE}"))
        try {
            activity.startActivity(intent)
        } catch (e: ActivityNotFoundException) {
            Log.w("FlipSpacesAddon", "no App info screen for the old add-on: ${e.message}")
        }
    }
}
