package dev.calendarquiet.desktop

import dev.calendarquiet.core.Nearby
import dev.calendarquiet.core.TimerState
import javax.swing.SwingUtilities

/** Load local files before constructing the window. Only Swing owns the presentation. */
internal class DesktopModel(
    store: StateStore,
    val initial: DesktopState = store.load(),
    private val release: () -> Unit = {},
) : AutoCloseable {
    var onCommit: (DesktopState, DesktopState, Boolean) -> Unit = { _, _, _ -> }
    var onUpdate: () -> Unit = {}
    // The initial notification can reach Swing before the window is constructed.
    private var deviceHeading = "Devices"
    var onDevices: (String) -> Unit = {}
        set(listener) {
            field = listener
            listener(deviceHeading)
        }
    val startup = LoginStartup.current(store.directory)
    val nearby = Nearby(store.directory.toFile(), if (mac) "Mac" else "Linux", initial.timers.replica, ::receive)
    val foreground = ForegroundRecorder(nearby.screenTime)
    @Volatile var background = false
    init {
        nearby.installBluetooth { DesktopBluetooth(it) { bluetoothCommand(background) } }
        nearby.observeHeading { text ->
            SwingUtilities.invokeLater {
                deviceHeading = text
                onDevices(text)
            }
        }
    }
    val session = DesktopSession(initial, store::save, nearby::record, nearby::changed) { before, next, finished ->
        SwingUtilities.invokeLater { onCommit(before, next, finished) }
    }
    val updates = Updates(store.directory, session.storage) { onUpdate() }
    val schedule = ScheduleModel(store.directory, initial.calendarPath) { path ->
        check(!SwingUtilities.isEventDispatchThread())
        session.change { s, _ -> s.copy(calendarPath = path) }.get().calendarPath == path
    }

    private fun receive(edit: (TimerState) -> TimerState): TimerState =
        session.change(incoming = true) { state, _ -> state.copy(timers = edit(state.timers)) }.get().timers

    override fun close() {
        onCommit = { _, _, _ -> }
        onUpdate = {}
        onDevices = {}
        schedule.close()
        updates.close()
        // Release the single-instance lock after all accepted writes have finished.
        session.finish {
            try { nearby.close() } finally {
                try { foreground.close() } finally { release() }
            }
        }
    }
}
