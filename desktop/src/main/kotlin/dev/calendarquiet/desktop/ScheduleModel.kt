package dev.calendarquiet.desktop

import com.google.gson.Gson
import dev.calendarquiet.core.CalendarEvent
import dev.calendarquiet.core.HOUR
import dev.calendarquiet.core.MINUTE
import dev.calendarquiet.core.TimerState
import java.nio.file.Files
import java.nio.file.Path
import java.time.LocalDate
import java.util.concurrent.ExecutionException
import java.util.concurrent.Executors
import javax.swing.SwingUtilities
import javax.swing.SwingWorker
import javax.swing.Timer

private data class LocalBook(
    val appointments: List<Appointment> = emptyList(),
    val useDevice: Boolean = false,
    val choices: Map<String, Boolean> = emptyMap(),
)

private data class SyncResult(
    val sources: List<CalendarSource>,
    val events: List<Appointment>,
    val file: List<Appointment>,
    val issue: String?,
    val device: DeviceData = DeviceData(),
    val deviceRead: Boolean = true,
    val fileRead: Boolean = true,
    val googleRead: Boolean = true,
    val ranges: List<DateRange> = emptyList(),
)

internal class ScheduleModel(
    directory: Path,
    initialFile: String?,
    private val deviceReader: (List<DateRange>, List<String>) -> DeviceData = ::readDeviceCalendars,
    private val deviceWriter: (Appointment?, Appointment) -> Unit = ::saveDeviceEvent,
    private val watchDevice: (() -> Unit) -> AutoCloseable? = ::watchDeviceCalendars,
    initialGoogle: GoogleCalendar? = null,
    private val setFile: (String?) -> Boolean,
) {
    private val json = Gson()
    private val storage = directory.resolve("calendar.json")
    private val account = directory.resolve("google-account.json")
    private var book = if (Files.notExists(storage)) LocalBook()
        else requireNotNull(json.fromJson(Files.readString(storage), LocalBook::class.java))
    private var google = initialGoogle ?: GoogleLogin.restore(account)?.let { GoogleCalendar(it::token) }
    private var file = initialFile
    private var sync = SyncResult(emptyList(), emptyList(), emptyList(), null)
    private var current = LocalDate.now()
    private var loader: SwingWorker<SyncResult, Unit>? = null
    private var writer: SwingWorker<*, *>? = null
    private val readers = Executors.newFixedThreadPool(4) { task ->
        Thread(task, "calendar-reader").apply { isDaemon = true }
    }
    private val debounce = Timer(180) { refresh() }.apply { isRepeats = false }
    private var lastRefresh = 0L
    private var confirmedReadStart = 0L
    private var refreshPending = false
    private var watcher: AutoCloseable? = null
    @Volatile private var deviceDirty = false
    private val deviceChanges = Timer(300) { refreshVisible(System.currentTimeMillis(), returning = true) }
        .apply { isRepeats = false }
    var checkedAt: Long? = null
        private set
    private val localSource = CalendarSource(LOCAL, "On this device", 0x344EDE, true)
    var onChange: () -> Unit = {}
    var onSaved: (String) -> Unit = {}
    var working = false
        private set
    val loading get() = loader != null
    var awaitingDeviceRead = false
        private set
    // A provider can accept an edit before its response is lost. Wait for its read-back,
    // and let the submitting editor retire that draft even if the next read succeeds.
    private val unconfirmedProviders = mutableSetOf<String>()
    fun unconfirmed(calendar: String) = calendar in unconfirmedProviders
    val usingDevice get() = book.useDevice
    val connected get() = google != null
    val hasFile get() = file != null
    val issue get() = sync.issue
    val hasExternalCalendar get() = usingDevice || connected || hasFile
    val deviceSources get() = sync.device.sources
    val sources get() = buildList {
        add(localSource)
        addAll(sync.device.sources)
        addAll(sync.sources)
        file?.let { add(CalendarSource(FILE, Path.of(it).fileName.toString(), 0x9062CE, false)) }
    }
    private var pendingChoices: Map<String, Boolean>? = null
    val choosing get() = pendingChoices != null
    fun visible(source: CalendarSource) = (pendingChoices ?: book.choices)[source.id] ?: source.selected
    @Volatile var events = emptyList<Appointment>()
        private set
    var timerEvents = emptyList<CalendarEvent>()
        private set
    @Volatile private var confirmedRows: List<CalendarEvent>? = null

    fun focusFor(item: Appointment, timers: TimerState, now: Long): CalendarFocus? {
        val rows = confirmedRows ?: return null
        val readsDevice = usingDevice
        // The native observer invalidates the snapshot before queuing any work for Swing.
        fun current() = (!readsDevice || !deviceDirty) && confirmedRows === rows
        if (timers.active != null || debounce.isRunning || !current()) return null
        val index = events.indexOfFirst { it === item }
        val row = rows.getOrNull(index) ?: return null
        val expires = if (hasExternalCalendar) confirmedReadStart + MINUTE else Long.MAX_VALUE
        if (now < confirmedReadStart || now >= expires) return null
        return CalendarFocus(item, row, rows, timers, now, expires, ::current)
    }

    // Resolve only the exact row from the current snapshot, including repeated titles and occurrences.
    fun appointmentFor(row: CalendarEvent): Appointment? =
        if (timerEvents.any { it === row }) events.getOrNull(row.id.toInt()) else null

    // The timer writer may run after a filter change, edit or provider read. Only
    // consult published immutable rows and volatile state here, never Swing.
    fun canTimeEvent(item: Appointment, now: Long): Boolean {
        if (item.allDay || now !in item.start until item.end) return false
        val snapshot = events
        val confirmed = item.calendar == LOCAL ||
            confirmedRows != null && (!item.calendar.startsWith(SYSTEM) || !deviceDirty)
        return confirmed && item in snapshot && snapshot === events
    }

    // Keep an already delivered alert through a change notification until the read resolves.
    // Failed reads, permission loss and hidden occurrences still remove it.
    fun currentForReminder(item: Appointment, pending: Boolean = false) =
        currentSource(item.calendar, pendingReminder = pending)

    private fun currentSource(calendar: String, pendingReminder: Boolean = false) = when {
        calendar == LOCAL -> true
        unconfirmed(calendar) -> false
        calendar == FILE -> sync.fileRead
        calendar.startsWith(SYSTEM) -> sync.deviceRead && !awaitingDeviceRead && (pendingReminder || !deviceDirty)
        else -> sync.googleRead
    }

    // A copy can leave the provider. Check the source and destination again after any modal review.
    fun canCopy(calendar: String) = calendar == LOCAL || currentSource(calendar) &&
        !loading && !working && !debounce.isRunning && System.currentTimeMillis() - confirmedReadStart in 0 until MINUTE

    // The local book is complete. A distant calendar view and the upcoming agenda can have a gap.
    fun coversConflicts(items: List<Appointment>): Boolean {
        // An unknown calendar list is different from explicitly hiding every calendar.
        if (usingDevice && deviceSources.isEmpty() && (loading || !sync.deviceRead)) return false
        if (connected && sync.sources.isEmpty() && (loading || !sync.googleRead)) return false
        return sources.none { it.id != LOCAL && visible(it) } || items.all { item ->
            sync.ranges.any { item.start >= it.startMillis && item.end <= it.endMillis }
        }
    }

    fun checkedForReminder(at: Long, now: Long) =
        confirmedReadStart in at..now && !deviceChanges.isRunning

    fun start() {
        changed()
        refresh()
    }

    private fun stopWatching() {
        watcher?.close()
        watcher = null
        deviceChanges.stop()
    }

    fun close() {
        confirmedRows = null
        stopWatching()
        debounce.stop()
        loader?.cancel(true)
        writer?.cancel(true)
        readers.shutdownNow()
        onChange = {}
        onSaved = {}
    }

    // Swing's modal event loop can publish a new source list while an editor or its confirmation is open.
    private val sourceListeners = mutableSetOf<(Set<String>) -> Unit>()

    fun watchingSources(listener: (Set<String>) -> Unit, show: () -> Unit) {
        sourceListeners.add(listener)
        try { show() } finally { sourceListeners.remove(listener) }
    }

    private fun changed() {
        confirmedRows = null
        val current = sources
        val visible = current.filter(::visible).map { it.id }.toSet()
        events = (sync.device.events + sync.events + sync.file + book.appointments).filter { it.calendar in visible }
        // Keep the row number in the full, authorized snapshot even when the agenda omits an event.
        val rows = events.mapIndexed { i, item -> item.forTimer(i) }
        val now = System.currentTimeMillis()
        timerEvents = rows.filterIndexed { i, _ ->
            val item = events[i]
            // A local-only calendar need not refresh for weeks.
            item.end > now && (item.calendar == LOCAL || item.start < now + 8 * 24 * HOUR)
        }.sortedBy { it.start }
        if (!loading && !working && !choosing && !awaitingDeviceRead && unconfirmedProviders.isEmpty() && issue == null &&
            !deviceChanges.isRunning && (!hasExternalCalendar || confirmedReadStart > 0)) confirmedRows = rows
        if (sourceListeners.isNotEmpty()) {
            val ids = current.mapTo(mutableSetOf()) { it.id }
            sourceListeners.toList().forEach { it(ids) }
        }
        onChange()
    }

    fun visit(date: LocalDate) {
        current = date
        if (connected || hasFile || usingDevice) {
            val needed = DateRange(date.minusDays(6), date.plusDays(7))
            if (loading || sync.ranges.none { it.contains(needed) }) debounce.restart()
            else debounce.stop()
        }
    }

    fun refreshVisible(now: Long, returning: Boolean) {
        // A write or pending navigation already ends with a fresh read.
        if (!hasExternalCalendar || working || debounce.isRunning) return
        if (!returning && now - lastRefresh in 0 until MINUTE) return
        if (loading) {
            // Periodic ticks must not keep a slow provider in an endless read loop.
            if (returning) refreshPending = true
            return
        }
        refresh()
    }

    fun refresh() {
        if (working) return
        confirmedRows = null
        deviceDirty = false
        refreshPending = false
        deviceChanges.stop()
        lastRefresh = System.currentTimeMillis()
        debounce.stop()
        loader?.cancel(true)
        val client = google
        val path = file
        val device = usingDevice
        val choices = book.choices
        val range = DateRange(current.minusDays(20), current.plusDays(21))
        val today = LocalDate.now()
        val upcoming = DateRange(today, today.plusDays(9))
        val ranges = when {
            range.contains(upcoming) -> listOf(range)
            range.end < today || range.first > upcoming.end -> listOf(upcoming, range)
            else -> listOf(DateRange(minOf(range.first, today), maxOf(range.end, upcoming.end)))
        }
        val previous = sync
        if (client == null && path == null && !device) {
            loader = null
            unconfirmedProviders.clear()
            sync = SyncResult(emptyList(), emptyList(), emptyList(), null)
            checkedAt = null
            changed()
            return
        }
        val task = object : SwingWorker<SyncResult, Unit>() {
            override fun doInBackground(): SyncResult {
                var message: String? = null
                var deviceRead = true
                var fileRead = true
                val imported = if (path == null) emptyList() else try {
                    val source = Path.of(path)
                    require(Files.isRegularFile(source) && Files.size(source) <= 16L * 1024 * 1024)
                    ranges.flatMap { span ->
                        Files.newInputStream(source).buffered().use { fileEvents(it, span.startMillis, span.endMillis) }
                    }.distinctBy { it.id to it.start }
                } catch (_: Exception) {
                    fileRead = false
                    message = "Couldn’t refresh the .ics file. Check its location and access."
                    previous.file
                }
                val local = if (!device) DeviceData() else try {
                    val hidden = choices.filter { (id, show) -> id.startsWith(SYSTEM) && !show }
                        .keys.map { it.removePrefix(SYSTEM) }
                    deviceReader(ranges, hidden)
                } catch (error: Exception) {
                    deviceRead = false
                    message = if (mac) "In System Settings → Privacy & Security → Calendars, allow Time Left full access. Then refresh calendars."
                        else "Check GNOME Online Accounts. On Ubuntu, install evolution-data-server, python3-gi and gir1.2-ecal-2.0, then refresh."
                    // A temporary provider outage must not make the day look free.
                    // Discard protected content if the user withdrew permission.
                    if (error is SecurityException || mac && (error as? HelperExit)?.code == 2) DeviceData()
                    else DeviceData(previous.device.sources.map { it.copy(writable = false) },
                        previous.device.events.map { it.copy(editable = false) })
                }
                if (client == null) return SyncResult(emptyList(), emptyList(), imported, message, local, deviceRead, fileRead)
                return try {
                    val calendars = client.calendars()
                    val requests = calendars.filter { choices[it.id] ?: it.selected }.map { source ->
                        java.util.concurrent.Callable {
                            ranges.flatMap { span -> client.events(source, span) }
                        }
                    }
                    val data = readers.invokeAll(requests).flatMap { it.get() }
                        .distinctBy { Triple(it.calendar, it.id, it.start) }
                    SyncResult(calendars, data, imported, message, local, deviceRead, fileRead)
                } catch (e: Exception) {
                    val problem = (e.cause ?: e) as? CalendarProblem
                    val denied = problem?.accessDenied == true
                    SyncResult(if (denied) emptyList() else previous.sources.map { it.copy(writable = false) },
                        if (denied) emptyList() else previous.events.map { it.copy(editable = false) }, imported,
                        message ?: problem?.message ?: "Google unavailable. Refresh to retry.", local, deviceRead,
                        fileRead, googleRead = false)
                }
            }

            override fun done() {
                if (loader !== this || isCancelled) return
                loader = null
                if (refreshPending) return refresh()
                val result = get()
                sync = if (result.issue == null) result.copy(ranges = ranges) else result
                unconfirmedProviders.removeIf { if (it.startsWith(SYSTEM)) sync.deviceRead else sync.googleRead }
                confirmedReadStart = lastRefresh
                if (sync.deviceRead) awaitingDeviceRead = false
                if (sync.issue == null) checkedAt = System.currentTimeMillis()
                if ((watcher as? CalendarWatch)?.stopped == true) stopWatching()
                if (usingDevice && watcher == null && sync.deviceRead) {
                    watcher = watchDevice {
                        deviceDirty = true
                        SwingUtilities.invokeLater {
                            if (watcher != null && usingDevice && deviceDirty) {
                                deviceChanges.restart()
                                onChange()
                            }
                        }
                    }
                }
                changed()
            }
        }
        loader = task
        onChange()
        task.execute()
    }

    // One edit at a time. Discard in-flight reads so a response cannot roll back a completed save.
    private fun <T> write(work: () -> T, apply: (T) -> Unit, done: (String?) -> Unit, provider: String? = null) {
        if (working) return done("Wait for the previous change to finish.")
        confirmedRows = null
        loader?.cancel(true)
        loader = null
        working = true
        onChange()
        writer = object : SwingWorker<T, Unit>() {
            override fun doInBackground() = work()
            override fun done() {
                if (isCancelled) return
                working = false
                signingIn = false
                writer = null
                val failure = runCatching { apply(get()) }.exceptionOrNull()
                val problem = (failure as? ExecutionException)?.cause as? CalendarProblem
                // The device helper's pre-save denial also revokes reads. A subsequent outage must
                // never republish that snapshot. A Google write rejection says nothing about reads.
                if (provider?.startsWith(SYSTEM) == true && problem?.accessDenied == true) {
                    sync = sync.copy(device = DeviceData(), deviceRead = false,
                        issue = problem.message, ranges = emptyList())
                }
                if (provider != null && failure != null && problem?.writeRejected != true)
                    unconfirmedProviders.add(provider)
                changed()
                done(if (failure == null) null else problem?.message
                    ?: "Change could not be confirmed. Refresh and check before retrying.")
                refresh()
            }
        }.also { it.execute() }
    }

    fun connect(client: Path?, done: (String?) -> Unit) {
        if (working) return
        signingIn = true
        write({ GoogleLogin.connect(client, account) }, {
            google = GoogleCalendar(it::token)
            sync = sync.copy(sources = emptyList(), events = emptyList(), issue = null)
        }, done)
    }

    var signingIn = false
        private set

    fun disconnect(done: (String?) -> Unit) = write({
        val local = book.copy(choices = book.choices.filterKeys { it == LOCAL || it == FILE || it.startsWith(SYSTEM) })
        savePrivate(storage, json.toJson(local))
        Files.deleteIfExists(account)
        local
    }, {
        book = it
        google = null
        sync = sync.copy(sources = emptyList(), events = emptyList(), issue = null)
    }, done)

    fun link(path: String?, done: (String?) -> Unit) {
        write({
            if (path != null) try {
                val input = Path.of(path)
                require(Files.isRegularFile(input) && Files.size(input) <= 16L * 1024 * 1024)
                val now = System.currentTimeMillis()
                Files.newInputStream(input).buffered().use { fileEvents(it, now, now + 7 * 24 * HOUR) }
            } catch (_: Exception) {
                throw CalendarProblem("Choose a readable .ics file up to 16 MB.")
            }
            if (!setFile(path)) throw CalendarProblem("Could not save your calendar choice.")
        }, {
            file = path
            sync = sync.copy(file = emptyList())
        }, done)
    }

    fun useDevice(enabled: Boolean, done: (String?) -> Unit) {
        val next = book.copy(useDevice = enabled, choices = if (enabled) book.choices
            else book.choices.filterKeys { !it.startsWith(SYSTEM) })
        write({ savePrivate(storage, json.toJson(next)) }, {
            book = next
            if (!enabled) {
                awaitingDeviceRead = false
                stopWatching()
            }
            sync = sync.copy(device = DeviceData(), issue = null)
        }, done)
    }

    fun toggle(source: CalendarSource, done: (String?) -> Unit) =
        choose(mapOf(source.id to !visible(source)), done)

    fun showAll(visible: Boolean, done: (String?) -> Unit) =
        choose(sources.associate { it.id to visible }, done)

    // Filter the agenda and grid in this click. Serialize disk writes without
    // locking out the next checkbox or losing choices to a late provider read.
    private fun choose(changes: Map<String, Boolean>, done: (String?) -> Unit) {
        if (working && !choosing) return done("Wait for the previous change to finish.")
        pendingChoices = (pendingChoices ?: book.choices) + changes
        changed()
        if (!working) saveChoices(done)
    }

    private fun saveChoices(done: (String?) -> Unit) {
        val next = book.copy(choices = requireNotNull(pendingChoices))
        write({ savePrivate(storage, json.toJson(next)) }, { book = next }, { error ->
            if (error == null && pendingChoices != book.choices) {
                saveChoices(done)
            } else {
                pendingChoices = null
                changed()
                done(error)
            }
        })
    }

    private val history = ArrayDeque<List<Appointment>>()
    val canUndo get() = history.isNotEmpty() && visible(localSource) && !working

    fun undo(done: (String?) -> Unit) {
        if (!canUndo) return done("No local change to undo.")
        saveAppointments(history.last(), true, done)
    }

    private fun saveAppointments(items: List<Appointment>, undo: Boolean, done: (String?) -> Unit) {
        val updated = book.copy(appointments = items)
        write({ savePrivate(storage, json.toJson(updated)) }, {
            if (undo) history.removeLast() else {
                if (history.size == 20) history.removeFirst()
                history.addLast(book.appointments)
            }
            book = updated
            onSaved(if (undo) "Change undone" else "Saved locally")
        }, done)
    }

    fun editLocal(old: List<Appointment>, next: List<Appointment>, done: (String?) -> Unit) {
        if (!visible(localSource) || (old + next).any { it.calendar != LOCAL || !it.editable ||
                it.etag != null || it.guests || it.recurring })
            return done("Select On this device to edit local events.")
        if (!book.appointments.containsAll(old)) return done("Event changed. Reopen it before saving.")
        val items = (book.appointments - old.toSet()) + next
        if (items.distinctBy { it.id }.size != items.size) return done("An event with this ID already exists.")
        saveAppointments(items, false, done)
    }

    fun edit(old: Appointment?, next: Appointment?, done: (String?) -> Unit) {
        val item = requireNotNull(next ?: old)
        if (unconfirmed(item.calendar)) return done("Refresh and check the previous change before saving.")
        val source = sources.singleOrNull { it.id == item.calendar }
        if (source == null || !source.writable || !visible(source) || old?.editable == false ||
            (old != null && (old.calendar != item.calendar || old.id != item.id))) return done("This event is read-only.")
        if (old != null && old !in events) return done("Event changed. Reopen it before saving.")
        if (old == null && (item.etag != null || item.guests || item.recurring ||
                events.any { it.calendar == item.calendar && it.id == item.id }))
            return done("Create a fresh copy before saving.")
        fun replace(items: List<Appointment>, value: Appointment?) =
            items.filterNot { it.id == item.id && it.calendar == item.calendar } + listOfNotNull(value)
        if (item.calendar.startsWith(SYSTEM)) {
            if (!usingDevice || next == null || old?.guests == true || old?.recurring == true) return done("This event is read-only.")
            if (old != null && (old !in sync.device.events || old.etag.isNullOrBlank()))
                return done("Event changed. Reopen it before saving.")
            // The refresh after a successful write supplies the provider's ID and revision.
            if (awaitingDeviceRead) return done("Wait for the saved event to refresh.")
            write({ deviceWriter(old, next) }, {
                awaitingDeviceRead = true
                onSaved("Saved to Calendar")
            }, done, item.calendar)
        } else if (item.calendar == LOCAL) {
            editLocal(listOfNotNull(old), listOfNotNull(next), done)
        } else {
            val client = google ?: return done("Connect Google first.")
            write({
                if (next != null) client.save(source, old, next)
                else {
                    client.delete(source, requireNotNull(old))
                    null
                }
            }, {
                sync = sync.copy(events = replace(sync.events, it))
                onSaved("Saved to Google")
            }, done, item.calendar)
        }
    }
}
