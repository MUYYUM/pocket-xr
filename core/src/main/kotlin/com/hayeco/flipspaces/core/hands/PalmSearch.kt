package com.hayeco.flipspaces.core.hands

/**
 * 0.5.8: which MediaPipe hand landmarker gets the next frame in two hand mode.
 *
 * MediaPipe runs its palm detector on every frame while fewer than numHands hands are tracked.
 * With "Track two hands" on and one hand in view (most of the time), that is the palm detector
 * plus the landmark model on every frame: Mike's 0.5.6 log had tracking at 15 fps, about 30
 * frames dropped a second. So two landmarkers run: [Use.ONE] follows one hand (palm detector off
 * while it tracks, like one hand mode), [Use.TWO] follows two. While fewer than two hands are
 * tracked, ONE gets the frames and TWO gets one frame in [searchEvery], which looks for the
 * second hand. Once TWO sees two hands it gets every frame (both followed, palm detector off),
 * until it sees fewer than two for [dropAfter] frames in a row.
 */
class PalmSearch(val searchEvery: Int = 4, val dropAfter: Int = 2) {
    enum class Use { ONE, TWO }

    init {
        require(searchEvery >= 1 && dropAfter >= 1) { "Frame counts must be at least 1" }
    }

    /** TWO follows two hands. */
    var both = false
        private set

    private var sinceSearch = 0
    private var fewer = 0

    /** Palm detector frames handed to TWO while fewer than two hands were tracked, for the log. */
    var searches = 0L
        private set

    /** The landmarker for the next frame. */
    fun next(): Use {
        if (both) return Use.TWO
        sinceSearch++
        if (sinceSearch >= searchEvery) {
            sinceSearch = 0
            searches++
            return Use.TWO
        }
        return Use.ONE
    }

    /**
     * handjitter11 (4 December 2026, Mike: "sometimes it doesnt register my pinch when I try to start a swipe scroll
     * even though the blue circle appears full"): whether a result of [used] with [hands] hands goes to the hand
     * recognizers. Ask before [result]. A search frame (TWO while [both] is false) that found fewer than two hands is
     * only a look for the second hand: its hand is found afresh by the palm detector, and in Mike's log it came back
     * 41 to 45 % bigger or smaller than the followed hand, every fourth frame (98 "hand size jumped" skips in two
     * minutes). Each one was a bad frame, and with no press within 250 ms of one, 12 of 22 pinches went unpressed.
     */
    fun feedsHands(used: Use, hands: Int): Boolean = used == Use.ONE || both || hands >= 2

    /** [used]'s result had [hands] hands. True when [both] changed. */
    fun result(used: Use, hands: Int): Boolean {
        val was = both
        if (used == Use.TWO) {
            if (hands >= 2) {
                both = true
                fewer = 0
            } else if (both && ++fewer >= dropAfter) {
                both = false
                fewer = 0
                sinceSearch = 0
            }
        }
        return both != was
    }

    fun reset() {
        both = false
        sinceSearch = 0
        fewer = 0
    }
}
