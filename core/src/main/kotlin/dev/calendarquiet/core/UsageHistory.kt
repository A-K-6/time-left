package dev.calendarquiet.core

// Intersect existing OS transitions with the requested day. Missing beginnings earn no time.
class UsageHistory(private val from: Long, private val until: Long) {
    private val opened = mutableMapOf<String, Long>()
    private val durations = mutableMapOf<String, Long>()

    fun transition(key: String, time: Long, active: Boolean) {
        if (time > until) return
        if (active) opened.putIfAbsent(key, maxOf(time, from))
        else {
            val start = opened.remove(key) ?: return
            if (time > start) durations[key] = durations.getOrDefault(key, 0) + time - start
        }
    }

    fun closeAll(at: Long) = opened.keys.toList().forEach { transition(it, at, false) }

    /** A missing end event can leave open intervals with no trustworthy cutoff. */
    fun discardOpen() = opened.clear()

    fun totals(): Map<String, Long> {
        closeAll(until)
        return durations.toMap()
    }
}
