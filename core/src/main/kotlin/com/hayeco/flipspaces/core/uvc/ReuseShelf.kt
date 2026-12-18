package com.hayeco.flipspaces.core.uvc

/**
 * XREAL Eye test build (MrPopkorn's One, 1 December 2026): decoding the Eye's HEVC made a new Bitmap, pixel array and
 * three plane copies for every frame, about 7 MB a frame, and the app allocated 230 to 390 MB a second with about 2 s
 * of every 10 in garbage collection while hands ran. A few decoded pictures now go round instead: the decoder takes one
 * off this shelf, the detection thread gives it back when done with it.
 *
 * Thread safe. [take] returns a kept item that [fits], or null (the caller makes a new one); [give] keeps an item while
 * fewer than [maxKept] wait and says whether it was kept.
 */
class ReuseShelf<T : Any>(private val maxKept: Int = 4) {
    companion object {
        /**
         * Whether a decoded frame should be turned into a picture: not when the detector has yet to take one this
         * fresh ([heldAgeMs] the age of the one waiting, null when none waits). XREAL Eye test build: the Eye sent
         * about 50 frames a second and each took 37 to 57 ms to turn into a picture on the USB thread, for 7 to 22 a
         * second that hands used.
         */
        fun wantsPicture(heldAgeMs: Long?): Boolean = heldAgeMs == null || heldAgeMs >= FRESH_MS

        /** A waiting picture younger than this is fresh enough: the next frame is decoded but not turned into one. */
        const val FRESH_MS = 50L
    }

    private val kept = ArrayDeque<T>()

    var made = 0L
        private set
    var reused = 0L
        private set

    @Synchronized
    fun take(fits: (T) -> Boolean): T? {
        val it = kept.iterator()
        while (it.hasNext()) {
            val item = it.next()
            if (fits(item)) {
                it.remove()
                reused++
                return item
            }
        }
        made++
        return null
    }

    @Synchronized
    fun give(item: T): Boolean {
        if (kept.size >= maxKept || kept.any { it === item }) return false
        kept.addLast(item)
        return true
    }

    @Synchronized
    fun clear(): List<T> = kept.toList().also { kept.clear() }

    val size: Int @Synchronized get() = kept.size
}
