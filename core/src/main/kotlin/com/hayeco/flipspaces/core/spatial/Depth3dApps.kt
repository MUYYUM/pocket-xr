package com.hayeco.flipspaces.core.spatial

/**
 * 1.6.17: the apps whose windows get no AI 3D, one package a line. Every app is on at first: some pictures read better
 * flat (a page of text, a spreadsheet, a toolbar full of icons), and the depth estimate only makes them shimmer. Kept
 * per app, set on the AI 3D page for the window in front.
 */
class Depth3dApps(text: String? = null) {
    private val apps = LinkedHashSet<String>()

    init {
        text?.lineSequence()?.map { it.trim() }?.filter { it.isNotEmpty() }?.forEach { apps += it }
    }

    fun isOff(packageName: String): Boolean = packageName in apps

    fun set(packageName: String, off: Boolean) {
        if (off) apps += packageName else apps -= packageName
    }

    fun encode(): String = apps.joinToString("") { "$it\n" }
}
