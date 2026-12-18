package com.hayeco.flipspaces.core.spatial

/**
 * 1.6.78 (a tester on a VITURE neckband, issue #273: a VITURE V1231 on Android 13): every window failed to open, all 96
 * tries, with "SecurityException: packageName must match the calling uid". Below Android 14 the panel service makes a
 * window's display with DisplayManager.createVirtualDisplay, which checks the package it is given against the caller's
 * uid, and the service always gave the shell's package. Shizuku there most likely runs as root (uid 0), which owns no
 * package, so no name could pass (root's createRootTask in the same log worked). The service now names a package of its
 * own uid, and for root says plainly why no window can open instead of trying three times.
 */
object PanelCaller {
    const val ROOT_UID = 0
    const val SHELL_PACKAGE = "com.android.shell"

    /** The start of the service's lastError() when root was refused a window's display ([rootRefused]). */
    const val ROOT_REFUSED = "Shizuku runs as root (uid 0), which Android will not let name a package for a window's display"

    /** Android's own words when the package does not belong to the caller's uid. */
    private const val PACKAGE_MISMATCH = "packageName must match the calling uid"

    /**
     * The package to name for the service's [owned] packages (PackageManager.getPackagesForUid of its own uid): the
     * shell's when it is one of them, or nothing is known; else the uid's first.
     */
    fun packageFor(owned: List<String>?, fallback: String = SHELL_PACKAGE): String = when {
        owned.isNullOrEmpty() -> fallback
        fallback in owned -> fallback
        else -> owned.first()
    }

    /** Whether Android refused [uid] for the package's name ([error]) because the service runs as root. */
    fun rootRefused(uid: Int, error: String?): Boolean = uid == ROOT_UID && error?.contains(PACKAGE_MISMATCH) == true

    /** Whether the service's lastError() is [ROOT_REFUSED]: permanent while Shizuku runs as root, so no retry. */
    fun isRootRefusal(lastError: String?): Boolean = lastError?.contains(ROOT_REFUSED) == true
}
