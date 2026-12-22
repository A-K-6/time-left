package dev.calendarquiet.ui

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.pm.PackageManager
import androidx.compose.runtime.*
import androidx.lifecycle.ViewModel
import dev.calendarquiet.core.CalendarSource
import dev.calendarquiet.core.EventFocus
import dev.calendarquiet.core.TimerKind
import dev.calendarquiet.core.selectCalendarSources
import dev.calendarquiet.data.Occurrence
import dev.calendarquiet.quietApp
import kotlinx.coroutines.*
import java.time.ZoneId

/** Only in memory across configuration changes and trips to Timer. Never save event data in a Bundle. */
internal class CalendarActions : ViewModel() {
    var selected by mutableStateOf<Occurrence?>(null)
        private set
    var target by mutableStateOf<CopyTarget?>(null)
        private set
    private var checking by mutableStateOf(false)
    private var inEditor by mutableStateOf(false)
    private var reviewed by mutableStateOf<PlannedSlot?>(null)
    val pending get() = checking || inEditor
    val planned get() = if (pending) null else reviewed
    var error by mutableStateOf<String?>(null)
        private set

    fun select(value: Occurrence?) {
        inEditor = false
        selected = value
        place(null)
    }

    // Only reconcile a successful directory read. An explicit selection can include
    // hidden calendars, but a reused provider ID must never inherit an old draft.
    fun refreshSources(sources: List<CalendarSource>) {
        val original = selected ?: return
        val source = selectCalendarSources(sources, original.selectedIds).singleOrNull { it.id == original.event.calendarId }
        if (source == original.source) return
        if (source == null || original.source.copy(visible = source.visible, syncEnabled = source.syncEnabled) != source) {
            select(null)
        } else selected = original.copy(source = source)
    }

    fun place(value: CopyTarget?) {
        dismissPlan()
        target = value
        error = null
    }

    fun dismissPlan() { reviewed = null }

    fun consumePlan(slot: PlannedSlot, context: Context): Boolean {
        if (planned !== slot) return false
        dismissPlan()
        return slot.zone == ZoneId.systemDefault() && slot.selectedIds == context.quietApp.timers.calendarSelection.value &&
            context.checkSelfPermission(Manifest.permission.READ_CALENDAR) == PackageManager.PERMISSION_GRANTED
    }

    fun back() {
        if (target == null) select(null) else place(null)
    }

    // Keep the initiating control in place and disabled until the editor returns. Otherwise
    // the second tap of a double-tap can land on the empty grid and launch another insert.
    fun editorReturned() {
        if (!inEditor) return
        selected = null
        target = null
        inEditor = false
    }

    enum class Action { FOCUS, COUNTDOWN, EDIT, REVIEW }

    fun perform(scope: CoroutineScope, context: Context, original: Occurrence, draft: CopyTarget?,
        token: Long, timerRevision: Long, action: Action, proposal: EventFocus?, onOpenTimer: () -> Unit) {
        if (pending || selected !== original || target !== draft) return
        val cache = context.quietApp.uiCalendars
        val timers = context.quietApp.timers
        val event = original.event
        fun current() = selected === original && target === draft && original.zone == ZoneId.systemDefault() &&
            original.selectedIds == timers.calendarSelection.value && cache.isCurrent(token)
        checking = true
        error = null
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            try {
                check(current())
                // Focus verifies both the occurrence and availability in one coordinator operation.
                if (action != Action.FOCUS) {
                    cache.verify(original, token, requireEdit = action == Action.EDIT)
                    check(current())
                }
                when (action) {
                    Action.FOCUS -> {
                        withContext(Dispatchers.IO) {
                            timers.startEventFocus(original, checkNotNull(proposal), timerRevision, cache, token, ::current)
                        }
                        onOpenTimer()
                    }
                    Action.REVIEW -> {
                        val span = checkNotNull(draft?.resolve(event, original.zone))
                        context.startActivity(span.reviewIntent(event.title))
                        reviewed = PlannedSlot(span.start, span.allDay, original.zone, original.selectedIds)
                        inEditor = true
                    }
                    Action.EDIT -> {
                        inEditor = context.launchCalendarEditor(originalDay(original), event)
                    }
                    Action.COUNTDOWN -> {
                        withContext(Dispatchers.IO) {
                            timers.startUntil(TimerKind.EVENT, "Calendar countdown", event.end) {
                                current() && timers.state.value.revision == timerRevision &&
                                    !event.declined && !event.allDay && System.currentTimeMillis() in event.start until event.end
                            }
                        }
                        onOpenTimer()
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: ActivityNotFoundException) {
                error = "No calendar editor is available. Enable one and try again."
            } catch (_: Exception) {
                if (selected === original && target === draft)
                    error = "Couldn’t verify this event or timer. Refresh your calendar and try again."
            } finally {
                checking = false
            }
        }
    }

    private fun originalDay(original: Occurrence) =
        java.time.Instant.ofEpochMilli(original.event.start).atZone(original.zone).toLocalDate()
}
