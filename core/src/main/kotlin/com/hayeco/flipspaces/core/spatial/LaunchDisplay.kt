package com.hayeco.flipspaces.core.spatial

/**
 * 1.1.15 (tester John Davis: "clicking compose email in either outlook or Gmail ... does not allow creating of the emails
 * on the screen. [It] transfers over to the phone to create"): an app in a glasses window that starts a new screen in a
 * task of its own (Gmail's and Outlook's Compose do) can see it land on the phone. Android places a new task on the
 * display of the activity that started it only when the start comes from that activity; a start from the app's service,
 * from a PendingIntent, or through a short "trampoline" activity that finishes at once has no such activity, and then
 * Android uses the display that last had the phone's own focus, which is the phone's screen (the window displays keep a
 * focus of their own). Pocket XR cannot change how the app starts it, so it watches for it instead: a new task of a
 * window's app that turns up on the phone's screen within [WINDOW_MS] of a press in that window is moved back onto the
 * window's display, through the shell (Shizuku), as `am display move-stack` does.
 *
 * 1.6.59 (John Davis again: after Send in Outlook, Outlook took the phone's screen and Pocket XR lost it): an app can send
 * a task that is already in a window back to the phone. A start from its service or a PendingIntent that finds the app's
 * task, which is in the window, makes Android bring that task to the front on the phone's screen, moving it off the
 * window. Two rules let that through before: a task moved once was never moved again, and a task that was on the phone
 * when the watch began (the app opened on the phone, then in a window, which moves it there) stayed "the user's" for
 * good. Now a task moved before goes back again after a newer press in its window (still once per press, so Pocket XR
 * never fights Android without the user pressing), and a task that leaves the phone is forgotten, so if it comes back
 * after a press in its app's window it is that window's.
 *
 * 1.6.62 (John Davis, Galaxy S20 FE on Android 11: joining a Teams meeting from Teams in a window opened the meeting on
 * the phone): two gaps. A meeting's call screen can come many seconds after the press (Join now, then Teams connects
 * before it starts its call screen), past the old 6 s, so [WINDOW_MS] is now 20 s. And the task was matched only by its
 * top activity's package: a call screen that first asks for the microphone or camera (Android 11's "Only this time"
 * asks at every meeting) has Android's permission screen on top, so it was not Teams'. Now a task counts as the
 * window's app when that app started it too ([PhoneTask.isOf]); on Android 11 that comes from its task names.
 */
object LaunchDisplay {
    /** How long after a press in a window a new task of its app on the phone is taken to be that press's. */
    const val WINDOW_MS = 20_000L

    /** How often the phone's tasks are read while that is so. */
    const val CHECK_MS = 400L

    /** The phone's own screen. */
    const val PHONE_DISPLAY = 0

    /**
     * A root task on the phone's screen: its id and the package of its top (else base) activity. 1.6.43: [owner], the
     * packages (comma separated) that started the task and its child tasks, when the shell gave them. Unreleased: [visible],
     * whether Android shows the root task now, null when the shell did not say.
     */
    data class PhoneTask(val taskId: Int, val packageName: String, val owner: String? = null, val children: List<Int> = emptyList(), val visible: Boolean? = null) {
        /**
         * 1.6.45: the tasks that hold activities: the child tasks of a root that holds others (DeX's Desk), else the root
         * itself. A root's list may name the root too; that is the root.
         */
        val leafIds: List<Int> get() = children.filter { it != taskId }.ifEmpty { listOf(taskId) }

        /**
         * 1.6.43 (Mike's Aura, Netflix: it opened Android's sign-in picker, which then filled Netflix's task on its own, and
         * Pocket XR took Netflix for closed and put the Space back over it): the task is [pkg]'s by its activity or by
         * who started it.
         */
        fun isOf(pkg: String): Boolean = packageName == pkg || owner?.split(',')?.contains(pkg) == true
    }

    /** A window showing [packageName] on [displayId], last pressed at [pressedMs] (uptime), or never. */
    data class WindowApp(val displayId: Int, val packageName: String, val pressedMs: Long?)

    /** Move [taskId] ([packageName]) from the phone's screen to [displayId]; [again] when it was moved back before (1.6.59). */
    data class Move(val taskId: Int, val packageName: String, val displayId: Int, val again: Boolean = false)

    /**
     * The shell's line for one phone task ([parse]'s input): "taskId package", then the owners' packages when known, then
     * (1.6.45) its child task ids joined by ";", with "-" for none, then (unreleased) "v" when the task is shown or "h"
     * when it is hidden, if known.
     */
    fun line(taskId: Int, packageName: String, owner: String? = null, children: List<Int> = emptyList(), visible: Boolean? = null): String =
        "$taskId $packageName" + when {
            visible != null -> " ${owner ?: "-"} ${children.joinToString(";").ifEmpty { "-" }} ${if (visible) "v" else "h"}"
            children.isNotEmpty() -> " ${owner ?: "-"} ${children.joinToString(";")}"
            owner != null -> " $owner"
            else -> ""
        }

