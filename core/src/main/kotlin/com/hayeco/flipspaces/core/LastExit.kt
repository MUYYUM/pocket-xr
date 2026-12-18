package com.hayeco.flipspaces.core

/**
 * Unreleased (issue #273, Blackwing's Galaxy S21 Ultra, 5 Dec 2026): Pocket XR stopped twice with nothing in its own log,
 * and each time the display numbers started again from 6 (the glasses had been 42) and Shizuku had stopped, which points
 * to Android's own system restarting under the app. Send logs to Mike could not say so. At each start the main process
 * now logs why its last runs ended (Android's exit records) and whether the phone rebooted, or Android's system restarted
 * without a reboot, since the last run. This is the words and the comparison; the app reads the values.
 */
object LastExit {
    /** What identifies one run of the phone's system: Android's boot count and the system server's own start count. */
    data class System(val bootCount: Int?, val serverStarts: Int?)

    /** How [now] compares with the last run's [before], in words for the log. */
    fun compare(before: System?, now: System): String = when {
        before == null -> "first start seen: boot ${now.bootCount ?: "?"}, system server start ${now.serverStarts ?: "?"}"
        before.bootCount != null && now.bootCount != null && now.bootCount != before.bootCount ->
            "the phone restarted since the last run (boot ${before.bootCount} -> ${now.bootCount})"
        before.serverStarts != null && now.serverStarts != null && now.serverStarts != before.serverStarts ->
            "Android's system restarted without a reboot since the last run (system server start ${before.serverStarts} -> ${now.serverStarts}): every app and Shizuku stopped with it"
        now.serverStarts == null -> "same boot as the last run (${now.bootCount ?: "?"}); the system server's start count is not readable here"
        else -> "same system as the last run (boot ${now.bootCount ?: "?"}, system server start ${now.serverStarts})"
    }

    /** `ApplicationExitInfo.REASON_*` in words. */
    fun reason(code: Int): String = when (code) {
        0 -> "unknown"
        1 -> "exited by itself"
        2 -> "killed by a signal"
        3 -> "low memory"
        4 -> "crashed (Java)"
        5 -> "crashed (native)"
        6 -> "not responding (ANR)"
        7 -> "failed to start"
        8 -> "a permission changed"
        9 -> "too much CPU or memory use"
        10 -> "stopped by the user"
        11 -> "stopped by the user (a profile ended)"
        12 -> "a process it depended on died"
        13 -> "stopped by Android (other)"
        14 -> "frozen too long"
        15 -> "a package state changed"
        16 -> "a package was updated"
        else -> "reason $code"
    }
}
