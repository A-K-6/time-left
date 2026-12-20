package dev.calendarquiet.core

import java.io.*
import java.time.ZoneId
import java.util.Base64
import java.util.UUID

// The timer and its merge metadata are committed together by each platform.
// Only this allowlist crosses the wire. No titles, calendar IDs or boot clocks.
private const val WINDOW = 30 * 24 * HOUR
private val ranges = listOf(1..180, 1..180, 1..180, 1..12, 1..12)
private fun TimerState.shared() = listOf(focusMinutes, breakMinutes, longBreakMinutes,
    longBreakEvery, progress?.dailyGoal ?: 4)
private data class Stamp(val time: Long, val tie: String) : Comparable<Stamp> {
    override fun compareTo(other: Stamp) = compareValuesBy(this, other, Stamp::time, Stamp::tie)
}
private data class Setting(val version: Stamp, val value: Int)
private enum class Phase { ACTIVE, CLEARED, FINISHED }
private data class SharedSession(val created: Stamp, val edit: Stamp, val phase: Phase,
                           val id: String, val kind: TimerKind, val start: Long, val end: Long,
                           val paused: Long?) {
    fun countdown(local: Countdown?): Countdown {
        val title = local?.takeIf { it.id == id }?.title ?: when (kind) {
            TimerKind.EVENT -> "Event"
            TimerKind.FREE_TIME -> "Free time"
            TimerKind.FOCUS -> "Focus"
            TimerKind.BREAK -> "Break"
            TimerKind.LONG_BREAK -> "Long break"
        }
        return Countdown(id, kind, title, start, end, pausedRemaining = paused,
            plannedBreakMinutes = local?.takeIf { it.id == id && it.kind == kind }?.plannedBreakMinutes)
    }
}

// Even divergent values with an identical stamp must resolve in both directions.
private val settingOrder = compareBy<Setting>({ it.version }, { it.value })
private val editOrder = compareBy<SharedSession>({ it.phase != Phase.ACTIVE }, { it.edit },
    { it.created }, { it.phase }, { it.kind }, { it.start }, { it.end }, { it.paused })

