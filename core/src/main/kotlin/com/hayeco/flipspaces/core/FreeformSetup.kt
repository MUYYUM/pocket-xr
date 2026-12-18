package com.hayeco.flipspaces.core

/** One Settings.Global value that a one-time adb command can set. */
data class GlobalSetting(val key: String, val value: Int, val why: String) {
    val adbCommand: String get() = "adb shell settings put global $key $value"
}

/**
 * The windowing switches as read on the phone. A null setting means the app could not read it
 * (hidden settings can be blocked for normal apps), so it is treated as not set.
 */
data class WindowingEnvironment(
    val sdkInt: Int,
    val hasFreeformFeature: Boolean,
    val enableFreeformSupport: Int?,
    val forceResizableActivities: Int?,
    val forceDesktopModeOnExternalDisplays: Int?,
)

sealed interface FreeformStatus {
    /** Windows on the glasses honour launch bounds. */
    data object Ready : FreeformStatus

    /**
     * Something is off. [freeformOff] is true when freeform itself is off, which means launch
     * bounds are ignored and apps open full screen on the glasses.
     */
    data class NeedsSetup(
        val missing: List<GlobalSetting>,
        val freeformOff: Boolean,
        val uncertain: Boolean,
    ) : FreeformStatus {
        val commands: List<String> get() = FreeformSetup.commandsFor(missing)
    }
}

object FreeformSetup {
    const val ANDROID_15 = 35

    val enableFreeform = GlobalSetting(
        "enable_freeform_support", 1,
        "Turns on freeform windows so apps can open at a set size and position.",
    )
    val forceResizable = GlobalSetting(
        "force_resizable_activities", 1,
        "Lets apps that do not declare themselves resizable open in a window.",
    )
    val desktopOnExternal = GlobalSetting(
        "force_desktop_mode_on_external_displays", 1,
        "Makes the glasses a desktop style display with freeform windows instead of a mirror.",
    )

    fun evaluate(env: WindowingEnvironment): FreeformStatus {
        val freeformOn = env.hasFreeformFeature || env.enableFreeformSupport == 1
        val missing = buildList {
            if (!freeformOn) add(enableFreeform)
            if (env.forceResizableActivities != 1) add(forceResizable)
            if (env.sdkInt >= ANDROID_15 && env.forceDesktopModeOnExternalDisplays != 1) add(desktopOnExternal)
        }
        if (missing.isEmpty()) return FreeformStatus.Ready
        val uncertain = missing.any {
            when (it) {
                enableFreeform -> env.enableFreeformSupport == null
                forceResizable -> env.forceResizableActivities == null
                else -> env.forceDesktopModeOnExternalDisplays == null
            }
        }
        return FreeformStatus.NeedsSetup(missing, freeformOff = !freeformOn, uncertain = uncertain)
    }

    /** Commands to run once from a computer, ending with a reboot so the window manager rereads them. */
    fun commandsFor(settings: List<GlobalSetting>): List<String> =
        if (settings.isEmpty()) emptyList() else settings.map { it.adbCommand } + "adb reboot"

    /** Every setting Pocket XR uses, for the docs and the copy-all button. */
    val all: List<GlobalSetting> = listOf(enableFreeform, forceResizable, desktopOnExternal)

    /**
     * 1.5.4 (a vivo V2562 hides these switches in Developer options): Pocket XR can write them itself through Shizuku,
     * with the same rights as adb. [current] is each key's value as `settings get global` printed it (null when it
     * could not be read); the ones not already on are returned.
     */
    fun toTurnOn(current: Map<String, String?>): List<GlobalSetting> =
        all.filter { current[it.key]?.trim() != it.value.toString() }

    fun getCommand(setting: GlobalSetting): List<String> = listOf("settings", "get", "global", setting.key)

    fun putCommand(setting: GlobalSetting): List<String> =
        listOf("settings", "put", "global", setting.key, setting.value.toString())

    /**
     * 1.6.70 (an XREAL 1S on a Beam Pro, 6 Dec 2026: after "Turn on with Shizuku" and a restart, the Beam Pro's own
     * casting to the glasses and their modes were gone, and stopping Shizuku or restarting did not bring them back):
     * these are global settings, so they stay on through restarts, Shizuku stopping and even Pocket XR's removal. With
     * desktop mode on, the phone's external display hosts a desktop instead of copying the phone, so a maker's own
     * casting has nothing to copy. Pocket XR keeps what each setting was before it turned them on, and can turn them off.
     *
     * [current] as [toTurnOn] takes it; the value each setting had, null when it was unset ("null" from `settings get`).
     */
    fun before(current: Map<String, String?>): Map<String, String?> =
        all.associate { s -> s.key to current[s.key]?.trim()?.takeUnless { it.isEmpty() || it == "null" } }

    /** The record of [before] kept in preferences: one key and value per line, an empty value for unset. */
    fun encodeBefore(before: Map<String, String?>): String = all.joinToString("\n") { "${it.key}\t${before[it.key] ?: ""}" }

    fun decodeBefore(text: String?): Map<String, String?>? {
        if (text.isNullOrBlank()) return null
        val keys = all.map { it.key }.toSet()
        val read = text.lineSequence().mapNotNull { line ->
            val f = line.split('\t')
            if (f.size != 2 || f[0] !in keys) null else f[0] to f[1].trim().ifEmpty { null }
        }.toMap()
        return read.ifEmpty { null }
    }

    /**
     * Turning off: the value each setting goes back to, null meaning unset (the platform default, off). Desktop mode on
     * external displays always goes off, since that is what turning off is for, even if it was on before Pocket XR set
     * it. The other two go back to their value from [before], or unset when there is no record (set by an older Pocket
     * XR, or by hand).
     */
    fun offTargets(before: Map<String, String?>?): Map<String, String?> =
        all.associate { s -> s.key to if (s == desktopOnExternal) null else before?.get(s.key) }

    /** The shell commands that take [current] to [targets]; a setting already there (or off when unset is wanted) is left alone. */
    fun offCommands(current: Map<String, String?>, targets: Map<String, String?>): List<List<String>> =
        all.mapNotNull { s ->
            val now = current[s.key]?.trim()?.takeUnless { it.isEmpty() || it == "null" }
            val want = targets[s.key]
            when {
                now == want -> null
                want == null -> if (now == "0") null else listOf("settings", "delete", "global", s.key)
                else -> listOf("settings", "put", "global", s.key, want)
            }
        }

    /** Is desktop mode on external displays on, as `settings get` or Settings.Global printed it? */
    fun desktopModeOn(value: String?): Boolean = value?.trim() == "1"
}
