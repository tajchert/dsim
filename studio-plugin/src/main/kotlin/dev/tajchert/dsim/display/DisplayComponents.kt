package dev.tajchert.dsim.display

import com.intellij.ui.JBColor
import javax.accessibility.AccessibleContext
import javax.accessibility.AccessibleRole
import com.intellij.util.ui.JBUI
import com.intellij.util.ui.UIUtil
import java.awt.BasicStroke
import java.awt.Color
import java.awt.Cursor
import java.awt.Dimension
import java.awt.FontMetrics
import java.awt.Graphics
import java.awt.Graphics2D
import java.awt.GridLayout
import java.awt.RenderingHints
import java.awt.event.FocusAdapter
import java.awt.event.FocusEvent
import java.awt.event.KeyAdapter
import java.awt.event.KeyEvent
import java.awt.event.MouseAdapter
import java.awt.event.MouseEvent
import java.awt.geom.Ellipse2D
import java.awt.geom.RoundRectangle2D
import javax.swing.JComponent
import javax.swing.JPanel

internal object DisplayColors {
    val activeBorder: Color get() = JBUI.CurrentTheme.Focus.focusColor()
    val activeFill = JBColor(0xEDF3FF, 0x2E3A52)
    val hoverFill: Color get() = JBUI.CurrentTheme.ActionButton.hoverBackground()
    val border = JBColor(0xC9CCD6, 0x4E5157)
    val deviceStroke = JBColor(0x6C707E, 0xA0A3AB)
    val screenFill = JBColor(0xF2F3F5, 0x393B40)
    val activeScreenFill = JBColor(0xD6E4FF, 0x3D5380)
    val muted: Color get() = UIUtil.getContextHelpForeground()
}

internal fun Graphics.aa(): Graphics2D {
    val g = create() as Graphics2D
    g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
    g.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE)
    return g
}

/** A small proportional device outline for a preset; round for wear. */
internal class DeviceOutline(private val name: String, private val widthPx: Int, private val heightPx: Int) : JComponent() {
    var active = false
        set(v) { field = v; repaint() }

    init { isOpaque = false }

    override fun getPreferredSize() = Dimension(JBUI.scale(56), JBUI.scale(38))
    override fun getMinimumSize() = preferredSize

    override fun paintComponent(g0: Graphics) {
        val g = g0.aa()
        try {
            val boxW = width - JBUI.scale(4).toDouble()
            val boxH = height - JBUI.scale(4).toDouble()
            val ratio = widthPx.toDouble() / heightPx
            var w = boxW
            var h = w / ratio
            if (h > boxH) { h = boxH; w = h * ratio }
            // Keep very tall or wide shapes from collapsing to a sliver.
            w = w.coerceAtLeast(JBUI.scale(10).toDouble()); h = h.coerceAtLeast(JBUI.scale(10).toDouble())
            val x = (width - w) / 2
            val y = (height - h) / 2
            val stroke = JBUI.scale(1.5f)
            g.stroke = BasicStroke(stroke)
            val shape = when {
                name == "wear" -> Ellipse2D.Double(x, y, w, h)
                name.startsWith("tv") -> RoundRectangle2D.Double(x, y, w, h - JBUI.scale(3), JBUI.scale(2f).toDouble(), JBUI.scale(2f).toDouble())
                else -> {
                    val r = if (name.startsWith("phone")) minOf(w, h) * 0.2 else minOf(w, h) * 0.12
                    RoundRectangle2D.Double(x, y, w, h, r, r)
                }
            }
            g.color = if (active) DisplayColors.activeScreenFill else DisplayColors.screenFill
            g.fill(shape)
            g.color = if (active) DisplayColors.activeBorder else DisplayColors.deviceStroke
            g.draw(shape)
            when {
                name == "foldable" -> {
                    g.stroke = BasicStroke(JBUI.scale(1f))
                    g.drawLine((x + w / 2).toInt(), (y + stroke).toInt(), (x + w / 2).toInt(), (y + h - stroke).toInt())
                }
                name.startsWith("tv") -> {
                    val sy = y + h
                    g.drawLine((x + w * 0.3).toInt(), sy.toInt(), (x + w * 0.7).toInt(), sy.toInt())
                }
                name == "auto" -> {
                    g.stroke = BasicStroke(JBUI.scale(1f))
                    val bar = y + h * 0.78
                    g.drawLine((x + w * 0.1).toInt(), bar.toInt(), (x + w * 0.9).toInt(), bar.toInt())
                }
            }
        } finally { g.dispose() }
    }
}

