package com.hayeco.flipspaces.core.shell

/**
 * Unreleased (built-in helper, stage 2): the tour's setup step for Pocket XR's own helper, in place of "install
 * Shizuku". Four steps, each ticked as far as the phone lets Pocket XR see it, and the one to do now lit.
 *
 * Developer options and Wireless debugging are read from Android's global settings. Some phones do not let an app read
 * Wireless debugging's, so either can be unknown (null): an unknown step is never ticked, and it is passed over when a
 * later step is already done (a paired phone has had both on), so the lit step is never one Pocket XR cannot judge.
 */
object HelperTour {
    enum class Step { DEVELOPER_OPTIONS, WIRELESS_DEBUGGING, PAIR, START }

    /**
     * What the phone says now. [developerOptions] and [wirelessDebugging] are null when they could not be read.
     * [notificationsBlocked]: Pocket XR may not show its pairing notification (refused, or switched off), so the box the
     * code is typed into cannot appear.
     */
    data class Facts(
        val developerOptions: Boolean?,
        val wirelessDebugging: Boolean?,
        val status: HelperStatus,
        val notificationsBlocked: Boolean = false,
    )

    enum class Mark { DONE, TO_DO, UNKNOWN }

    fun mark(step: Step, facts: Facts): Mark {
        // A running helper needed every step, whatever the settings say now (Wireless debugging may be off again).
        if (facts.status == HelperStatus.RUNNING) return Mark.DONE
        val paired = facts.status != HelperStatus.NOT_PAIRED
        return when (step) {
            Step.DEVELOPER_OPTIONS -> when (facts.developerOptions) {
                true -> Mark.DONE
                false -> Mark.TO_DO
                // Pairing needed Developer options, and turning them off again is rare.
                null -> if (paired) Mark.DONE else Mark.UNKNOWN
            }
            // Not implied by pairing: Wireless debugging often turns itself off after a restart or on another Wi-Fi.
            Step.WIRELESS_DEBUGGING -> when (facts.wirelessDebugging) {
                true -> if (facts.developerOptions == false) Mark.TO_DO else Mark.DONE
                false -> Mark.TO_DO
                null -> Mark.UNKNOWN
            }
            Step.PAIR -> if (paired) Mark.DONE else Mark.TO_DO
            Step.START -> Mark.TO_DO
        }
    }

    fun done(step: Step, facts: Facts): Boolean = mark(step, facts) == Mark.DONE

    /**
     * The step to do now: the first one known to be undone, or unknown with nothing after it done. Null once the
     * helper runs.
     */
    fun current(facts: Facts): Step? {
        if (facts.status == HelperStatus.RUNNING) return null
        val marks = Step.entries.map { mark(it, facts) }
        return Step.entries.firstOrNull { step ->
            when (marks[step.ordinal]) {
                Mark.DONE -> false
                Mark.TO_DO -> true
                Mark.UNKNOWN -> marks.drop(step.ordinal + 1).none { it == Mark.DONE }
            }
        }
    }

    /** The tour's row is ticked only when the helper runs. */
    fun ready(facts: Facts): Boolean = facts.status == HelperStatus.RUNNING

    /** Start is offered only when there is something to start: paired and not already starting. */
    fun canStart(facts: Facts): Boolean = facts.status == HelperStatus.STOPPED

    /**
     * What the tour's buttons ask for. Unreleased (built-in helper, stage 2): one button, [SET_UP], does the next missing
     * step itself ([HelperNextStep]), so the steps above it are ticks, not buttons. The last two switch backends.
     */
    enum class Action { SET_UP, USE_SHIZUKU, USE_HELPER }
}

/**
 * Unreleased (built-in helper, stage 2): the one "Set up helper" / "Start helper" button. Mike on a Flip 7: the user
 * should not have to find their way through Settings menus. So the button always does the next missing step itself:
 * it opens the exact Settings page needed and, where Pocket XR can watch the setting, carries on by itself once it
 * changes. This is the pure decision; the app does the Android calls (platform/helper HelperSetup).
 */
object HelperNextStep {
    enum class Step {
        /** Developer options are off: About phone, to tap Build number 7 times. */
        DEVELOPER_OPTIONS,

        /**
         * Not paired, and Pocket XR's notifications are blocked: the code is typed into one, so they come first (a
         * Pixel 10 Fold with Developer options already on went straight to Wireless debugging and was never asked for
         * the code, 14 Dec 2026).
         */
        NOTIFICATIONS,

        /** Not paired: listen for the pairing code first, then the Wireless debugging page. */
        PAIR,

        /** Paired but Wireless debugging is off (after a restart): its page, then start once it is on. */
        WIRELESS_DEBUGGING,

        /** Paired, Wireless debugging on or unreadable: start the helper straight away. */
        START,

        /** A start is under way: nothing to do but wait. */
        STARTING,

        /** The helper runs. */
        READY,
    }

