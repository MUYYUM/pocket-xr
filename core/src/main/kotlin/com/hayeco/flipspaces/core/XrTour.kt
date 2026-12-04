package com.hayeco.flipspaces.core

/**
 * Mike, 29 Nov 2026: a tour made for Android XR (the Aura's puck), not the phone's glasses tour. It walks through what
 * Pocket XR does there: the computer app to install (Windows, Mac, or Linux and the Steam Deck), finding the computer,
 * the first pairing, and the windows themselves. It opens by itself the first time the XR home opens, and from the
 * home's Tour row at any time. Every step has Back and Next; nothing waits.
 */
object XrTour {
    enum class Step { WELCOME, COMPUTER, FIND, WINDOWS, DONE }

    val STEPS: List<Step> = Step.entries

    /** The computer the screens come from, and the Pocket XR app it needs (each one hosts the phone's PC screens itself). */
    enum class Computer(val url: String) {
        WINDOWS("https://github.com/pocket-xr/pocket-xr-windows/releases/latest"),
        MAC("https://github.com/pocket-xr/pocket-xr-mac/releases/latest"),
        LINUX("https://github.com/pocket-xr/pocket-xr-deck/releases/latest"),
    }

    fun next(step: Step): Step? = STEPS.getOrNull(STEPS.indexOf(step) + 1)

    fun back(step: Step): Step? = STEPS.getOrNull(STEPS.indexOf(step) - 1)

    /** The tour opens by itself once: the first time the XR home opens. */
    fun opensByItself(seen: Boolean): Boolean = !seen

    /**
     * The FIND step's state: [found] computers nearby, [ready] PC screens paired with one. With one paired already the
     * step says it is done; else it lists what it finds, or says it is still looking.
     */
    enum class Find { PAIRED, FOUND, LOOKING }

    fun find(found: Int, ready: Int): Find = when {
        ready > 0 -> Find.PAIRED
        found > 0 -> Find.FOUND
        else -> Find.LOOKING
    }
}
