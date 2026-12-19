package dev.calendarquiet.core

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
