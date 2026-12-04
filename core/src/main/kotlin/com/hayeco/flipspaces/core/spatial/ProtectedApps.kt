package com.hayeco.flipspaces.core.spatial

/**
 * 1.6.16 (Crr66, Netflix): apps that protect their video. Android never lets another app capture protected video, so
 * in a Pocket XR window they play black, and the only place their picture shows is the glasses' own display. These
 * apps open there full screen at once, instead of in a window that would turn black and offer a DeX window later
 * (which started the app again and lost the user's place).
 *
 * The streaming apps known to protect their video ([KNOWN]) open that way from the start; any other app joins once
 * Pocket XR has seen it protect its screen in a window ([remember]). Stored as text, one package a line.
 */
class ProtectedApps(text: String? = null) {
    private val seen = LinkedHashSet<String>()

    init {
        // 1.6.63: browsers saved by older versions are let go of, so they open in a window again.
        text?.lineSequence()?.map { it.trim() }?.filter { it.isNotEmpty() && it !in BROWSERS }?.forEach { seen += it }
    }

    fun isProtected(packageName: String): Boolean = packageName in KNOWN || packageName in seen

    /** Remembers [packageName] as protecting its screen; true when it was new. Never a browser ([BROWSERS]). */
    fun remember(packageName: String): Boolean =
        packageName.isNotEmpty() && packageName !in KNOWN && packageName !in BROWSERS && seen.add(packageName)

    fun encode(): String = seen.joinToString("\n")

    companion object {
        /** Streaming apps that protect their video (and show their phone layout in a narrow window too). */
        val KNOWN: Set<String> = WideViewStore.STARTS_ON

        /**
         * 1.6.63 (Matas, a Pixel 10 Pro on Android 17, Pocket XR 1.6.59): browsers are not remembered. A browser protects
         * only some pages (a private tab, a page with protected video), so one black page made Firefox (FLAG_SECURE) and
         * Chrome (black for 4 s) open full screen on the glasses from then on, every time, where the Pixel's own desktop
         * showed them with its taskbar and title bar. The offer of a full screen window still comes for that one page.
         */
        val BROWSERS: Set<String> = setOf(
            "com.android.chrome", "com.chrome.beta", "com.chrome.dev", "com.chrome.canary",
            "org.mozilla.firefox", "org.mozilla.firefox_beta", "org.mozilla.fenix", "org.mozilla.focus", "org.mozilla.klar",
            "com.microsoft.emmx", "com.brave.browser", "com.opera.browser", "com.opera.gx", "com.opera.mini.native",
            "com.sec.android.app.sbrowser", "com.duckduckgo.mobile.android", "com.vivaldi.browser", "com.kiwibrowser.browser",
            "app.vanadium.browser",
        )
    }
}
