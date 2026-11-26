package com.hayeco.flipspaces.core.spatial

/**
 * 1.6.17: the phone's notifications as short cards in the Space, one per notification, newest first. Only rows posted
 * after the Space opened are shown ([sinceMs]), so turning the glasses on does not replay the whole day; a row already
 * shown is never shown twice, and at most [max] cards are up at once.
 *
 * Pure model: the renderer asks [visible] each frame and fades each card with [alpha].
 */
class NoticeCards(
    private val lifeMs: Long = LIFE_MS,
    private val max: Int = MAX,
) {
    /** One notification as a card: the add-on's row and when it was first shown (the Space's uptime). */
    data class Item(
        val key: String,
        val app: String,
        val pkg: String,
        val title: String,
        val text: String,
        val shownMs: Long,
    )

    private val items = ArrayList<Item>(max)
    private val seen = LinkedHashSet<String>()

    /**
     * Adds [rows] posted at or after [sinceMs] that were not shown before, newest first, keeping [max] of them.
     * [nowMs] is the card's start, on the same clock as [visible]'s. Returns how many were added.
     */
    fun feed(rows: List<NoteRow>, sinceMs: Long, nowMs: Long): Int {
        var added = 0
        for (r in rows.sortedBy { it.postedMs }) {
            if (r.postedMs < sinceMs) continue
            if (r.title.isBlank() && r.text.isBlank()) continue
            val id = r.key + "@" + r.postedMs
            if (!seen.add(id)) continue
            items.add(0, Item(r.key, r.app, r.packageName, r.title, r.text, nowMs))
            added++
        }
        // The set only remembers what was shown, so a notification reposted with new text shows again; it is capped so a
        // long session cannot grow it without end.
        while (seen.size > SEEN_MAX) seen.remove(seen.first())
        if (items.size > max) items.subList(max, items.size).clear()
        return added
    }

    /** The cards still up at [nowMs], newest first. */
    fun visible(nowMs: Long): List<Item> = items.filter { it.shownMs + lifeMs > nowMs }

    /** 0 to 1: a card fades in over [FADE_IN_MS] and out over [FADE_OUT_MS] before it goes. */
    fun alpha(item: Item, nowMs: Long): Float {
        val age = nowMs - item.shownMs
        if (age < 0 || age >= lifeMs) return 0f
        val a = if (age < FADE_IN_MS) age / FADE_IN_MS.toFloat() else 1f
        val b = if (age > lifeMs - FADE_OUT_MS) (lifeMs - age) / FADE_OUT_MS.toFloat() else 1f
        return minOf(a, b).coerceIn(0f, 1f)
    }

    /** A new Space: nothing to show and nothing remembered. */
    fun clear() {
        items.clear()
        seen.clear()
    }

    companion object {
        /** Six seconds on the glasses: enough to read a chat line, short enough not to sit in the view. */
        const val LIFE_MS = 6_000L
        const val MAX = 3
        const val FADE_IN_MS = 160L
        const val FADE_OUT_MS = 500L
        private const val SEEN_MAX = 500
    }
}
