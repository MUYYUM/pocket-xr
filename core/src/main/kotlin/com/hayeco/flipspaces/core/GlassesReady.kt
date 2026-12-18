package com.hayeco.flipspaces.core

/**
 * The glasses ready service of 0.4.4: a quiet foreground service that keeps Pocket XR's process
 * awake, so the display added event for the glasses reaches its plug-in watcher. In the 0.4.3
 * retest Android held that event back while Pocket XR was idle in the background (a cached
 * process), so with the pointer service off nothing ran the plug-in check and Android's own
 * home took the glasses.
 *
 * Its type is connectedDevice: it is there for a connected device, the glasses.
 * Android 14 asks for FOREGROUND_SERVICE_CONNECTED_DEVICE plus one of its listed permissions;
 * CHANGE_NETWORK_STATE is the one Pocket XR has a use for (the glasses' USB network).
 *
 * 1.6.80: it no longer starts at boot. Google Play flagged 1.5.2, 1.6.0, 1.6.70 and 1.6.78 for a BOOT_COMPLETED
 * receiver starting a restricted foreground service type (camera, at HandTrackingService.onStartCommand), which
 * Android 15 refuses. Three earlier releases cut one link each and the flag came back. A call graph of the 1.6.79 APK
 * showed why: from the boot receiver this service's plug-in watcher reaches 20+ screens (the Space, the trackpad, the
 * Hands screen and more), and several start hands. Those starts only happen with a screen showing, but the link can't
 * be cut screen by screen. So the ready service now starts after an update, with the app and from a phone screen,
 * and after a restart once Pocket XR is opened (Android's own USB prompt for the glasses opens it too). Unreleased
 * (Crr66): after an update only if it was running when the update came ([AfterUpdate]).
 */
object GlassesReady {
    const val ACTION_MY_PACKAGE_REPLACED = "android.intent.action.MY_PACKAGE_REPLACED"

    val NOTIFICATION_TEXT: String get() = UiText.get("core_glasses_ready_notification", "Pocket XR is ready for your glasses")

    /** Manifest permissions the connectedDevice type needs on Android 14 and 15. */
    val PERMISSIONS = listOf(
        "android.permission.FOREGROUND_SERVICE",
        "android.permission.FOREGROUND_SERVICE_CONNECTED_DEVICE",
        "android.permission.CHANGE_NETWORK_STATE",
    )

    /** The broadcast that starts it, allowed to start a foreground service from the background. Not boot (1.6.80). */
    fun startsOn(action: String?): Boolean = action == ACTION_MY_PACKAGE_REPLACED

    /** Where a start came from, for the FlipSpaces/Mode line. */
    enum class From { UPDATE, APP_START, PHONE_SCREEN }

    /**
     * From the app's start a foreground service may be refused (Android 12 and later refuse one
     * from the background, and a process Shizuku started is in the background); a phone screen
     * in front and an update are always allowed. A refusal is logged, not retried: the next
     * phone screen starts it.
     */
    fun mayBeRefused(from: From): Boolean = from == From.APP_START

    /** `Manifest.permission.POST_NOTIFICATIONS`, asked for at run time from Android 13 (API 33). */
    const val POST_NOTIFICATIONS = "android.permission.POST_NOTIFICATIONS"
    const val NOTIFICATIONS_ASKED_FROM_SDK = 33

    /**
     * 0.4.6: whether the main screen asks for [POST_NOTIFICATIONS]. The 0.4.5 retest found the
     * glasses ready notification never showed on Android 13 and later: nothing asked for the
     * permission (only the hands screen did, for its own service), so Android hid it. The
     * service still runs without it; the notification is how Mike sees that and can stop it.
     *
     * Asked when it is not granted and either never asked before or Android says to explain
     * ([showRationale], true after one denial). After a second denial Android shows nothing
     * more, and neither does this: no prompt on every visit to the main screen.
     */
    fun askForNotifications(sdkInt: Int, granted: Boolean, askedBefore: Boolean, showRationale: Boolean): Boolean =
        sdkInt >= NOTIFICATIONS_ASKED_FROM_SDK && !granted && (!askedBefore || showRationale)
}
