package com.hayeco.flipspaces.core.spatial

/**
 * 1.6.45 (Mike's Aura, 1.6.44: Netflix's task #15766, inside DeX's Desk, held only Android's sign-in picker; Android had
 * renamed the task after it when Netflix's own screen in it closed, so nothing on it named Netflix any more, and Home
 * could not close it): the tasks a protected app was seen in are remembered, and stay the app's while they last.
 */
object ProtectedTasks {
    /** The tasks [pkg] is in now, by its activity or by who started them. */
    fun seen(tasks: List<LaunchDisplay.PhoneTask>, pkg: String): Set<Int> =
        tasks.filter { it.isOf(pkg) }.flatMap { it.leafIds }.toSet()

    /** Whether [pkg] is still open: seen now, or in a task remembered for it ([known]) that is still there. */
    fun open(tasks: List<LaunchDisplay.PhoneTask>, pkg: String, known: Set<Int>): Boolean =
        tasks.any { t -> t.isOf(pkg) || t.leafIds.any { it in known } }

    /**
     * Unreleased (a Galaxy S23 Ultra with VITURE Pro glasses and a mouse: Back in an app opened full screen never brought
     * the Space back, and only Show on XR glasses did): since Android 12, Back at an app's first screen moves its task to
     * the back instead of closing it. The task stays on the glasses, so [open] still found it and the Space stayed behind
     * DeX's desktop. True when every task of [pkg] (by name or remembered in [known]) is its own root task and Android
     * says it is hidden. A task inside DeX's Desk (a root holding others) is never judged: the Desk's own visibility says
     * nothing of the app in it. False when the app has no task here (that is [open]'s) or the shell gave no visibility.
     */
    fun behind(tasks: List<LaunchDisplay.PhoneTask>, pkg: String, known: Set<Int>): Boolean {
        val mine = tasks.filter { t -> t.isOf(pkg) || t.leafIds.any { it in known } }
        if (mine.isEmpty()) return false
        return mine.all { it.leafIds == listOf(it.taskId) && it.visible == false }
    }

    /** Whether [pkg] shows on the glasses now: one of its tasks is its own root task and Android says it is shown. */
    fun shown(tasks: List<LaunchDisplay.PhoneTask>, pkg: String, known: Set<Int>): Boolean =
        tasks.any { t -> (t.isOf(pkg) || t.leafIds.any { it in known }) && t.leafIds == listOf(t.taskId) && t.visible == true }

    /** The remembered tasks that are still there, for closing. */
    fun stillThere(tasks: List<LaunchDisplay.PhoneTask>, known: Set<Int>): Set<Int> =
        tasks.flatMap { it.leafIds }.filter { it in known }.toSet()
}
