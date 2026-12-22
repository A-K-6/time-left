package dev.calendarquiet.data

import dev.calendarquiet.core.CalendarEvent
import dev.calendarquiet.core.CalendarSource
import dev.calendarquiet.core.CalendarSnapshots
import dev.calendarquiet.core.CalendarWindow
import dev.calendarquiet.core.HOUR
import dev.calendarquiet.core.selectCalendarSources
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.time.ZoneId

internal data class Occurrence(val event: CalendarEvent, val source: CalendarSource, val selectedIds: Set<Long>?,
    val zone: ZoneId)

internal fun CalendarEvent.isUniqueIn(events: List<CalendarEvent>) = events.singleOrNull {
    it.calendarId == calendarId && it.id == id && it.start == start
} == this

/** UI-only snapshots. Automation always reads the provider directly. */
class UiCalendars(private val provider: DeviceCalendars) {
    private val snapshots = CalendarSnapshots()
    private val reads = Mutex()

    private val editable = MutableStateFlow(emptySet<Long>())
    internal val editableIds = editable.asStateFlow()

    fun invalidate() = synchronized(snapshots) {
        snapshots.invalidate()
        editable.value = emptySet()
    }
    internal fun generation() = snapshots.generation()
    internal fun isCurrent(token: Long) = provider.hasPermission() && token == generation()
    fun peekSources(): List<CalendarSource>? = if (provider.hasPermission()) snapshots.sources() else null
    fun peekEvents(window: CalendarWindow): List<CalendarEvent>? = if (provider.hasPermission()) snapshots.events(window) else null

    suspend fun sources(): List<CalendarSource> = reads.withLock { sourcesLocked() }

    private suspend fun sourcesLocked(): List<CalendarSource> {
        while (true) {
            currentCoroutineContext().ensureActive()
            if (!provider.hasPermission()) { invalidate(); return emptyList() }
            snapshots.sources()?.let { return it }
            val token = snapshots.generation()
            val directory = withContext(Dispatchers.IO) { provider.directory() }
            synchronized(snapshots) {
                if (snapshots.storeSources(token, directory.sources)) {
                    editable.value = directory.editableIds
                    return directory.sources
                }
            }
        }
    }

    suspend fun events(window: CalendarWindow): List<CalendarEvent> = reads.withLock { eventsLocked(window) }

    // Providers can miss a notification. Before a user action, read the exact original
    // occurrence and current sources again without refreshing or replacing the UI snapshot.
    internal suspend fun verify(original: Occurrence, token: Long, availability: CalendarWindow? = null,
        requireEdit: Boolean = false) =
        withContext(Dispatchers.IO) {
            check(isCurrent(token))
            val directory = provider.directory()
            val sources = directory.sources
            // A missed change can revoke an advertised shortcut. Only a full refresh grants new ones.
            synchronized(snapshots) {
                check(token == generation())
                editable.value = editable.value.intersect(directory.editableIds)
                check(!requireEdit || original.event.calendarId in editable.value)
            }
            val selected = selectCalendarSources(sources, original.selectedIds)
            check(selected.singleOrNull { it.id == original.event.calendarId } == original.source)
            val busy = if (availability != null) {
                check(availability.selectedIds == original.selectedIds)
                check(selected.toSet() == selectCalendarSources(snapshots.sources().orEmpty(), original.selectedIds).toSet())
                provider.events(availability.from, availability.until, original.selectedIds, sources)
            } else emptyList()
            // Validate a live event against the very same rows that establish its free window.
            // A distant selection or a UTC all-day date may be outside the availability query.
            val event = original.event
            val records = if (availability != null && !event.allDay &&
                event.end > availability.from && event.start < availability.until) busy
            else provider.events(event.start - 24 * HOUR, event.start + 24 * HOUR, setOf(original.source.id), sources)
            check(event.isUniqueIn(records))
            check(isCurrent(token))
            busy
        }

    private suspend fun eventsLocked(window: CalendarWindow): List<CalendarEvent> {
        while (true) {
            currentCoroutineContext().ensureActive()
            if (!provider.hasPermission()) { invalidate(); return emptyList() }
            snapshots.events(window)?.let { return it }
            val token = snapshots.generation()
            val sources = sourcesLocked()
            val value = withContext(Dispatchers.IO) { provider.events(window.from, window.until, window.selectedIds, sources) }
            if (snapshots.storeEvents(token, window, value)) return value
        }
    }
}
