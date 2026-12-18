package com.hayeco.flipspaces.core

/**
 * Unreleased (Crr66, Discussion #24, on 1.6.79 and again on 1.6.81: "Today PocketXR auto-updated to version 81 and activated
 * itself again ... I would like to control myself if an app is active in background and start it manually if I plugin the
 * glass"). Since 0.4.4 every update started the glasses ready service, and an update also ended Exit ([AfterExit]), so each
 * Google Play auto-update brought back the "Pocket XR is ready" notification on a phone where it had been exited, or never
 * opened since a restart.
 *
 * An update now puts back only what it took away: Android stops the process to replace the app, and the ready service
 * starts again only if it was running then. The service keeps a note of that on disk ([KEY_RUNNING]), written as it goes
 * into the foreground and cleared when it stops (Exit, the switch off). An update ends the process without that stop, so
 * the note stays. A restart ends it the same way, so the note also keeps which boot it was written in: a note from before
 * a restart is not the running service (since 1.6.80 the service waits after a restart until Pocket XR is opened).
 */
object AfterUpdate {
    /** Where the note is kept (the ready service's own preferences). */
    const val PREFS = "glasses_ready"
    const val KEY_RUNNING = "running"
    const val KEY_BOOT_COUNT = "running_boot_count"
    const val KEY_BOOT_TIME = "running_boot_time_ms"

    /** Android's boot count is unknown on this phone (Settings.Global.BOOT_COUNT unreadable). */
    const val UNKNOWN_BOOT_COUNT = -1

    /** How far two estimates of the boot time may differ and still be the same boot (the clock is read twice). */
    const val SAME_BOOT_SLACK_MS = 60_000L

    /**
     * Whether the boot the note was written in ([notedBootCount], [notedBootTimeMs]) is this one. Android's boot count
     * when both are known; otherwise the boot time (wall clock minus time since boot), which a clock change can move, and
     * then the update starts nothing, the safe side.
     */
    fun sameBoot(notedBootCount: Int, nowBootCount: Int, notedBootTimeMs: Long, nowBootTimeMs: Long): Boolean =
        if (notedBootCount != UNKNOWN_BOOT_COUNT && nowBootCount != UNKNOWN_BOOT_COUNT) notedBootCount == nowBootCount
        else notedBootTimeMs > 0 && kotlin.math.abs(nowBootTimeMs - notedBootTimeMs) <= SAME_BOOT_SLACK_MS

    /** Whether an update starts the ready service again: it was running when the update came, in this boot. */
    fun restarts(wasRunning: Boolean, notedBootCount: Int, nowBootCount: Int, notedBootTimeMs: Long, nowBootTimeMs: Long): Boolean =
        wasRunning && sameBoot(notedBootCount, nowBootCount, notedBootTimeMs, nowBootTimeMs)

    /** The log line for an update that starts nothing. */
    const val NOT_RESTARTED_LINE =
        "glasses ready service not started (UPDATE): it wasn't running before the update; it starts when Pocket XR is opened"
}
