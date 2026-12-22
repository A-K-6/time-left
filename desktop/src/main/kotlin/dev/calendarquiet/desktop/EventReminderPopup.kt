package dev.calendarquiet.desktop

import dev.calendarquiet.core.calendarTitleText
import net.miginfocom.swing.MigLayout
import java.awt.Color
import java.awt.Graphics
import java.awt.event.ComponentAdapter
import java.awt.event.ComponentEvent
import java.awt.event.HierarchyEvent
import java.awt.event.HierarchyListener
import java.awt.event.MouseAdapter
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import javax.swing.*

internal data class EventReminderItem(val key: String, val title: String, val start: Long, val end: Long)

/** One nonmodal card in the owner's tab order. Scheduling and acknowledgments belong to the caller. */
internal class EventReminderPopup(
    private val owner: RootPaneContainer,
    private val onDone: (String) -> Unit,
    private val onOpenCalendar: ((String) -> Unit)?,
    private val now: () -> Long,
    private val notify: (Long?, Boolean, (ReminderAction) -> Unit) -> AutoCloseable,
) {
    constructor(owner: RootPaneContainer, onDone: (String) -> Unit, onOpenCalendar: ((String) -> Unit)?,
                systemCue: ((Boolean) -> Unit)? = null) :
        this(owner, onDone, onOpenCalendar, System::currentTimeMillis, { start, sound, receive ->
            if (systemCue == null) DesktopEventAlert.show(start, sound, receive)
            else {
                systemCue(sound)
                AutoCloseable {}
            }
        })

    private val pane = owner.layeredPane
    private var presented = emptySet<String>()
    private var selected: String? = null
    private var card: Card? = null
    private var notification: AutoCloseable? = null
    private var target: EventReminderItem? = null
    private val disposal = HierarchyListener {
        if (it.changeFlags and HierarchyEvent.DISPLAYABILITY_CHANGED.toLong() != 0L && !pane.isDisplayable) withdraw()
    }

    private fun withdraw() {
        target = null
        pane.removeHierarchyListener(disposal)
        notification?.close()
        notification = null
    }

    private fun announce(item: EventReminderItem?, sound: Boolean) {
        target = item
        pane.addHierarchyListener(disposal)
        notification = notify(item?.start, sound) { action ->
            SwingUtilities.invokeLater {
                // Each delivery has its own identity, even if the same key is later enabled again.
                if (item == null || item !== target) return@invokeLater
                withdraw()
                if (now() >= item.end || !pane.isDisplayable) return@invokeLater
                when (action) {
                    ReminderAction.DONE -> onDone(item.key)
                    ReminderAction.OPEN -> onOpenCalendar?.invoke(item.key)
                }
            }
        }
    }

    fun update(items: List<EventReminderItem>, inApp: Boolean, showTitles: Boolean, sound: Boolean) {
        if (items.isEmpty() && presented.isEmpty()) return
        val keys = items.mapTo(mutableSetOf()) { it.key }
        val arrived = keys.any { it !in presented }
        val minimized = owner is JFrame && owner.extendedState and JFrame.ICONIFIED != 0
        val foreground = inApp && pane.isShowing && !minimized
        val single = items.singleOrNull()?.copy(title = "")
        if (notification != null && (foreground || keys != presented || single != target)) withdraw()
        presented = keys
        if (selected !in keys) selected = null
        if (items.isEmpty() || !foreground) {
            card?.let {
                pane.remove(it)
                pane.repaint(it.bounds)
                card = null
            }
            if (arrived) announce(single, sound)
            return
        }
        if (arrived && sound) pane.toolkit.beep()
        val view = card ?: Card().also {
            card = it
            pane.add(it, JLayeredPane.PALETTE_LAYER, 0)
        }
        view.display(if (showTitles) items else items.map { it.copy(title = "") })
    }

    private inner class Card : JPanel(MigLayout("fillx, hidemode 3, gap 8 0", "[grow,fill][]")) {
        private var items = emptyList<EventReminderItem>()
        private var compactLayout: Boolean? = null
        private val heading = label("Calendar reminder", 14, accent, true).apply {
            icon = Symbol.CALENDAR
            iconTextGap = ui(8)
        }
        private val title = label("", 21, ink, true)
        private val period = label("", 14, muted)
        private val count = label("", 13, muted, true)
        private val pager = panel("insets 0, gapx 4, novisualpadding", "[][][]").apply {
            add(arrow("‹", "Previous reminder", -1), "w 32!, h 32!")
            add(count)
            add(arrow("›", "Next reminder", 1), "w 32!, h 32!")
        }
        private val actions = panel("insets 0, fillx, gapx 8, novisualpadding", "[grow][]").apply {
            onOpenCalendar?.let { add(action("Open calendar", it).quiet(), "h 44!") }
            add(action("Done", onDone).primary().withSymbol(Symbol.CHECK).apply {
                toolTipText = "Dismiss just this reminder"
            }, "cell 1 0, w 124!, h 48!")
        }
        private val resize = object : ComponentAdapter() {
            override fun componentResized(e: ComponentEvent) = position()
        }

        init {
            isOpaque = false
            getAccessibleContext().accessibleName = "Calendar reminder"
            // A click in the card's padding must not reach a timer control behind it.
            addMouseListener(object : MouseAdapter() {})
            add(panel("insets 0, fillx, gapx 8, hidemode 3", "[grow,fill][]").apply {
                add(heading, "wmin 0")
                add(pager)
            }, "cell 0 0 2, growx, h 32!")
            add(title, "cell 0 1 2, growx, wmin 0, gaptop 8")
            add(period)
            add(actions)
            registerKeyboardAction({ select(-1) }, KeyStroke.getKeyStroke("LEFT"), WHEN_ANCESTOR_OF_FOCUSED_COMPONENT)
            registerKeyboardAction({ select(1) }, KeyStroke.getKeyStroke("RIGHT"), WHEN_ANCESTOR_OF_FOCUSED_COMPONENT)
        }

        override fun addNotify() {
            super.addNotify()
            pane.addComponentListener(resize)
        }

        override fun removeNotify() {
            pane.removeComponentListener(resize)
            super.removeNotify()
        }

        fun display(reminders: List<EventReminderItem>) {
            items = reminders
            select(0)
        }

        private fun select(delta: Int) {
            val current = items.indexOfFirst { it.key == selected }.coerceAtLeast(0)
            val index = (current + delta).mod(items.size)
            val item = items[index]
            if (selected != item.key) {
                // Expiry or paging between press and release must not act on the replacement.
                for (button in actions.components.filterIsInstance<JButton>()) {
                    button.model.isArmed = false
                    button.model.isPressed = false
                }
                selected = item.key
            }
            pager.isVisible = items.size > 1
            count.text = "${index + 1} of ${items.size}"
            val original = item.title.ifBlank { "Busy" }
            title.text = calendarTitleText(original)
            title.accessibleContext.accessibleName = original
            title.font = textFace(title.text, 21, true)
            val date = local(item.start).toLocalDate()
            val day = if (date == LocalDate.now()) "Today" else date.format(DateTimeFormatter.ofPattern("EEE, MMM d"))
            period.text = "$day  ·  ${time(item.start)} – ${endLabel(item.end, item.start)}"
            position()
        }

        private fun position() {
            val margin = ui(8)
            val primary = owner.rootPane.defaultButton?.takeIf { it.isShowing }?.let {
                SwingUtilities.convertRectangle(it.parent, it.bounds, pane)
            }
            // On a stacked timer, keep both the digits and the primary action clear.
            val compact = owner is JFrame && primary != null && primary.maxX > pane.width - ui(408) &&
                primary.maxY > pane.height - ui(224)
            if (compactLayout != compact) {
                compactLayout = compact
                val grid = layout as MigLayout
                val insets = if (compact) "16 24" else "24 28 28 28"
                grid.layoutConstraints = "insets $insets, fillx, hidemode 3, gap 8 0"
                grid.setComponentConstraints(period, if (compact) "cell 0 2, wmin 0" else "cell 0 2 2, wmin 0, gaptop 4")
                grid.setComponentConstraints(actions, if (compact) "cell 1 2, gaptop 4" else "cell 0 3 2, growx, gaptop 16")
                title.isVisible = !compact
            }
            heading.text = if (compact) title.text else "Calendar reminder"
            heading.accessibleContext.accessibleName = if (compact) title.accessibleContext.accessibleName else heading.text
            heading.font = if (compact) textFace(title.text, 18, true) else face(14, true)
            heading.foreground = if (compact) ink else accent
            val w = minOf(ui(if (compact) 480 else 400), pane.width - 2 * margin)
            val h = preferredSize.height
            val x = if (compact) (pane.width - w) / 2 else pane.width - margin - w
            val bottom = if (owner is JDialog && primary != null) primary.y else pane.height - margin
            setBounds(x, if (compact) ui(54) else maxOf(margin, bottom - h), w, h)
        }

        private fun action(text: String, invoke: (String) -> Unit) =
            button(text) { if (isShowing) selected?.let(invoke) }.reminderKeys()

        private fun arrow(symbol: String, name: String, delta: Int) =
            button(symbol) { select(delta) }.quiet(0).reminderKeys().apply {
                font = face(22)
                toolTipText = name
                getAccessibleContext().accessibleName = name
            }

        // Keep the timer's default action intact. Enter activates a reminder only while focused.
        private fun JButton.reminderKeys() = apply {
            isDefaultCapable = false
            inputMap.put(KeyStroke.getKeyStroke("ENTER"), "pressed")
            inputMap.put(KeyStroke.getKeyStroke("released ENTER"), "released")
        }

        override fun paintComponent(graphics: Graphics) {
            val g = graphics.smooth()
            val edge = ui(8)
            val w = width - edge * 2 - 1
            val h = height - edge * 2 - 1
            val arc = ui(32)
            g.translate(edge, edge)
            for (i in 6 downTo 1) {
                val spread = ui(i)
                g.color = Color(0, 0, 0, 2 * (7 - i))
                g.fillRoundRect(-spread, ui(2) - spread, w + spread * 2, h + spread * 2, arc + spread, arc + spread)
            }
            g.color = surface
            g.fillRoundRect(0, 0, w, h, arc, arc)
            g.color = line
            g.drawRoundRect(0, 0, w, h, arc, arc)
            g.dispose()
        }
    }
}
