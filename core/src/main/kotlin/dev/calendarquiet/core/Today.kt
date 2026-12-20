package dev.calendarquiet.core

// Instances are already ordered by start. Only the next few busy events are useful in Today.
fun List<CalendarEvent>.laterToday(next: CalendarEvent, midnight: Long, selected: Set<Long>? = null) =
    asSequence().takeWhile { it.start < midnight }.filter {
        it.start >= next.start && it != next && it.end > it.start && it.busy && !it.declined && !it.allDay &&
            (selected == null || it.calendarId in selected)
    }.take(3).toList()

/** Saved lengths come first when a compact layout has room for fewer shortcuts. */
fun TimerKind.durationChoices(saved: Int, limit: Int = 4): List<Int> {
    val choices = when (this) {
        TimerKind.FOCUS -> listOf(25, 45, 15, 50)
        TimerKind.LONG_BREAK -> listOf(15, 20, 30, 10)
        else -> listOf(5, 10, 15, 20)
    }
    return (listOf(saved) + choices).distinct().take(limit).sorted()
}

/** Offer two distinct rests. Prefer the configured lengths and fill in a second option if equal. */
fun TimerState.restChoices(): List<Int> = listOf(breakMinutes, longBreakMinutes, 15, 5).distinct().take(2)

/** The leading segment is the chosen or running session. An optional rest follows a focus.
 * This only previews time. It never schedules a second timer or edits a calendar.
 */
data class SessionPlan(val minutes: Int, val rest: Int?, val free: Int?, val isBreak: Boolean = false) {
    val spare: Int? get() = free?.minus(minutes + (rest ?: 0))
    val idleHeading: String? get() = when (free) {
        null -> null
        0 -> "Next event in under a minute"
        else -> "$free min until next event"
    }
    val span: Int get() = maxOf(minutes + (rest ?: 0), free ?: 0)
    fun labels(twoLines: Boolean = false): List<String> {
        val space = if (twoLines) "\n" else " "
        return listOfNotNull(
            "$minutes min${space}${if (isBreak) "rest" else "focus"}", rest?.let { "$it min${space}rest" },
            spare?.let { if (it < 0) "${-it} min${space}over" else "$it min${space}spare" }
        )
    }

    val summary: String get() = labels().joinToString("  ·  ")
}

private const val PLAN_HORIZON = 181 * MINUTE

private fun TimerSuggestions?.nearbyEnd(now: Long) = this?.freeUntil?.takeIf { it - now in 1 until PLAN_HORIZON }

fun TimerSuggestions?.previewFocus(now: Long, minutes: Int, rest: Int?): SessionPlan {
    val free = nearbyEnd(now)?.let { ((it - now) / MINUTE).toInt() }
    return SessionPlan(minutes, rest, free)
}

fun TimerSuggestions?.previewBreak(now: Long, minutes: Int): SessionPlan? =
    nearbyEnd(now)?.let { SessionPlan(minutes, null, ((it - now) / MINUTE).toInt(), isBreak = true) }

/** Next wall-clock change to the whole minutes displayed in a plan or agenda.
 * A paused session has a moving end, so its spare minutes can change between gap updates.
 */
fun TimerSuggestions.nextPlanUpdate(now: Long, timer: Countdown?): Long {
    val end = freeUntil?.takeIf { it > now } ?: return Long.MAX_VALUE
    val gap = end - now
    if (gap >= PLAN_HORIZON) return end - PLAN_HORIZON + 1
    val gapChange = minOf(end, now + gap.mod(MINUTE) + 1)
    val paused = timer?.pausedRemaining ?: return gapChange
    return minOf(gapChange, now + (gap - paused).mod(MINUTE) + 1)
}

/** Keep the scale fixed as focus time elapses. Pausing and adding time eat into the gap. */
fun TimerSuggestions?.activePlan(now: Long, timer: Countdown): SessionPlan? {
    if (!timer.canPause) return null
    val minutes = (timer.durationMillis / MINUTE).toInt().coerceAtLeast(1)
    val end = timer.pausedRemaining?.let { now + it } ?: timer.endsAt
    val free = nearbyEnd(now)
        ?.let { minutes + (it - end).floorDiv(MINUTE).toInt() }
    val isBreak = timer.kind != TimerKind.FOCUS
    if (isBreak && free == null) return null
    return SessionPlan(minutes, timer.plannedBreakMinutes, free, isBreak)
}

/**
 * A one-off option for a nearby gap, in five-minute steps. Leave at least
 * five minutes to prepare. Longer horizons keep the user's normal preset.
 * Call again when the action is pressed, since the free window can shrink.
 */
fun TimerSuggestions.focusFit(now: Long): Int? {
    val end = freeUntil ?: return null
    if (end <= now) return null
    val minutes = (end - now) / MINUTE
    return if (minutes in 10..65) ((minutes.toInt() - 5) / 5) * 5 else null
}

/** Only an upcoming interruption merits a warning. A meeting never edits a timer. */
fun TimerSuggestions.overlap(timer: Countdown?, now: Long): CalendarEvent? {
    if (timer == null || timer.kind != TimerKind.FOCUS || timer.isPaused) return null
    return next?.takeIf { it.start > now && it.start < timer.endsAt }
}
