package com.hayeco.flipspaces.core.spatial

import com.hayeco.flipspaces.core.pointer.HomeEvent
import com.hayeco.flipspaces.core.pointer.PadSignal
import com.hayeco.flipspaces.core.pointer.PointerSignal

/**
 * 1.6.41 (Crr66, Netflix on a Galaxy S20 with a VITURE Luma XR: "still no way to close the netflix window from
 * within the glasses"): while an app that protects its video plays full screen over the Space, a click of the
 * trackpad's Home button closes it and the Space comes back.
 *
 * Home, because on a phone Home leaves the app for the home screen, and the Space is Pocket XR's home screen. Its
 * click otherwise shows the dock, which the Space cannot draw while it is stopped, so nothing is lost. It is on the
 * trackpad's Back and Home bar and the cover screen's buttons, and it works without the pointer add-on. Back still
 * goes to the app, for its own pages; the Home long press still recentres.
 */
object ProtectedClose {
    /** Whether [signal] closes the protected app [over] (null when none is full screen over the Space). */
    fun closes(signal: PointerSignal, over: String?): Boolean =
        over != null && signal is PadSignal.Home && signal.event == HomeEvent.CLICK
}
