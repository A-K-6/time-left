package dev.calendarquiet.core

data class DeviceSpan(val deviceId: String, val start: Long, val end: Long)
data class DeviceSpanPlacement(val span: DeviceSpan, val startMinute: Float, val endMinute: Float)

/** Clip supplied spans to elapsed day minutes, independently of appointment lanes and hit targets. */
fun DayTimeline.projectDeviceSpans(spans: List<DeviceSpan>): List<DeviceSpanPlacement> =
    spans.mapNotNull { span ->
        val from = maxOf(start, span.start)
        val until = minOf(end, span.end)
        if (until <= from) return@mapNotNull null
        DeviceSpanPlacement(span, (from - start).toFloat() / MINUTE, (until - start).toFloat() / MINUTE)
    }
