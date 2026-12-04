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

    /** The remembered tasks that are still there, for closing. */
    fun stillThere(tasks: List<LaunchDisplay.PhoneTask>, known: Set<Int>): Set<Int> =
        tasks.flatMap { it.leafIds }.filter { it in known }.toSet()
}