class Replica private constructor(private val settings: List<Setting>, private val session: SharedSession?,
                                  private val finishes: Map<String, Long>) {
    internal class ClockAhead : IllegalArgumentException()

    override fun equals(other: Any?) = other is Replica && settings == other.settings &&
        session == other.session && finishes == other.finishes
    override fun hashCode() = listOf(settings, session, finishes).hashCode()

    // Fixed layout, bounded input and canonical ordering for repeatable comparisons.
    private val oldestFinish by lazy { finishes.values.minOrNull() ?: Long.MAX_VALUE }
    private val wire by lazy { serialize() }
    internal val hash by lazy { digest(wire.toByteArray(Charsets.US_ASCII)) }
    fun encode(): String = wire
    // Desktop builds through 0.4.3 only persisted the shared goal inside the replica.
    val dailyGoal: Int get() = settings[4].value

    internal fun completionTime(id: String): Long? = finishes[id]

    private fun serialize(): String {
        val bytes = ByteArrayOutputStream()
        DataOutputStream(bytes).use { out ->
            fun stamp(s: Stamp) { out.writeLong(s.time); out.writeUTF(s.tie) }
            out.writeByte(1)
            settings.forEach { stamp(it.version); out.writeByte(it.value) }
            out.writeBoolean(session != null)
            session?.let {
                stamp(it.created); stamp(it.edit); out.writeUTF(it.phase.name)
                out.writeUTF(it.id); out.writeUTF(it.kind.name)
                out.writeLong(it.start); out.writeLong(it.end); out.writeLong(it.paused ?: 0)
            }
            out.writeInt(finishes.size)
            finishes.toSortedMap().forEach { (id, time) -> out.writeUTF(id); out.writeLong(time) }
        }
        return Base64.getEncoder().encodeToString(bytes.toByteArray())
    }

    companion object {
        // A clock correction must not invalidate receipts already committed on this device.
        fun restore(encoded: String?): Replica? = encoded?.let { runCatching { parse(it, null) }.getOrNull() }

        fun decode(encoded: String, now: Long = System.currentTimeMillis()): Replica = parse(encoded, now)

        private fun parse(encoded: String, now: Long?): Replica {
            fun plausible(time: Long): Boolean {
                if (now != null && time > now + 5 * MINUTE) throw ClockAhead()
                return time >= 0
            }
            require(encoded.length <= 70000)
            val input = DataInputStream(ByteArrayInputStream(Base64.getDecoder().decode(encoded)))
            fun id() = input.readUTF().also { require(UUID.fromString(it).toString() == it) }
            fun stamp() = Stamp(input.readLong().also { require(plausible(it)) }, id())
            require(input.readUnsignedByte() == 1)
            val settings = ranges.map { range ->
                Setting(stamp(), input.readUnsignedByte().also { require(it in range) })
            }
            val hasSession = input.readUnsignedByte()
            require(hasSession in 0..1)
            val session = if (hasSession == 0) null else {
                val s = SharedSession(stamp(), stamp(), Phase.valueOf(input.readUTF()), id(),
                    TimerKind.valueOf(input.readUTF()), input.readLong(), input.readLong(),
                    input.readLong().takeUnless { it == 0L })
                require(s.created.tie == s.id)
                require(s.phase != Phase.FINISHED || (s.paused == null && plausible(s.end)))
                require(s.start > 0 && plausible(s.start) && (now == null || s.end <= now + 366 * 24 * HOUR))
                require(!s.countdown(null).canPause || s.end - s.start <= 180 * MINUTE)
                s
            }
            val finishes = buildMap {
                repeat(input.readInt().also { require(it in 0..1000) }) {
                    val key = id()
                    require(key !in this)
                    put(key, input.readLong().also { require(it > 0 && plausible(it)) })
                }
            }
            require(input.available() == 0)
            return Replica(settings, session, finishes)
        }

        private fun recent(values: Map<String, Long>, now: Long) = values.entries
            .filter { it.value >= now - WINDOW }
            .sortedWith(compareBy({ it.value }, { it.key })).takeLast(1000).associate { it.toPair() }

        internal fun snapshot(state: TimerState): TimerState {
            val local = state.replica
            if (local == null || state.active != null && state.active.id != local.session?.id)
                return record(state, state)
            // An idle device may reconnect weeks after its last edit.
            val now = System.currentTimeMillis()
            if (local.oldestFinish >= now - WINDOW) return state
            return state.copy(replica = Replica(local.settings, local.session, recent(local.finishes, now)))
        }

        fun record(before: TimerState, next: TimerState, now: Long = System.currentTimeMillis(),
                   sharing: Boolean = true): TimerState {
            val old = before.replica
            val prior = old?.session
            val latest = maxOf(old?.settings?.maxOf { it.version.time } ?: 0, prior?.edit?.time ?: 0)
            val version = Stamp(maxOf(now, latest + 1), UUID.randomUUID().toString())
            val defaults = TimerState().shared()
            val prefs = next.shared().mapIndexed { index, value ->
                val field = old?.settings?.get(index)
                when {
                    field != null && index == 4 && next.progress == null -> field
                    field?.value == value -> field
                    field == null && value == defaults[index] -> Setting(Stamp(0, UUID(0,0).toString()), value)
                    else -> Setting(version, value)
                }
            }
            // Preserve deduplication receipts when sync is paused. Never export
            // a new focus completed entirely while the feature was off.
            val timer = (next.active ?: next.completed)?.takeIf { sharing || it.id == prior?.id }
            val phase = if (next.active != null) Phase.ACTIVE else Phase.FINISHED
            val current = when {
                timer == null -> prior?.takeIf { it.phase != Phase.CLEARED }?.copy(edit = version, phase = Phase.CLEARED) ?: prior
                phase == Phase.FINISHED && prior?.id != timer.id && before.active == null -> prior
                else -> {
                    // An already running timer can first be shared long after it started.
                    // A replacement still outranks its predecessor after a clock rollback.
                    val birth = prior?.takeIf { it.id == timer.id }?.created ?: Stamp(
                        maxOf(timer.startedAt, (prior?.created?.time ?: 0) + 1), timer.id)
                    val s = SharedSession(birth, version, phase, timer.id, timer.kind, timer.startedAt,
                        timer.endsAt, timer.pausedRemaining)
                    if (prior != null && s.copy(edit = prior.edit) == prior) prior else s
                }
            }
            val history = old?.finishes.orEmpty().toMutableMap()
            if (current?.phase == Phase.FINISHED && current.kind == TimerKind.FOCUS) {
                history.putIfAbsent(current.id, current.end)
            }
            return next.copy(replica = Replica(prefs, current, recent(history, now)),
                mirrored = before.mirrored && current?.id == prior?.id)
        }

        fun merge(state: TimerState, remote: Replica, now: Long = System.currentTimeMillis(),
                  zone: ZoneId = ZoneId.systemDefault()): TimerState {
            val local = state.replica ?: record(state, state, now).replica!!
            val prefs = local.settings.zip(remote.settings) { a, b -> maxOf(a, b, settingOrder) }
            val combined = local.finishes.toMutableMap()
            remote.finishes.forEach { (id, time) -> combined[id] = minOf(time, combined[id] ?: time) }
            // A receipt still rules out a stale active copy after its sender has moved on.
            // A restored countdown can have a different start after a pause or clock change.
            // For one identity, a stop or completion always beats an active edit.
            val sameId = local.session?.id == remote.session?.id
            val winner = listOfNotNull(local.session, remote.session)
                .filterNot { it.phase == Phase.ACTIVE && it.id in combined }
                .maxWithOrNull(if (sameId) editOrder else compareBy { it.created })
            val history = recent(combined, now)
            val result = Replica(prefs, winner, history)
            if (state.replica == result) return state
            val timestamps = state.focusFinishedAt.toMutableList()
            var progress = state.progress ?: FocusProgress.importHistory(timestamps, now, zone)
            var cycle = state.focusesInCycle
            for ((id, time) in history) {
                val previous = local.finishes[id]
                if (previous == time) continue
                if (previous == null) {
                    cycle = cycleAfter(cycle, TimerKind.FOCUS, prefs[3].value)
                    progress = progress.record(time, zone)
                } else {
                    // Same focus, different offline deadlines. Replace one occurrence only.
                    if (!timestamps.remove(previous)) continue
                    progress = progress.moveCompletion(previous, time, zone)
                }
                timestamps.add(time)
            }
            if (winner?.phase == Phase.FINISHED && winner.kind != TimerKind.FOCUS &&
                (local.session?.id != winner.id || local.session.phase != Phase.FINISHED))
                cycle = cycleAfter(cycle, winner.kind, prefs[3].value)
            val changed = winner != local.session
            val previous = state.active ?: state.completed
            val timer = winner?.countdown(previous)
            return state.copy(
                active = if (!changed) state.active else timer.takeIf { winner?.phase == Phase.ACTIVE },
                completed = if (!changed) state.completed else timer.takeIf { winner?.phase == Phase.FINISHED },
                mirrored = if (winner?.id != local.session?.id) true else state.mirrored,
                focusMinutes = prefs[0].value, breakMinutes = prefs[1].value,
                longBreakMinutes = prefs[2].value, longBreakEvery = prefs[3].value,
                progress = progress.copy(dailyGoal = prefs[4].value),
                focusesInCycle = cycle,
                focusFinishedAt = timestamps.sorted().filter { it >= now - WINDOW }.takeLast(1000),
                replica = result)
        }
    }
}
