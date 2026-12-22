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

internal fun CalendarSource.sameIdentity(other: CalendarSource?) =
    other != null && copy(visible = other.visible, syncEnabled = other.syncEnabled) == other

internal fun CalendarEvent.isUniqueIn(events: List<CalendarEvent>) = events.singleOrNull {
    it.calendarId == calendarId && it.id == id && it.start == start
} == this

/** Explicit selections may keep ordinary reminders when a calendar stops being visible or synced. */
data class CalendarLoss(val removed: Set<Long>, val quietOnly: Set<Long>)

/** UI-only snapshots. Automation always reads the provider directly. */
class UiCalendars(private val provider: DeviceCalendars, private val onRevoked: (CalendarLoss?) -> Unit = {}) {
    private val snapshots = CalendarSnapshots()
    private val reads = Mutex()

    private val editable = MutableStateFlow(emptySet<Long>())
    internal val editableIds = editable.asStateFlow()
    private val lastRevocation = MutableStateFlow(-1L)
    internal val revokedAt = lastRevocation.asStateFlow()
    private val directoryChanges = MutableStateFlow(0L)
    internal val directoryRevision = directoryChanges.asStateFlow()

    fun invalidate() = synchronized(snapshots) {
        snapshots.invalidate()
        editable.value = emptySet()
    }
    internal fun generation() = snapshots.generation()

    // Keep windows scoped to one selection. A previous selection may subsequently lose a source.
    internal fun selectionChanging() = synchronized(snapshots) {
        val sources = snapshots.sources()
        snapshots.invalidate()
        if (sources != null) snapshots.storeSources(generation(), sources)
    }

    // Unlike a routine refresh, confirmed access loss must also discard remembered UI rows.
    // An action on an older snapshot cannot evict a newer one.
    private fun revokeLocked(directory: CalendarDirectory? = null, loss: CalendarLoss? = null) {
        invalidate()
        val token = generation()
        if (directory != null) {
            snapshots.storeSources(token, directory.sources)
            editable.value = directory.editableIds
        }
        onRevoked(loss)
        lastRevocation.value = token
    }

    private fun revokeIfDenied(token: Long) {
        if (!provider.hasPermission()) synchronized(snapshots) {
            if (token == generation()) revokeLocked()
        }
    }

    internal fun isCurrent(token: Long): Boolean {
        revokeIfDenied(token)
        return token == generation()
    }

    // Permission may disappear during a query, including one that throws or returns no cursor.
    private inline fun <T> readCurrent(token: Long, read: () -> T): T {
        val result = try { read() } finally { revokeIfDenied(token) }
        check(token == generation())
        return result
    }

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
    // occurrence and current sources again. Keep authorized drafts on transient failures.
    internal suspend fun verify(original: Occurrence, token: Long, availability: CalendarWindow? = null,
        requireEdit: Boolean = false) =
        withContext(Dispatchers.IO) {
            check(isCurrent(token))
            val before = snapshots.sources().orEmpty()
            val directory = readCurrent(token) { provider.directory() }
            val sources = directory.sources
            val selected = selectCalendarSources(sources, original.selectedIds)
            val byId = sources.groupBy(CalendarSource::id)
            val previous = selectCalendarSources(before, original.selectedIds)
            // A missed change can revoke an advertised shortcut. Only a full refresh grants new ones.
            synchronized(snapshots) {
                check(token == generation() && before == snapshots.sources().orEmpty())
                // The picker sees every identity. Quiet follows defaults even with a narrower Timer selection.
                val removed = mutableSetOf<Long>()
                val quietOnly = mutableSetOf<Long>()
                for (old in before) {
                    val current = byId[old.id]?.singleOrNull()
                    if (!old.sameIdentity(current)) removed.add(old.id)
                    else if (old.includedByDefault && current?.includedByDefault != true) {
                        if (original.selectedIds == null) removed.add(old.id) else quietOnly.add(old.id)
                    }
                }
                if (removed.isNotEmpty() || quietOnly.isNotEmpty()) {
                    val loss = CalendarLoss(removed, quietOnly)
                    if (previous.any { it.id in removed }) {
                        revokeLocked(directory, loss)
                        error("Calendar changed. Refresh and try again.")
                    }
                    // Refresh picker labels without invalidating the valid action in progress.
                    snapshots.storeSources(token, sources)
                    directoryChanges.value++
                    if (before.any { it.includedByDefault && (it.id in removed || it.id in quietOnly) }) onRevoked(loss)
                }
                editable.value = editable.value.intersect(directory.editableIds)
                check(!requireEdit || original.event.calendarId in editable.value)
            }
            check(original.source.sameIdentity(selected.singleOrNull { it.id == original.event.calendarId }))
            val busy = if (availability != null) {
                check(availability.selectedIds == original.selectedIds)
                // Every previous identity survived. Do not silently widen the approved busy window.
                check(selected.size == previous.size)
                readCurrent(token) { provider.events(availability.from, availability.until, original.selectedIds, sources) }
            } else emptyList()
            // Validate a live event against the very same rows that establish its free window.
            // A distant selection or a UTC all-day date may be outside the availability query.
            val event = original.event
            val records = if (availability != null && !event.allDay &&
                event.end > availability.from && event.start < availability.until) busy
            else readCurrent(token) {
                provider.events(event.start - 24 * HOUR, event.start + 24 * HOUR, setOf(original.source.id), sources)
            }
            check(event.isUniqueIn(records))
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
