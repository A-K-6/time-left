package dev.calendarquiet.timer

import android.content.Context
import dev.calendarquiet.core.Countdown
import dev.calendarquiet.core.TimerKind
import dev.calendarquiet.core.TimerState
import dev.calendarquiet.core.FocusProgress
import java.time.LocalDate
import org.json.JSONArray
import org.json.JSONObject

class TimerStore(context: Context) {
    private val prefs = context.getSharedPreferences("timers", Context.MODE_PRIVATE)

    // Missing keys belong to older releases. A present but unreadable value
    // must not become an empty history on the next background refresh.
    fun read(): TimerState {
        try {
            val json = JSONObject(prefs.getString("state", null) ?: return TimerState())
            fun obj(key: String) = if (json.isNull(key)) null else json.getJSONObject(key)
            fun int(key: String, default: Int, range: IntRange) =
                if (!json.has(key)) default else json.getInt(key).also { require(it in range) }
            val history = if (json.has("focusFinishedAt")) json.getJSONArray("focusFinishedAt") else JSONArray()
            val replica = if (json.isNull("replica")) null
                else requireNotNull(dev.calendarquiet.core.Replica.restore(json.getString("replica")))
            val active = obj("active")?.toCountdown()
            val completed = obj("completed")?.toCountdown()
            require(active == null || completed == null)
            return TimerState(active, completed, List(history.length()) { history.getLong(it) },
                int("focusMinutes", 25, 1..180), int("breakMinutes", 5, 1..180),
                int("longBreakMinutes", 15, 1..180), int("longBreakEvery", 4, 1..12),
                int("focusesInCycle", 0, 0..12), json.optLong("revision", 0),
                obj("progress")?.let { readProgress(it) }, replica, replica != null && json.optBoolean("mirrored"))
        } catch (_: Exception) {
            // JSON parser exceptions can contain private text.
            throw java.io.IOException("Could not read the saved timer.")
        }
    }

    fun write(state: TimerState) {
        val json = JSONObject().put("focusMinutes", state.focusMinutes).put("breakMinutes", state.breakMinutes)
            .put("focusFinishedAt", JSONArray(state.focusFinishedAt))
            .put("longBreakMinutes", state.longBreakMinutes).put("longBreakEvery", state.longBreakEvery)
            .put("focusesInCycle", state.focusesInCycle).put("revision", state.revision)
        state.replica?.let { json.put("replica", it.encode()) }
        json.put("mirrored", state.mirrored)
        state.progress?.let { progress ->
            val days = JSONObject()
            progress.days.toSortedMap().forEach { (day, count) -> days.put(day.toString(), count) }
            json.put("progress", JSONObject().put("trackedFrom", progress.trackedFrom.toString())
                .put("dailyGoal", progress.dailyGoal).put("days", days))
        }
        state.active?.let { json.put("active", it.toJson()) }
        state.completed?.let { json.put("completed", it.toJson()) }
        check(prefs.edit().putString("state", json.toString()).commit()) { "Could not save your timer." }
    }

    fun calendarIds(): Set<Long>? = prefs.getStringSet("calendar_ids", null)?.map { it.toLong() }?.toSet()
    fun selectCalendars(ids: Set<Long>?) {
        check(prefs.edit().putStringSet("calendar_ids", ids?.map { it.toString() }?.toSet()).commit()) {
            "Could not save calendar selection."
        }
    }

    private fun readProgress(json: JSONObject): FocusProgress {
        val raw = json.getJSONObject("days")
        val days = buildMap {
            raw.keys().forEach { key -> put(LocalDate.parse(key), raw.getInt(key)) }
        }
        val since = if (json.has("trackedFrom")) LocalDate.parse(json.getString("trackedFrom"))
            else days.keys.minOrNull() ?: LocalDate.now()
        return FocusProgress(since, days, if (json.has("dailyGoal")) json.getInt("dailyGoal") else 4)
    }

    private fun Countdown.toJson() = JSONObject().put("id", id).put("kind", kind.name).put("title", title)
        .put("plannedBreak", plannedBreakMinutes)
        .put("startedAt", startedAt).put("endsAt", endsAt).put("elapsedDeadline", elapsedDeadline).put("bootCount", bootCount).put("pausedRemaining", pausedRemaining)

    private fun JSONObject.toCountdown() = Countdown(getString("id"), TimerKind.valueOf(getString("kind")),
        getString("title"), getLong("startedAt"), getLong("endsAt"),
        if (isNull("elapsedDeadline")) null else getLong("elapsedDeadline"), optInt("bootCount", -1),
        if (isNull("pausedRemaining")) null else getLong("pausedRemaining"),
        if (isNull("plannedBreak")) null else getInt("plannedBreak"))
}
