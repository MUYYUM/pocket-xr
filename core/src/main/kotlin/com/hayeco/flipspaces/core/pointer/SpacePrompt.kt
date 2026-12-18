package com.hayeco.flipspaces.core.pointer

/**
 * 1.6.75 (a YouTube viewer: "home button says please launch a space, but went thru all the menu, option just can't find
 * it"): what the open phone's trackpad says across its top while no Space is running. The trackpad alone gives a toast
 * at most, and Open the Space was only under Pocket XR Settings, Spatial windows. Now the page itself says what is
 * missing and, when it can, opens it at one tap.
 */
enum class SpacePrompt {
    /** Nothing to say: the Space is up, or this screen has no room or no say over the glasses. */
    NONE,

    /** The glasses are in but the Space is not on them: a line and an Open the Space button. */
    OPEN,

    /** No glasses: a plain line to plug them in. */
    PLUG_IN,
    ;

    companion object {
        /**
         * The prompt for the trackpad's state. [cover]: the Flip's cover screen, which has no room for it (its Menu has
         * the tile). [systemOwnsGlasses]: an Android XR device, whose glasses' display is the system's own and where
         * Pocket XR never opens the Space itself.
         */
        fun of(cover: Boolean, spaceActive: Boolean, glassesConnected: Boolean, systemOwnsGlasses: Boolean = false): SpacePrompt = when {
            cover || spaceActive || systemOwnsGlasses -> NONE
            glassesConnected -> OPEN
            else -> PLUG_IN
        }
    }
}
