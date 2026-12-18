package com.hayeco.flipspaces.core

/**
 * Unreleased (Crr66, test 12 on his S20: "the usual android screen mirroring is not working any more. As soon as I plugin
 * the glass I see a black screen with your pointer (a white circle) in the middle. But PocketXR is not running"). In the
 * Google Play build the pointer service is part of Pocket XR, and Android keeps an accessibility service that is on
 * running, so Pocket XR's process stayed after Exit Pocket XR with no screen and no notification. Its pointer session put
 * the cursor window on each glasses display that came, and a display holding a window of its own shows that instead of
 * the phone's mirror: black, with the ring in the middle (his test 11 log, display 79 at 10:15:39: "Pocket XR cursor"
 * added the moment the glasses came).
 *
 * After Exit, nothing of Pocket XR's goes on the glasses until Pocket XR is opened again, also when Android starts the
 * process again meanwhile (Exit is kept on disk, not only in memory). 1.6.80: a restart no longer ends it, since the ready
 * service no longer starts at boot ([GlassesReady]). Unreleased (Crr66, [AfterUpdate]): an update no longer ends it either.
 */
object AfterExit {
    /** Starts of the glasses ready service that end an Exit: only a Pocket XR screen opened (not an update since Crr66). */
    fun clearedBy(from: GlassesReady.From): Boolean = from == GlassesReady.From.PHONE_SCREEN

    /** Whether the ready service (and with it the plug-in watcher's process) starts, from [from], after Exit or not. */
    fun readyServiceStarts(exited: Boolean, from: GlassesReady.From): Boolean = !exited || clearedBy(from)

    /** Whether the cursor window may go on the glasses. */
    fun cursorWindow(exited: Boolean): Boolean = !exited
}
