package dev.calendarquiet.data

import android.Manifest
import android.content.ContentUris
import android.content.Context
import android.content.pm.PackageManager
import android.provider.CalendarContract
import dev.calendarquiet.core.CalendarEvent
import dev.calendarquiet.core.CalendarSource
import dev.calendarquiet.core.HOUR
import dev.calendarquiet.core.selectCalendarSources

internal data class CalendarDirectory(val sources: List<CalendarSource>, val editableIds: Set<Long>)

class DeviceCalendars(private val context: Context) {
    fun hasPermission() = context.checkSelfPermission(Manifest.permission.READ_CALENDAR) == PackageManager.PERMISSION_GRANTED

    fun calendars(): List<CalendarSource> = directory().sources

    internal fun directory(): CalendarDirectory {
        if (!hasPermission()) return CalendarDirectory(emptyList(), emptySet())
        return measuredRead("TimeLeft.CalendarSources", sourceReads) { readSources() }
    }

    private fun readSources(): CalendarDirectory {
        val columns = arrayOf(CalendarContract.Calendars._ID, CalendarContract.Calendars.CALENDAR_DISPLAY_NAME,
            CalendarContract.Calendars.ACCOUNT_NAME, CalendarContract.Calendars.ACCOUNT_TYPE,
            CalendarContract.Calendars.VISIBLE, CalendarContract.Calendars.SYNC_EVENTS,
            CalendarContract.Calendars.CALENDAR_ACCESS_LEVEL)
        val editable = mutableSetOf<Long>()
        val sources = buildList {
            val result = context.contentResolver.query(CalendarContract.Calendars.CONTENT_URI, columns, null, null,
                "${CalendarContract.Calendars.CALENDAR_DISPLAY_NAME} COLLATE NOCASE ASC")
            checkNotNull(result) { "Calendar sources unavailable. Refresh to try again." }.use { cursor ->
                val access = cursor.getColumnIndex(CalendarContract.Calendars.CALENDAR_ACCESS_LEVEL)
                while (cursor.moveToNext()) {
                    val id = cursor.getLong(0)
                    add(CalendarSource(id, cursor.getString(1).orEmpty(), cursor.getString(2).orEmpty(),
                        cursor.getString(3).orEmpty(), cursor.getInt(4) != 0, cursor.getInt(5) != 0))
                    // Editing an existing occurrence requires an explicit grant. Unknown levels fail closed.
                    if (access >= 0 && !cursor.isNull(access)) when (cursor.getInt(access)) {
                        CalendarContract.Calendars.CAL_ACCESS_EDITOR, CalendarContract.Calendars.CAL_ACCESS_OWNER,
                        CalendarContract.Calendars.CAL_ACCESS_ROOT -> editable += id
                    }
                }
            }
        }
        return CalendarDirectory(sources, editable)
    }

    fun events(now: Long): List<CalendarEvent> = events(now - 24 * HOUR, now + 7 * 24 * HOUR).filterNot { it.declined }

    fun events(from: Long, until: Long, selectedIds: Set<Long>? = null,
        sources: List<CalendarSource>? = null): List<CalendarEvent> {
        if (!hasPermission()) return emptyList()
        val ids = selectCalendarSources(sources ?: calendars(), selectedIds).map { it.id }.toSet()
        if (ids.isEmpty()) return emptyList()
        val builder = CalendarContract.Instances.CONTENT_URI.buildUpon()
        ContentUris.appendId(builder, from)
        ContentUris.appendId(builder, until)
        val columns = arrayOf(CalendarContract.Instances.EVENT_ID, CalendarContract.Instances.CALENDAR_ID,
            CalendarContract.Instances.TITLE, CalendarContract.Instances.DESCRIPTION,
            CalendarContract.Instances.BEGIN, CalendarContract.Instances.END, CalendarContract.Instances.ALL_DAY,
            CalendarContract.Events.SELF_ATTENDEE_STATUS, CalendarContract.Events.AVAILABILITY, CalendarContract.Events.DISPLAY_COLOR)
        // Instances expands recurrence and respects moved/deleted occurrence exceptions.
        return measuredRead("TimeLeft.CalendarEvents", eventReads) { buildList {
            val result = context.contentResolver.query(builder.build(), columns,
                "(${CalendarContract.Events.STATUS} IS NULL OR ${CalendarContract.Events.STATUS} != ?) AND " +
                    "${CalendarContract.Instances.CALENDAR_ID} IN (${ids.joinToString { "?" }})",
                arrayOf(CalendarContract.Events.STATUS_CANCELED.toString(), *ids.map { it.toString() }.toTypedArray()),
                "${CalendarContract.Instances.BEGIN} ASC")
            checkNotNull(result) { "Calendar events unavailable. Refresh to try again." }.use { cursor ->
                while (cursor.moveToNext()) {
                    val calendar = cursor.getLong(1)
                    if (calendar in ids) add(CalendarEvent(cursor.getLong(0), calendar, cursor.getString(2).orEmpty(),
                        cursor.getString(3).orEmpty(), cursor.getLong(4), cursor.getLong(5), cursor.getInt(6) != 0,
                        cursor.getInt(7) == CalendarContract.Attendees.ATTENDEE_STATUS_DECLINED,
                        cursor.isNull(8) || cursor.getInt(8) != CalendarContract.Events.AVAILABILITY_FREE,
                        if (cursor.isNull(9)) null else cursor.getInt(9)))
                }
            }
        } }
    }

    companion object {
        // Aggregate counts only: no calendar/account/event contents are recorded.
        val sourceReads = java.util.concurrent.atomic.AtomicLong()
        val eventReads = java.util.concurrent.atomic.AtomicLong()
        private inline fun <T> measuredRead(name: String, counter: java.util.concurrent.atomic.AtomicLong, block: () -> T): T {
            android.os.Trace.beginSection(name)
            try { counter.incrementAndGet(); return block() } finally { android.os.Trace.endSection() }
        }
    }
}
