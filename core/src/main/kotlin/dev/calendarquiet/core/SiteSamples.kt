package dev.calendarquiet.core

import java.time.LocalDate
import java.time.ZonedDateTime
import kotlin.math.abs

/** One foreground window and one opt-in. Never reconstruct an open interval after a restart. */
class SiteSamples(private val save: (LocalDate, String, Long) -> Unit) {
    private class Sample(val host: String, val elapsed: Long, val time: ZonedDateTime)
    private var previous: Sample? = null
    private var pending = 0L

    fun observe(host: String?, elapsed: Long, time: ZonedDateTime) {
        if (host == null || !validSiteHost(host)) return pause()
        val last = previous
        if (last != null) {
            val ms = elapsed - last.elapsed
            val wall = time.toInstant().toEpochMilli() - last.time.toInstant().toEpochMilli()
            // A missing sample, a clock adjustment, or navigation ends the old run
            // at its last verified endpoint. Do not assign the gap to either host.
            if (host != last.host || time.zone != last.time.zone || ms !in 1..4_000L ||
                wall <= 0 || abs(ms - wall) > 100) pause()
            else pending += ms
        }
        val current = Sample(host, elapsed, time)
        previous = current
        if (pending >= 10_000 || last?.time?.toLocalDate() != time.toLocalDate()) flush(current)
    }

    fun pause() {
        val last = previous ?: return
        previous = null
        flush(last)
    }

    private fun flush(end: Sample) {
        val ms = pending
        pending = 0
        if (ms > 0) SiteBridge.split(end.time, ms) { day, part -> save(day, end.host, part) }
    }
}
