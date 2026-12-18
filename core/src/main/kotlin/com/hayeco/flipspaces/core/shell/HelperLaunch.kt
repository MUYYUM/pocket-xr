package com.hayeco.flipspaces.core.shell

/**
 * The one shell command Pocket XR runs over Wireless debugging: it starts the helper with app_process from Pocket XR's
 * own APK (as EthernetShell and HeadStreamShell already run), in a session of its own (setsid, or nohup where there is
 * no setsid) so it lives on when the ADB connection closes. Its output goes to [LOG_FILE], which the shell can write
 * and Pocket XR reads back over ADB when the helper does not answer. The command prints [MARKER] and the helper's pid.
 *
 * shellhelper2 (Mike's Flip 7, One UI on Android 16): over libadb's plain "shell:" service the shell exits as soon as it
 * has echoed, adbd then ends the command's process group, and a helper that had not yet reached setsid died with it
 * (an empty log, no process). The same line from a PC's adb shell worked. So the command now waits, up to
 * [WAIT_TENTHS] tenths of a second, for the helper's first log line ([STARTING_LINE], written from Java, so after
 * setsid) before it echoes and exits.
 *
 * The old helper is found by its command line (pgrep -f '^pocketxr_helper'), not by name: app_process names its main
 * thread "main", so a plain pkill by name never matched. The anchor keeps the launching sh -c, whose command line also
 * holds the name, out of it.
 */
object HelperLaunch {
    const val MARKER = "POCKETXR_HELPER_STARTED"
    const val LOG_FILE = "/data/local/tmp/pocketxr-helper.log"

    /** The helper's process name (--nice-name; at most 15 characters, the kernel's limit for a process name). */
    const val PROCESS_NAME = "pocketxr_helper"

    /** The helper's first log line starts with this (HelperMain writes it once its Java code runs). */
    const val STARTING_LINE = "helper starting"

    /** How long the command waits for [STARTING_LINE], in tenths of a second. */
    const val WAIT_TENTHS = 50

    /** Ends any helper still running, matched on its command line from the start (not the shell that launches it). */
    fun killOld(): String = "pkill -f '^$PROCESS_NAME' >/dev/null 2>&1"

    /** Stops a helper an earlier start left running, by its process name. */
    fun stopCommand(): String = "${killOld()}; echo stopped"

    fun command(apkPath: String, mainClass: String, packageName: String, appUid: Int, versionCode: Int): String {
        val run = listOf(
            "app_process",
            "-Djava.class.path=${quote(apkPath)}",
            "/system/bin",
            "--nice-name=$PROCESS_NAME",
            quote(mainClass),
            quote(packageName),
            appUid.toString(),
            versionCode.toString(),
        ).joinToString(" ")
        val io = "</dev/null >${LOG_FILE} 2>&1"
        return "${killOld()}; : >$LOG_FILE; " +
            "if command -v setsid >/dev/null 2>&1; then setsid $run $io & else nohup $run $io & fi; " +
            "pid=\$!; i=0; " +
            "while [ \$i -lt $WAIT_TENTHS ] && ! grep -q '$STARTING_LINE' $LOG_FILE 2>/dev/null; do sleep 0.1; i=\$((i+1)); done; " +
            "echo $MARKER \$pid"
    }

    /** The pid the command printed, or null when it did not print the marker (the shell refused, or no output). */
    fun startedPid(output: String): Int? = output.lineSequence()
        .map { it.trim() }
        .firstOrNull { it.startsWith(MARKER) }
        ?.removePrefix(MARKER)
        ?.trim()
        ?.toIntOrNull()

    /** Single quotes for sh: everything literal, a ' inside closed, escaped and reopened. */
    fun quote(s: String): String = "'" + s.replace("'", "'\\''") + "'"
}
