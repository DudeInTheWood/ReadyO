package app.readyo.core.playback.cast

/**
 * Cast messages are limited to 64 KB, so a large library cannot be sent as one queue. The full
 * queue stays here while the device holds a window that grows as playback approaches its end.
 */
internal class CastQueue<T> {
    var items: List<T> = emptyList()
        private set

    private var windowStart = 0
    private var windowEnd = 0

    /** Items to load on the device, and the index to start from within them. */
    fun load(items: List<T>, index: Int): Pair<List<T>, Int> {
        this.items = items.toList()
        val current = index.coerceIn(0, (items.size - 1).coerceAtLeast(0))
        windowStart = (current - BEFORE).coerceAtLeast(0)
        windowEnd = (current + AFTER).coerceAtMost(items.size)
        return this.items.subList(windowStart, windowEnd) to current - windowStart
    }

    /** The next items to append, once the device reports the window it was already sent. */
    fun extend(deviceItemCount: Int, deviceIndex: Int): List<T> {
        if (deviceItemCount != windowEnd - windowStart) return emptyList()
        if (deviceItemCount - deviceIndex > THRESHOLD) return emptyList()
        val next = items.subList(windowEnd, (windowEnd + AFTER).coerceAtMost(items.size))
        windowEnd += next.size
        return next
    }

    fun indexOf(deviceIndex: Int): Int =
        (windowStart + deviceIndex).coerceIn(0, (items.size - 1).coerceAtLeast(0))

    fun clear() {
        items = emptyList()
        windowStart = 0
        windowEnd = 0
    }

    companion object {
        const val BEFORE = 10
        const val AFTER = 30
        const val THRESHOLD = 5
    }
}
