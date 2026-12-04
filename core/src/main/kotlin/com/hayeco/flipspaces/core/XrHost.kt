package com.hayeco.flipspaces.core

/**
 * Unreleased (Woodboah on Reddit, 29 Nov 2026, Pocket XR 1.6.40 on an XREAL Aura puck: "it doesn't detect the glasses
 * and the tutorial keeps prompting me to plug them into my phone"): Pocket XR on an Android XR device itself, such as
 * the Aura's puck. There the system owns the glasses: it draws every app as a window of its own and tracks the head, so
 * Pocket XR's Space, glasses link and tour have nothing to work with (no external display, no glasses on USB). What it
 * can do there is its PC screens, each one a window the system places like any other. The app's icon opens the XR home
 * ([Home.XR_HOME]) instead of the trackpad, and the tour never opens by itself.
 */
object XrHost {
    /** Android XR's spatial API (PackageManager.FEATURE_XR_API_SPATIAL): declared by Android XR devices only. */
    const val FEATURE_SPATIAL = "android.software.xr.api.spatial"

    /** OpenXR on the system (PackageManager.FEATURE_XR_API_OPENXR): also Android XR devices only. */
    const val FEATURE_OPENXR = "android.software.xr.api.openxr"

    enum class Home { XR_HOME, TRACKPAD }

    /** Whether this is an Android XR device, from the system features it declares. */
    fun isAndroidXr(hasFeature: (String) -> Boolean): Boolean = hasFeature(FEATURE_SPATIAL) || hasFeature(FEATURE_OPENXR)

    /** What the app's icon opens: the XR home on Android XR, unless its "Phone layout" was chosen there. */
    fun home(androidXr: Boolean, phoneLayoutChosen: Boolean): Home =
        if (androidXr && !phoneLayoutChosen) Home.XR_HOME else Home.TRACKPAD

    /** Whether the tour may open by itself on the trackpad: never on Android XR, where its glasses steps cannot work. */
    fun tourMayOpenByItself(androidXr: Boolean): Boolean = !androidXr

    /** One PC screen as the XR home lists it. */
    sealed interface Slot {
        /** Paired with a computer: [name] is what it calls itself, else its address. */
        data class Ready(val name: String) : Slot

        /** An address typed but not paired yet. */
        data class Unpaired(val address: String) : Slot

        /** Nothing set up: opening it shows the computers found nearby. */
        data object Empty : Slot
    }

    fun slot(paired: Boolean, pcName: String?, address: String): Slot {
        val a = address.trim()
        val n = pcName?.trim().orEmpty()
        return when {
            paired -> Slot.Ready(n.ifEmpty { a })
            a.isNotEmpty() -> Slot.Unpaired(a)
            else -> Slot.Empty
        }
    }

    /** The PC screens "Open all" opens: every paired one, in order; the first alone when none is paired yet. */
    fun openAll(slots: List<Slot>): List<Int> {
        val ready = slots.indices.filter { slots[it] is Slot.Ready }
        return ready.ifEmpty { if (slots.isEmpty()) emptyList() else listOf(0) }
    }

    /** What tapping a computer found nearby does ([tapComputer]). */
    sealed interface Tap {
        /** A PC screen is already paired with it: open that one. */
        data class Open(val slot: Int) : Tap

        /** None is: set up the first free PC screen with it (it pairs, or connects if the computer knows this device). */
        data class SetUp(val slot: Int) : Tap

        /** Every PC screen is taken by other computers. */
        data object Full : Tap
    }

    /**
     * Mike, 29 Nov 2026, on the puck: the computers found nearby on the XR home itself, not only inside a PC screen's
     * window. [pairedWith]: the PC screens paired with this computer, in order. A PC screen with only an address typed
     * counts as taken, so its setup is not overwritten.
     */
    fun tapComputer(slots: List<Slot>, pairedWith: List<Int>): Tap {
        pairedWith.firstOrNull { it in slots.indices }?.let { return Tap.Open(it) }
        val free = slots.indexOfFirst { it is Slot.Empty }
        return if (free >= 0) Tap.SetUp(free) else Tap.Full
    }

    /**
     * Mike, 29 Nov 2026: unplugging the glasses from the puck left the PC's session running. On a phone the PC screen's
     * window leaves its panel's display and that ends it; on Android XR the window stays on the device's own display
     * (0) and is only paused. There the glasses are a presentation display of their own (display 2, "HDMI Screen"):
     * one of those going, with a PC screen open, ends its session and closes it, as on a phone.
     */
    fun endsOnDisplayRemoved(androidXr: Boolean, removedId: Int, glassesIds: Set<Int>): Boolean =
        androidXr && removedId != 0 && removedId in glassesIds

    /**
     * Mike, 29 Nov 2026: the glasses plugged into the puck fire USB_DEVICE_ATTACHED at Pocket XR (its manifest offers it
     * for XREAL glasses, a phone's plug-in step), which opened the phone screen asking for glasses. On Android XR it
     * opens nothing.
     */
    fun ignoresGlassesUsb(androidXr: Boolean, action: String?): Boolean =
        androidXr && action == "android.hardware.usb.action.USB_DEVICE_ATTACHED"

    /**
     * Mike, 29 Nov 2026: Android XR kills a closed PC screen's process before it can end its session. The PC screens
     * whose session is still open on a computer ([open]) but that have no window now ([live]): their sessions are ended
     * for them.
     */
    fun closedSlots(open: Set<Int>, live: Set<Int>): Set<Int> = open - live
}
