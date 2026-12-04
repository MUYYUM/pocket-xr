package com.hayeco.flipspaces.core.spatial

/**
 * 1.6.63 (Matas, a Pixel 10 Pro on Android 17 with VITURE Pro 2 glasses, Pocket XR 1.6.59): where a Back goes while an
 * app that protects its video was opened full screen over the Space.
 *
 * Chrome was opened full screen over the Space at 13:50:20, and the Spatial windows button brought the Space back in
 * front of it at 13:50:42. The Space still counted Chrome as over it. At 14:05:35 a Back was sent on to "Chrome, full
 * screen on display 12" as a Back key on the glasses' display, where the Space itself had focus. So it came straight back
 * to the Space as its own Back, was sent on again, and so on: 778 Backs, about 60 a second, until 14:08, while the
 * Space was stopped and started again every 0.7 s.
 *
 * A Back that reaches the Space's own window shows that the app is not in front of it any more, whatever was noted when
 * it opened. That Back is the Space's own, and the app is taken as behind the Space. Only the phone's trackpad Back, which
 * does not come through the Space's window, still goes on to the app.
 */
object ProtectedBack {
    enum class Route {
        /** No protected app over the Space: Back in the Space. */
        SPACE,

        /** A protected app was noted over the Space, but the Back reached the Space's window: the app is behind it. */
        SPACE_APP_BEHIND,

        /** Send it on to the protected app full screen over the Space. */
        TO_APP,
    }

    /** Where a Back goes: [protectedOver] is the app noted over the Space; [reachedSpaceWindow] when the Space's window got it. */
    fun route(protectedOver: String?, reachedSpaceWindow: Boolean): Route = when {
        protectedOver == null -> Route.SPACE
        reachedSpaceWindow -> Route.SPACE_APP_BEHIND
        else -> Route.TO_APP
    }
}
