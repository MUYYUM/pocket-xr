package com.hayeco.flipspaces.core.pointer

/**
 * Unreleased (Crr66, 2 Dec 2026, Galaxy S20 on Android 13, the Google Play kind of Pocket XR installed from a GitHub APK
 * file): in Bedienungshilfen the Pocket XR-Zeiger entry was greyed out until he opened App info, the three-dot menu, and
 * Allow restricted settings. Android 13 does that to an app installed from a file, not an app store, whether the pointer
 * is built in (the Play kind) or in the add-on (the GitHub kind). So whether the steps are shown is decided by how the
 * package that holds the pointer service was installed, not by which kind of Pocket XR this is.
 */
object RestrictedSettings {
    /** Android 13, where restricted settings began. */
    const val FIRST_SDK = 33

    /** App stores whose installs Android does not restrict (they install through Android's own installer sessions). */
    val STORES = setOf(
        "com.android.vending", // Google Play
        "com.sec.android.app.samsungapps", // Galaxy Store
    )

    /** adb's installs (and preinstalled apps, which have no installer) are not restricted. */
    private val NOT_A_FILE = setOf("com.android.shell")

    /**
     * Whether Android greys out the pointer's switch until Allow restricted settings: Android 13 or later, and [installer]
     * (the package that installed the pointer's package, from PackageManager's install source) is neither an app store
     * nor adb. Null (no installer known) is taken as not restricted.
     */
    fun applies(sdk: Int, installer: String?): Boolean {
        if (sdk < FIRST_SDK) return false
        if (installer == null || installer in NOT_A_FILE) return false
        return installer !in STORES
    }
}
