package com.hayeco.flipspaces.core

/**
 * 1.6.38 (Mike, 28 Nov 2026: "every time i update, it makes me re-enable notifications ... not sure if the update is
 * causing any others to lose access so please check"; his phone, a Galaxy Z Flip 7 on One UI, after Play updates: he
 * turned Notification access on again 2 minutes after the update, and answered Android's "open Pocket XR for these
 * glasses?" question again): what Pocket XR had been given, kept from one start to the next, so an update that takes
 * something away is seen, said in the log, and put back.
 *
 * Only what the user gave before is put back, and only when the app (or the add-on that holds the services) changed
 * version in between: a change with no update in between is the user's own, and is kept.
 */
object UpdateAccess {
    /** What can be lost. [key] is what is saved; never renamed. */
    enum class Access(val key: String, val label: String) {
        /** Notification access for the listener that shows the phone's notifications on the glasses. */
        NOTIFICATION_ACCESS("notes", "Notification access"),

        /** The accessibility service behind the pointer on DeX windows. */
        POINTER("pointer", "the pointer (accessibility)"),

        /** Display over other apps (the cursor and the trackpad's overlays). */
        OVERLAY("overlay", "Display over other apps"),

        /** Android's "always open Pocket XR" for the glasses on USB. */
        USB_DEFAULT("usb", "open Pocket XR when the glasses are plugged in"),
        ;

        companion object {
            fun of(key: String): Access? = entries.firstOrNull { it.key == key }
        }
    }

    /** How a lost access comes back. */
    enum class Way {
        /** Through Shizuku, with no question: nothing sensitive (Display over other apps). */
        SILENT,

        /** One tap on a notification that opens its switch: the Play build, for what Google Play asks users to turn on. */
        ONE_TAP,

        /** Pocket XR cannot put it back before it is needed: said in the log only (Android asks at the plug-in). */
        LOG_ONLY,
    }

    fun way(access: Access, playBuild: Boolean): Way = when (access) {
        Access.OVERLAY -> Way.SILENT
        Access.USB_DEFAULT -> Way.LOG_ONLY
        Access.NOTIFICATION_ACCESS, Access.POINTER -> if (playBuild) Way.ONE_TAP else Way.SILENT
    }

    /** What was on before and is off now, if [versionChanged]; nothing otherwise (the user's own change). */
    fun lost(before: Set<Access>, now: Set<Access>, versionChanged: Boolean): Set<Access> =
        if (versionChanged) before - now else emptySet()

    /**
     * What to keep as given from now on: what is on now, and what was lost to an update and is being put back (so a
     * put back that has not landed by the next start is tried again then, not forgotten).
     */
    fun keep(now: Set<Access>, puttingBack: Set<Access>): Set<Access> = now + puttingBack

    fun encode(set: Set<Access>): String = set.joinToString(",") { it.key }

    fun decode(text: String?): Set<Access> =
        text.orEmpty().split(',').mapNotNull { Access.of(it.trim()) }.toSet()

    /** The log line for a start after an update. */
    fun line(from: String, to: String, before: Set<Access>, now: Set<Access>, lost: Set<Access>): String =
        if (lost.isEmpty()) {
            "access after the update from $from to $to: all kept (${now.joinToString { it.label }.ifEmpty { "none given" }})"
        } else {
            "access after the update from $from to $to: lost ${lost.joinToString { it.label }}; kept " +
                (before - lost).joinToString { it.label }.ifEmpty { "nothing else" }
        }
}
