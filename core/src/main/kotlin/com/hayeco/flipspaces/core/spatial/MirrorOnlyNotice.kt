package com.hayeco.flipspaces.core.spatial

import com.hayeco.flipspaces.core.FailureKind
import com.hayeco.flipspaces.core.HostingAssessor
import com.hayeco.flipspaces.core.LaunchFailure
import com.hayeco.flipspaces.core.UiText

/**
 * 1.6.81 (a Galaxy Z Flip 6, SM-F741U on Android 16 with no DeX, and XBX A01+ glasses, 1.6.80 logs of 10 Dec 2026):
 * the glasses display only mirrored the phone. Android refused the Space for the app and then for the shell through
 * Shizuku ("Permission Denial ... with launchDisplayId=6" from both), so every Open the Space after that did nothing
 * the user could see. Once the shell has been refused too, nothing Pocket XR can try will put the Space on that
 * display, so the next tries skip the starts and say so plainly instead.
 */
object MirrorOnlyNotice {
    /** The shell's start was refused because of the display itself, not for any other reason. */
    fun displayRefused(shellOutput: String): Boolean =
        LaunchFailure.classify("SecurityException", shellOutput).kind == FailureKind.DISPLAY_DENIED

    /** Both the shell's start of the Space and its start of the glasses entry were refused for the display. */
    fun shellRefused(spaceOutput: String, entryOutput: String): Boolean =
        displayRefused(spaceOutput) && displayRefused(entryOutput)

    /**
     * Skip the starts when the shell was already refused on this same display (a replug gets a new display id). Never
     * on a phone with DeX: turning DeX on keeps the display id and makes the next start work.
     */
    fun skip(refusedDisplayId: Int?, displayId: Int, dexInstalled: Boolean): Boolean =
        !dexInstalled && refusedDisplayId != null && refusedDisplayId == displayId

    // Unreleased (built-in helper, stage 2): names the Pocket XR helper, not Shizuku, which is no longer needed.
    val MESSAGE_NO_DEX: String
        get() = UiText.get(
            "core_mirror_only_no_dex",
            "This phone only mirrors its screen to the glasses. Android won't let any app open on them, not even with the Pocket XR helper. Pocket XR needs Samsung DeX or a phone that can extend its screen to the glasses.",
        )

    /** On a phone with DeX the usual advice still holds: turn DeX on. */
    fun message(dexInstalled: Boolean): String = if (dexInstalled) HostingAssessor.MIRROR_MESSAGE else MESSAGE_NO_DEX
}
