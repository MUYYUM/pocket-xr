package com.hayeco.flipspaces.platform.helper;

import com.hayeco.flipspaces.platform.helper.IShellProcess;

/**
 * Unreleased (built-in shell helper): Pocket XR's own helper, running as the shell user (uid 2000) after Pocket XR
 * started it over Wireless debugging (HelperMain). Only Pocket XR's uid may call it.
 */
interface IShellHelper {
    /** The helper's uid: 2000. */
    int uid() = 1;
    /** The Pocket XR versionCode the helper was started from; another one's calls may not match. */
    int versionCode() = 2;
    /** Starts [command] as the shell user. */
    IShellProcess newProcess(in String[] command) = 3;
    /** The panel host (IPanelHost) in this process, made on first ask and after each releasePanelHost. */
    IBinder panelHost() = 4;
    /** Releases the panel host's displays and drops it (the helper itself keeps running). */
    void releasePanelHost() = 5;
    /** The helper's log lines since the last call, for Pocket XR's log file. */
    String[] takeLogLines() = 6;
    /** Ends the helper process. */
    void exit() = 7;
}