    /**
     * Unreleased (a tester on 1.6.92, 15 Dec 2026: "it shows already enabled and then the process stops"; turning
     * Developer options off and on again let setup carry on): some phones show Developer options on while
     * DEVELOPMENT_SETTINGS_ENABLED still reads 0, so setup waited on About phone for a change that never came. USB or
     * Wireless debugging can only be on with Developer options on, so either one counts as on too. [shownOnce]: the
     * user was already sent to About phone for this step once since Pocket XR started and pressed the button again,
     * so a 0 is taken as "Android would not say" (null) and setup goes on to pairing, whose page says what is missing.
     */
    fun developerOptions(flag: Boolean?, usbDebugging: Boolean?, wirelessDebugging: Boolean?, shownOnce: Boolean = false): Boolean? = when {
        flag == true || usbDebugging == true || wirelessDebugging == true -> true
        flag == false && shownOnce -> null
        else -> flag
    }

    /** The step for what the phone says now ([HelperTour.Facts]; a setting is null when Android would not say). */
    fun next(facts: HelperTour.Facts): Step = when {
        facts.status == HelperStatus.RUNNING -> Step.READY
        facts.status == HelperStatus.STARTING -> Step.STARTING
        // Turning Developer options off also turns Wireless debugging off, so even a paired phone starts here again.
        facts.developerOptions == false -> Step.DEVELOPER_OPTIONS
        facts.status == HelperStatus.NOT_PAIRED && facts.notificationsBlocked -> Step.NOTIFICATIONS
        facts.status == HelperStatus.NOT_PAIRED -> Step.PAIR
        facts.wirelessDebugging == false -> Step.WIRELESS_DEBUGGING
        // Unreadable counts as on: the start says so if it is not, and the app then opens the page.
        else -> Step.START
    }

    /** The one-line hint shown (and toasted) as the step's Settings page opens. */
    enum class Hint { TAP_BUILD_NUMBER, ALLOW_NOTIFICATIONS, TURN_ON_WIRELESS_THEN_PAIR, PAIR_WITH_CODE, TURN_ON_WIRELESS, NONE }

    fun hint(step: Step, facts: HelperTour.Facts): Hint = when (step) {
        Step.DEVELOPER_OPTIONS -> Hint.TAP_BUILD_NUMBER
        Step.NOTIFICATIONS -> Hint.ALLOW_NOTIFICATIONS
        // Pairing needs Wireless debugging on first; when it cannot be read, say so too (it does no harm).
        Step.PAIR -> if (facts.wirelessDebugging == true) Hint.PAIR_WITH_CODE else Hint.TURN_ON_WIRELESS_THEN_PAIR
        Step.WIRELESS_DEBUGGING -> Hint.TURN_ON_WIRELESS
        Step.START, Step.STARTING, Step.READY -> Hint.NONE
    }

    /** The global setting the app watches while the user is in Settings, so it can carry on by itself. */
    enum class Watch { DEVELOPER_OPTIONS, WIRELESS_DEBUGGING }

    fun watch(step: Step): Watch? = when (step) {
        Step.DEVELOPER_OPTIONS -> Watch.DEVELOPER_OPTIONS
        Step.WIRELESS_DEBUGGING -> Watch.WIRELESS_DEBUGGING
        // Pairing ends in the notification's reply, not a setting; notifications are read again on return; the rest
        // open nothing.
        Step.NOTIFICATIONS, Step.PAIR, Step.START, Step.STARTING, Step.READY -> null
    }

    /**
     * The button's words: set up before Developer options, allow notifications or pair with code while unpaired (so
     * the button says what it will do), start after. Null while it runs (the screen says Ready instead).
     */
    enum class Button { SET_UP, ALLOW_NOTIFICATIONS, PAIR, START }

    fun button(facts: HelperTour.Facts): Button? = when (facts.status) {
        HelperStatus.RUNNING -> null
        HelperStatus.NOT_PAIRED -> when (next(facts)) {
            Step.NOTIFICATIONS -> Button.ALLOW_NOTIFICATIONS
            Step.PAIR -> Button.PAIR
            else -> Button.SET_UP
        }
        HelperStatus.STOPPED, HelperStatus.STARTING -> Button.START
    }

    /**
     * "Pair again", under the button: pairing by hand when a paired phone no longer accepts Pocket XR (Wireless
     * debugging's paired devices were cleared). Only while it is paired and stopped; unpaired, the button pairs.
     */
    fun canPairAgain(facts: HelperTour.Facts): Boolean = facts.status == HelperStatus.STOPPED

    /** The button is greyed while a start is under way, so it is not started twice. */
    fun enabled(facts: HelperTour.Facts): Boolean = facts.status != HelperStatus.STARTING && facts.status != HelperStatus.RUNNING

    /** The steps (ticks) show only while something is missing. */
    fun showSteps(facts: HelperTour.Facts): Boolean = facts.status != HelperStatus.RUNNING
}
