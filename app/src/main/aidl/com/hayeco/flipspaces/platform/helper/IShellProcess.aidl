package com.hayeco.flipspaces.platform.helper;

/**
 * Unreleased (built-in shell helper): a process the helper started as the shell user, for Pocket XR's Process wrapper
 * (RemoteProcess). Each stream can be taken once.
 */
interface IShellProcess {
    ParcelFileDescriptor stdout() = 1;
    ParcelFileDescriptor stderr() = 2;
    ParcelFileDescriptor stdin() = 3;
    /** The exit code, or Integer.MIN_VALUE while it still runs. */
    int exitValue() = 4;
    int waitFor() = 5;
    void destroy() = 6;
}
