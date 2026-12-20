package dev.calendarquiet.desktop

import com.formdev.flatlaf.FlatDarkLaf
import com.formdev.flatlaf.FlatLightLaf
import java.awt.Color
import java.awt.Component
import java.awt.Container
import java.util.IdentityHashMap
import javax.swing.*
import javax.swing.border.MatteBorder
import javax.swing.plaf.FontUIResource
import javax.swing.plaf.ColorUIResource
import kotlin.math.pow

private var dark = false

internal enum class Tone(day: Int, night: Int) {
    INK(0x17203A, 0xF4F6FF),
    MUTED(0x576179, 0xB0B8D1),
    ACCENT(0x344EDE, 0xA9B5FF),
    TINT(0xE5E9FF, 0x273155),
    LINE(0xDCE1ED, 0x30374A),
    PAPER(0xF7F8FC, 0x111521),
    SURFACE(0xFFFFFF, 0x1B2130),
    STRIP(0xE9ECF5, 0x242B3B),
    WARNING(0x8B4510, 0xFFBC85),
    DANGER(0xB02437, 0xFFAFB4),
    BREAK(0xA04B0F, 0xFFAC6F),
    REST_BAR(0xC45C19, 0xFFAC6F),
    REST_TRACK(0xFFE7D2, 0x51331C),
    RAIL(0xCBD2E3, 0x414A61),
    GRID(0xE6E9F1, 0x30394A),
    TODAY(0xF2F4FF, 0x202946),
    WEEKEND(0xF9FAFD, 0x191F2D),
    NOW(0xC32B51, 0xFF94A9),
    HOVER(0xEAEDFE, 0x2D3754),
    PRESSED(0xD7DEFF, 0x384466),
    ACTION_HOVER(0x253EC5, 0xBDC7FF),
    ACTION_PRESSED(0x1D32AD, 0x96A6FF);

    private val lightColor = Color(day)
    private val darkColor = Color(night)
    val color get() = if (dark) darkColor else lightColor
}

internal val warning get() = Tone.WARNING.color
internal val danger get() = Tone.DANGER.color
internal val ink get() = Tone.INK.color
internal val muted get() = Tone.MUTED.color
internal val accent get() = Tone.ACCENT.color
internal val tint get() = Tone.TINT.color
internal val line get() = Tone.LINE.color
internal val paper get() = Tone.PAPER.color
internal val surface get() = Tone.SURFACE.color
internal val strip get() = Tone.STRIP.color

internal fun Color.contrast(other: Color): Double {
    fun channel(c: Int): Double {
        val x = c / 255.0
        return if (x <= 0.04045) x / 12.92 else ((x + 0.055) / 1.055).pow(2.4)
    }
    fun Color.light() = 0.2126 * channel(red) + 0.7152 * channel(green) + 0.0722 * channel(blue)
    val a = light()
    val b = other.light()
    return (maxOf(a, b) + 0.05) / (minOf(a, b) + 0.05)
}

// Preserve the source hue while keeping checkmarks and event handles visible on both themes.
internal fun sourceColor(rgb: Int): Color {
    var color = Color(rgb)
    repeat(8) {
        if (color.contrast(surface) >= 3.5 && color.contrast(paper) >= 3.5) return color
        color = if (dark) color.brighter() else color.darker()
    }
    return accent
}

internal fun installAppearance(night: Boolean, vararg roots: Component) {
    val old = Tone.entries.map { it.color }
    dark = night
    if (dark) FlatDarkLaf.setup() else FlatLightLaf.setup()
    UIManager.put("defaultFont", FontUIResource(face(14)))
    listOf("Panel", "OptionPane", "CheckBox", "RadioButton", "Viewport").forEach {
        UIManager.put("$it.background", ColorUIResource(surface))
    }
    for (control in listOf("TextField", "FormattedTextField", "Spinner", "ComboBox", "List", "Table")) {
        UIManager.put("$control.background", ColorUIResource(surface))
        UIManager.put("$control.foreground", ColorUIResource(ink))
        UIManager.put("$control.selectionBackground", ColorUIResource(tint))
        UIManager.put("$control.selectionForeground", ColorUIResource(ink))
    }
    UIManager.put("Spinner.buttonBackground", strip)
    UIManager.put("ComboBox.buttonBackground", strip)
    UIManager.put("TextField.inactiveBackground", paper)
    UIManager.put("CheckBox.icon.background", surface)
    UIManager.put("Component.arc", 14)
    UIManager.put("TextComponent.arc", 14)
    UIManager.put("Component.minimumHeight", 32)
    UIManager.put("Button.arc", 18)
    UIManager.put("Button.borderColor", line)
    UIManager.put("Button.background", ColorUIResource(surface))
    UIManager.put("Button.foreground", ColorUIResource(ink))
    UIManager.put("Button.hoverBackground", Tone.HOVER.color)
    UIManager.put("Button.pressedBackground", Tone.PRESSED.color)
    UIManager.put("CheckBox.foreground", ColorUIResource(ink))
    UIManager.put("CheckBox.icon.arc", 6)
    UIManager.put("CheckBox.icon.borderColor", muted)
    UIManager.put("CheckBox.icon.selectedBorderColor", accent)
    UIManager.put("CheckBox.icon.selectedBackground", accent)
    UIManager.put("CheckBox.icon.checkmarkColor", surface)
    UIManager.put("CheckBox.icon.focusedBorderColor", accent)
    UIManager.put("CheckBox.icon.focusedSelectedBackground", accent)
    UIManager.put("CheckBox.icon.focusedSelectedBorderColor", accent)
    UIManager.put("CheckBox.icon.focusedCheckmarkColor", surface)
    UIManager.put("Button.default.focusedBorderColor", ink)
    UIManager.put("Button.default.focusColor", ink)
    UIManager.put("Button.default.borderColor", accent)
    UIManager.put("Button.default.borderWidth", 0f)
    UIManager.put("ScrollBar.width", 10)
    UIManager.put("ScrollBar.thumbArc", 12)
    UIManager.put("ScrollBar.thumb", Tone.RAIL.color)
    UIManager.put("ScrollBar.track", ColorUIResource(surface))
    UIManager.put("Separator.foreground", ColorUIResource(line))
    UIManager.put("Component.accentColor", accent)
    UIManager.put("Component.borderColor", line)
    UIManager.put("Component.focusColor", accent)
    UIManager.put("Button.default.background", accent)
    UIManager.put("Button.default.foreground", surface)
    UIManager.put("Button.default.focusedBackground", accent)
    UIManager.put("Button.default.hoverBackground", Tone.ACTION_HOVER.color)
    UIManager.put("Button.default.pressedBackground", Tone.ACTION_PRESSED.color)
    val replacements = IdentityHashMap<Color, Color>()
    Tone.entries.forEach {
        UIManager.put("TimeLeft." + it.name, it.color)
        replacements[old[it.ordinal]] = it.color
    }
    // Only replace assigned palette objects. Provider colors and native UI defaults keep their identity.
    fun refresh(c: Component) {
        if (c.isForegroundSet) replacements[c.foreground]?.let { c.foreground = it }
        if (c.isBackgroundSet) replacements[c.background]?.let { c.background = it }
        if (c is JComponent) (c.border as? MatteBorder)?.let { border ->
            replacements[border.matteColor]?.let { color ->
                val m = border.getBorderInsets(c)
                c.border = MatteBorder(m.top, m.left, m.bottom, m.right, color)
            }
        }
        if (c is Container) c.components.forEach(::refresh)
    }
    roots.forEach { refresh(it); SwingUtilities.updateComponentTreeUI(it) }
}
