package com.hayeco.flipspaces.core.spatial

/**
 * Unreleased (a tester: switch windows with the arrow keys): Ctrl+Alt+Left and
 * Ctrl+Alt+Right ([KeyShortcut.PREVIOUS_WINDOW], [KeyShortcut.NEXT_WINDOW]) give focus to the window on the left or
 * right of the focused one, wrapping round at the ends.
 *
 * The windows go left to right by their angle (yaw, right positive) measured from the focused window, so in a Space
 * that goes all the way round the head the order still runs on round it. Windows at the same angle (stacked) go by id,
 * so each is reached in turn. With no window focused the angle is measured from the gaze: the next window is the
 * nearest one at or right of it, the previous one the nearest at or left of it.
 */
object WindowCycle {
    /** The id of the window [step] (-1 left, +1 right) from [focusedId] among [panels], or null with none. */
    fun pick(panels: List<SpacePanel>, focusedId: Int?, gazeYawDeg: Float, step: Int): Int? {
        if (panels.isEmpty() || step == 0) return null
        val focused = panels.firstOrNull { it.id == focusedId }
        val fromYaw = focused?.yawDeg ?: gazeYawDeg
        val order = panels
            .map { Key(wrapDegrees(it.yawDeg - fromYaw), it.id) }
            .sorted()
        // Where the focused window, or the gaze, sits in that order.
        val here = when {
            focused != null -> Key(0f, focused.id)
            step > 0 -> Key(0f, Int.MIN_VALUE)
            else -> Key(0f, Int.MAX_VALUE)
        }
        return if (step > 0) {
            (order.firstOrNull { it > here } ?: order.first()).id
        } else {
            (order.lastOrNull { it < here } ?: order.last()).id
        }
    }

    /** How far the view turns (degrees, right positive) to bring a window at [windowYawDeg] in front of [gazeYawDeg]. */
    fun turn(windowYawDeg: Float, gazeYawDeg: Float): Float = wrapDegrees(windowYawDeg - gazeYawDeg)

    private data class Key(val offset: Float, val id: Int) : Comparable<Key> {
        override fun compareTo(other: Key): Int = compareValuesBy(this, other, { it.offset }, { it.id })
    }
}
