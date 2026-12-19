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
    INK(0x152F29, 0xEEF2E6),
    MUTED(0x576D65, 0xACB9A9),
    GREEN(0x12634E, 0xA6E5C8),
    MINT(0xE2F2E9, 0x2F4439),
    LINE(0xDAE5DF, 0x344B40),
    PAPER(0xF5F8F5, 0x111A15),
    SURFACE(0xFFFFFF, 0x1B281F),
    STRIP(0xE5EEE9, 0x223529),
    WARNING(0x96401F, 0xFFC394),
    DANGER(0x9F302A, 0xFFB4AB),
    BREAK(0xA45424, 0xFFBF89),
    GRID(0xE3E9E6, 0x334338),
    TODAY(0xF3FAF6, 0x23362B),
    WEEKEND(0xF8FAF9, 0x18231D),
    NOW(0xCB3E38, 0xFF988B),
    HOVER(0xE4EFE9, 0x354A3D),
    PRESSED(0xD7E8DE, 0x3B5646),
    ACTION_HOVER(0x0B513F, 0xB9F2D8),
    ACTION_PRESSED(0x083F31, 0x88D3AE);

    private val lightColor = Color(day)
    private val darkColor = Color(night)
    val color get() = if (dark) darkColor else lightColor
}

internal val warning get() = Tone.WARNING.color
internal val danger get() = Tone.DANGER.color
internal val ink get() = Tone.INK.color
internal val muted get() = Tone.MUTED.color
internal val green get() = Tone.GREEN.color
internal val mint get() = Tone.MINT.color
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
    return green
}

internal fun installAppearance(night: Boolean, vararg roots: Component) {
    val old = Tone.entries.map { it.color }
    dark = night
    if (dark) FlatDarkLaf.setup() else FlatLightLaf.setup()
    UIManager.put("defaultFont", FontUIResource(face(14)))
    listOf("Panel", "OptionPane", "CheckBox", "RadioButton", "Viewport").forEach {
        UIManager.put("$it.background", ColorUIResource(surface))
    }
    UIManager.put("Separator.foreground", ColorUIResource(line))
    UIManager.put("Component.accentColor", green)
    UIManager.put("Component.borderColor", line)
    UIManager.put("Component.focusColor", green)
    UIManager.put("Button.default.background", green)
    UIManager.put("Button.default.foreground", surface)
    UIManager.put("Button.default.focusedBackground", green)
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