    /** The shell's lines back into tasks; a line that is not "id package" is left out. */
    fun parse(lines: Array<String>?): List<PhoneTask> = lines.orEmpty().mapNotNull { l ->
        val parts = l.trim().split(' ')
        val id = parts.getOrNull(0)?.toIntOrNull() ?: return@mapNotNull null
        val pkg = parts.getOrNull(1)?.takeIf { it.isNotEmpty() } ?: return@mapNotNull null
        PhoneTask(
            id, pkg,
            parts.getOrNull(2)?.takeIf { it.isNotEmpty() && it != "-" },
            parts.getOrNull(3)?.split(';')?.mapNotNull { it.toIntOrNull() }.orEmpty(),
            when (parts.getOrNull(4)) {
                "v" -> true
                "h" -> false
                else -> null
            },
        )
    }

    /** True while a window was pressed within [WINDOW_MS], the only time the phone's tasks need reading. */
    fun watching(windows: List<WindowApp>, nowMs: Long): Boolean = windows.any { w -> w.pressedMs != null && nowMs - w.pressedMs in 0..WINDOW_MS }

    /**
     * Which tasks on the phone go back to a window. [known] are the task ids already on the phone (they are the user's own
     * phone apps, never moved); [movedAtMs] the ones moved before, with when. A new task goes to the window of its app
     * pressed most recently within [WINDOW_MS] (1.6.62: the app's by its top activity or by who started it); a new task of
     * another app, or of an app whose window was not pressed lately, is the user's and becomes known. 1.6.59: a task moved
     * before goes back again only when that press came after its last move, so a task Android sends straight back, with no
     * new press, is left where Android wants it.
     */
    fun plan(phone: List<PhoneTask>, windows: List<WindowApp>, known: Set<Int>, movedAtMs: Map<Int, Long>, nowMs: Long, ownPackage: String? = null): List<Move> =
        phone.mapNotNull { t ->
            if (t.taskId in known || t.packageName == ownPackage) return@mapNotNull null
            val w = windows
                .filter { t.isOf(it.packageName) && it.pressedMs != null && nowMs - it.pressedMs in 0..WINDOW_MS }
                .maxByOrNull { it.pressedMs!! } ?: return@mapNotNull null
            val movedMs = movedAtMs[t.taskId]
            if (movedMs != null && w.pressedMs!! <= movedMs) return@mapNotNull null
            Move(t.taskId, w.packageName, w.displayId, again = movedMs != null)
        }

    /** The log line for a move and its result ([error] null when Android took it). */
    fun moveLine(m: Move, error: String?): String =
        (if (m.again) "${m.packageName} sent task ${m.taskId} back to the phone's screen after a new press in its window; "
        else "${m.packageName} opened task ${m.taskId} on the phone's screen after a press in its window; ") +
            if (error == null) "moved to the window's display ${m.displayId}" else "could not move it to display ${m.displayId}: $error"
}

/**
 * 1.1.15: [LaunchDisplay]'s memory between reads: the phone's tasks already seen and the ones moved. The first read
 * only learns what is on the phone, so nothing open before a window was pressed is ever taken. 1.6.59: a task that is no
 * longer on the phone is forgotten (it closed, or went to a window), and a moved task never becomes known.
 */
class StrayTaskWatch(private val ownPackage: String? = null) {
    private var known: MutableSet<Int>? = null
    private val movedAtMs = HashMap<Int, Long>()

    /** The moves for this read of the phone's tasks. */
    fun check(phone: List<LaunchDisplay.PhoneTask>, windows: List<LaunchDisplay.WindowApp>, nowMs: Long): List<LaunchDisplay.Move> {
        val k = known ?: return emptyList<LaunchDisplay.Move>().also { known = phone.map { it.taskId }.toHashSet() }
        val ids = phone.map { it.taskId }.toHashSet()
        k.retainAll(ids)
        val moves = LaunchDisplay.plan(phone, windows, k, movedAtMs, nowMs, ownPackage)
        for (m in moves) movedAtMs[m.taskId] = nowMs
        k += ids.filter { it !in movedAtMs }
        return moves
    }

    /** Called when the phone's tasks were seen while no window was pressed lately: they are all the user's. */
    fun learn(phone: List<LaunchDisplay.PhoneTask>) {
        val k = known ?: HashSet<Int>().also { known = it }
        k += phone.map { it.taskId }
    }
}