/**
 * Row/grid of single-select pills (a segmented control that also wraps into columns for narrow panels).
 * [setSelected] never fires [onPick]; only user clicks and keys do.
 */
internal class PillGroup<T>(
    private val items: List<Pair<String, T>>,
    columns: Int,
    private val onPick: (T) -> Unit,
) : JPanel(GridLayout(0, columns, JBUI.scale(4), JBUI.scale(4))) {
    private val pills = items.map { (label, value) -> Pill(label, value) }
    private var selected: T? = null

    init {
        isOpaque = false
        pills.forEach { add(it) }
    }

    fun setSelected(value: T?) {
        selected = value
        pills.forEach { it.repaint() }
    }

    override fun setEnabled(enabled: Boolean) {
        super.setEnabled(enabled)
        pills.forEach { it.isEnabled = enabled; it.repaint() }
    }

    private inner class Pill(val label: String, val value: T) : JComponent() {
        private var hover = false

        init {
            isFocusable = true
            cursor = Cursor.getPredefinedCursor(Cursor.HAND_CURSOR)
            addMouseListener(object : MouseAdapter() {
                override fun mouseEntered(e: MouseEvent) { hover = true; repaint() }
                override fun mouseExited(e: MouseEvent) { hover = false; repaint() }
                override fun mouseReleased(e: MouseEvent) {
                    if (isEnabled && contains(e.point)) { requestFocusInWindow(); pick() }
                }
            })
            addKeyListener(object : KeyAdapter() {
                override fun keyPressed(e: KeyEvent) {
                    if (e.keyCode == KeyEvent.VK_SPACE || e.keyCode == KeyEvent.VK_ENTER) pick()
                }
            })
            addFocusListener(object : FocusAdapter() {
                override fun focusGained(e: FocusEvent) = repaint()
                override fun focusLost(e: FocusEvent) = repaint()
            })
        }

        override fun getAccessibleContext(): AccessibleContext {
            if (accessibleContext == null) accessibleContext = object : AccessibleJComponent() {
                override fun getAccessibleRole() = AccessibleRole.PUSH_BUTTON
            }.also { it.accessibleName = label }
            return accessibleContext
        }

        private fun pick() { selected = value; pills.forEach { it.repaint() }; onPick(value) }

        override fun getPreferredSize(): Dimension {
            val fm: FontMetrics = getFontMetrics(font)
            return Dimension(fm.stringWidth(label) + JBUI.scale(20), fm.height + JBUI.scale(10))
        }
        override fun getMinimumSize() = Dimension(JBUI.scale(40), preferredSize.height)

        override fun paintComponent(g0: Graphics) {
            val g = g0.aa()
            try {
                val on = selected == value
                val arc = JBUI.scale(8).toDouble()
                val shape = RoundRectangle2D.Double(0.5, 0.5, width - 1.0, height - 1.0, arc, arc)
                when {
                    on -> { g.color = DisplayColors.activeFill; g.fill(shape); g.color = DisplayColors.activeBorder }
                    hover && isEnabled -> { g.color = DisplayColors.hoverFill; g.fill(shape); g.color = DisplayColors.border }
                    else -> g.color = DisplayColors.border
                }
                g.stroke = BasicStroke(if (on) JBUI.scale(1.5f) else 1f)
                g.draw(shape)
                if (isFocusOwner) {
                    g.color = DisplayColors.activeBorder
                    g.stroke = BasicStroke(JBUI.scale(1.5f))
                    g.draw(RoundRectangle2D.Double(2.0, 2.0, width - 4.0, height - 4.0, arc, arc))
                }
                g.font = font
                g.color = if (!isEnabled) UIUtil.getLabelDisabledForeground() else UIUtil.getLabelForeground()
                val fm = g.fontMetrics
                g.drawString(label, (width - fm.stringWidth(label)) / 2, (height - fm.height) / 2 + fm.ascent)
            } finally { g.dispose() }
        }
    }
}

