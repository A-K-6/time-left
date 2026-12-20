package dev.calendarquiet.desktop

import net.miginfocom.swing.MigLayout
import java.awt.*
import java.beans.PropertyChangeListener
import java.awt.event.MouseWheelEvent
import javax.swing.*
import javax.swing.text.DefaultCaret

/** Let long titles shrink inside a vertical viewport. Keep keyboard navigation in view, too. */
internal open class Column(layout: LayoutManager?) : JPanel(layout), Scrollable {
    private val focus = PropertyChangeListener {
        val target = it.newValue as? JComponent ?: return@PropertyChangeListener
        if (target.isShowing && SwingUtilities.isDescendingFrom(target, this)) {
            val area = SwingUtilities.convertRectangle(target, Rectangle(0, 0, target.width, target.height), this)
            scrollRectToVisible(area)
        }
    }

    override fun addNotify() {
        super.addNotify()
        KeyboardFocusManager.getCurrentKeyboardFocusManager().addPropertyChangeListener("focusOwner", focus)
    }

    override fun removeNotify() {
        KeyboardFocusManager.getCurrentKeyboardFocusManager().removePropertyChangeListener("focusOwner", focus)
        super.removeNotify()
    }

    override fun getScrollableTracksViewportWidth() = true
    override fun getScrollableTracksViewportHeight() = (parent?.height ?: 0) >= preferredSize.height
    override fun getPreferredScrollableViewportSize(): Dimension = preferredSize
    override fun getScrollableUnitIncrement(visible: Rectangle, axis: Int, direction: Int) = 20
    override fun getScrollableBlockIncrement(visible: Rectangle, axis: Int, direction: Int) = maxOf(20, visible.height - 24)
}

internal fun column(layout: String, columns: String = "[grow,fill]") =
    Column(MigLayout(layout, columns)).apply { isOpaque = false }

internal fun verticalScroll(view: JComponent, canvas: Color = surface): JScrollPane = object : JScrollPane(view) {
    override fun processMouseWheelEvent(event: MouseWheelEvent) {
        val bar = verticalScrollBar
        val atEdge = if (event.preciseWheelRotation < 0) bar.value <= bar.minimum
            else bar.value + bar.visibleAmount >= bar.maximum
        val outer = if (atEdge) SwingUtilities.getAncestorOfClass(JScrollPane::class.java, this) else null
        if (outer == null) super.processMouseWheelEvent(event) else {
            outer.dispatchEvent(SwingUtilities.convertMouseEvent(this, event, outer))
            event.consume()
        }
    }
}.apply {
    border = BorderFactory.createEmptyBorder()
    viewport.background = canvas
    verticalScrollBar.unitIncrement = 20
    horizontalScrollBarPolicy = JScrollPane.HORIZONTAL_SCROLLBAR_NEVER
}

/** Keep action names legible as fonts grow. Omit decorative icons only where space runs out. */
internal class ActionRow(layout: String) : JPanel(MigLayout(layout)) {
    private val icons by lazy { components.filterIsInstance<JButton>().associateWith { it.icon } }
    init { isOpaque = false }

    override fun doLayout() {
        val natural = components.sumOf { it.preferredSize.width } + ui(4) * (componentCount - 1) +
            icons.entries.sumOf { (button, icon) ->
                if (button.icon == null && icon != null) icon.iconWidth + button.iconTextGap else 0
            }
        for ((button, icon) in icons) button.icon = if (natural <= width) icon else null
        super.doLayout()
    }
}

/** Keep action names and changing device/update counts readable at the minimum window width. */
internal class TimerHeader(vararg actions: JButton) :
    JPanel(MigLayout("insets 10 14, fillx, gap 5, hidemode 3", "[][grow][][][]")) {
    private val mark = JLabel(ImageIcon(logo(ui(32))))
    private val title = label("Time Left", 19, strong = true)
    private val icons = actions.associateWith { it.icon }

    init {
        isOpaque = false
        border = BorderFactory.createMatteBorder(0, 0, 1, 0, line)
        add(mark)
        add(title, "gapleft 4, wmin 0")
        for (button in actions) {
            button.foreground = ink
            add(button)
        }
    }

    override fun doLayout() {
        val available = width - ui(48) // insets and four gaps
        val natural = icons.entries.sumOf { (button, icon) ->
            button.preferredSize.width + if (button.icon == null) icon.iconWidth + button.iconTextGap else 0
        }
        val showIcons = natural + mark.preferredSize.width <= available
        for ((button, icon) in icons) button.icon = if (showIcons) icon else null
        val remaining = available - icons.keys.sumOf { it.preferredSize.width }
        mark.isVisible = remaining >= mark.preferredSize.width
        title.isVisible = remaining >= mark.preferredSize.width + title.preferredSize.width + ui(4)
        super.doLayout()
    }
}

/** Preserve both trees, the current selection and the agenda's own scroll position across resizes. */
internal class Workspace(private val timer: JPanel, private val today: JPanel) : Column(null) {
    init {
        background = paper
        add(timer)
        add(today)
    }

    private val paired get() = width >= ui(780)
    private val timerHeight: Int get() {
        val available = parent?.height ?: 0
        // At short heights keep mode, time, plan and Start together above the scrolling presets.
        val minimum = (available + ui(145)).coerceIn(ui(476), ui(550))
        return maxOf(available.coerceIn(minimum, ui(650)), timer.minimumSize.height)
    }
    private val todayHeight get() = maxOf(ui(548), if (paired) today.minimumSize.height else today.preferredSize.height)

    override fun getPreferredSize() = Dimension(1024,
        if (paired) maxOf(timerHeight, todayHeight) else timerHeight + todayHeight)

    override fun doLayout() {
        if (paired) {
            val side = (width * 2 / 5).coerceIn(ui(356), ui(520))
            val left = (width - side).coerceAtMost(ui(780))
            val margin = (width - side - left) / 2
            timer.setBounds(margin, 0, left, height)
            today.setBounds(margin + left, 0, side, height)
        } else {
            timer.setBounds(0, 0, width, timerHeight)
            today.setBounds(0, timerHeight, width, height - timerHeight)
        }
    }
}

internal fun ui(value: Int) = com.formdev.flatlaf.util.UIScale.scale(value)

/** Exclude desktop panels and keep the window decorations inside the current monitor. */
internal fun Window.usableBounds(): Rectangle {
    val config = graphicsConfiguration
    val insets = toolkit.getScreenInsets(config)
    return Rectangle(config.bounds).apply {
        x += insets.left
        y += insets.top
        width -= insets.left + insets.right
        height -= insets.top + insets.bottom
    }
}

internal fun Window.fit(width: Int, height: Int, minWidth: Int, minHeight: Int, keepSize: Boolean = false) {
    val area = usableBounds()
    minimumSize = Dimension(minOf(ui(minWidth), area.width), minOf(ui(minHeight), area.height))
    val desiredWidth = if (keepSize) maxOf(this.width, ui(width)) else ui(width)
    val desiredHeight = if (keepSize) maxOf(this.height, ui(height)) else ui(height)
    setSize(minOf(desiredWidth, area.width), minOf(desiredHeight, area.height))
}

internal fun paragraph(value: String, color: Color = muted) = JTextArea().apply {
    // Refreshing offscreen copy must not scroll the user's controls away.
    (caret as? DefaultCaret)?.updatePolicy = DefaultCaret.NEVER_UPDATE
    text = value
    isEditable = false
    isFocusable = false
    minimumSize = Dimension(0, 0)
    lineWrap = true
    wrapStyleWord = true
    border = null
    isOpaque = false
    foreground = color
    font = textFace(value, 13)
}