/** A clickable preset card: outline, name, dp size. */
internal class PresetCard(
    val presetName: String,
    title: String,
    dpLabel: String,
    widthPx: Int,
    heightPx: Int,
    private val onClick: () -> Unit,
) : JComponent() {
    private val outline = DeviceOutline(presetName, widthPx, heightPx)
    private val titleText = title
    private val dpText = dpLabel
    private var hover = false

    var active = false
        set(v) { if (field != v) { field = v; outline.active = v; repaint() } }

    init {
        isFocusable = true
        cursor = Cursor.getPredefinedCursor(Cursor.HAND_CURSOR)
        toolTipText = "$titleText: $dpText"
        add(outline)
        addMouseListener(object : MouseAdapter() {
            override fun mouseEntered(e: MouseEvent) { hover = true; repaint() }
            override fun mouseExited(e: MouseEvent) { hover = false; repaint() }
            override fun mouseReleased(e: MouseEvent) {
                if (isEnabled && contains(e.point)) { requestFocusInWindow(); onClick() }
            }
        })
        addKeyListener(object : KeyAdapter() {
            override fun keyPressed(e: KeyEvent) {
                if (e.keyCode == KeyEvent.VK_SPACE || e.keyCode == KeyEvent.VK_ENTER) onClick()
            }
        })
        addFocusListener(object : FocusAdapter() {
            override fun focusGained(e: FocusEvent) = repaint()
            override fun focusLost(e: FocusEvent) = repaint()
        })
    }

    override fun getAccessibleContext(): AccessibleContext {
        if (accessibleContext == null) accessibleContext = object : AccessibleJComponent() {
            override fun getAccessibleRole() = AccessibleRole.PUSH_BUTTON
        }.also { it.accessibleName = "$titleText $dpText" }
        return accessibleContext
    }

    override fun getPreferredSize() = Dimension(JBUI.scale(110), JBUI.scale(96))
    override fun getMinimumSize() = Dimension(JBUI.scale(80), JBUI.scale(96))

    override fun doLayout() {
        val p = outline.preferredSize
        outline.setBounds((width - p.width) / 2, JBUI.scale(8), p.width, p.height)
    }

    override fun paintComponent(g0: Graphics) {
        val g = g0.aa()
        try {
            val arc = JBUI.scale(10).toDouble()
            val shape = RoundRectangle2D.Double(0.5, 0.5, width - 1.0, height - 1.0, arc, arc)
            when {
                active -> { g.color = DisplayColors.activeFill; g.fill(shape) }
                hover && isEnabled -> { g.color = DisplayColors.hoverFill; g.fill(shape) }
            }
            g.color = if (active || isFocusOwner) DisplayColors.activeBorder else DisplayColors.border
            g.stroke = BasicStroke(if (active) JBUI.scale(2f) else 1f)
            g.draw(shape)

            val dim = !isEnabled
            g.font = font.deriveFont(java.awt.Font.BOLD)
            var fm = g.fontMetrics
            g.color = if (dim) UIUtil.getLabelDisabledForeground() else UIUtil.getLabelForeground()
            val titleY = JBUI.scale(8) + outline.preferredSize.height + JBUI.scale(8) + fm.ascent
            g.drawString(fitted(titleText, fm), (width - fm.stringWidth(fitted(titleText, fm))) / 2, titleY)
            g.font = font.deriveFont(font.size2D - 1f)
            fm = g.fontMetrics
            g.color = if (dim) UIUtil.getLabelDisabledForeground() else DisplayColors.muted
            g.drawString(fitted(dpText, fm), (width - fm.stringWidth(fitted(dpText, fm))) / 2, titleY + fm.height)
        } finally { g.dispose() }
    }

    private fun fitted(text: String, fm: FontMetrics): String {
        val max = width - JBUI.scale(8)
        if (fm.stringWidth(text) <= max) return text
        var t = text
        while (t.length > 1 && fm.stringWidth("$t…") > max) t = t.dropLast(1)
        return "$t…"
    }
}

