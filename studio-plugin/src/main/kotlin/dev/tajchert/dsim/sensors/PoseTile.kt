package dev.tajchert.dsim.sensors

import com.intellij.ui.JBColor
import com.intellij.util.ui.JBUI
import com.intellij.util.ui.UIUtil
import java.awt.BasicStroke
import java.awt.Color
import java.awt.Dimension
import java.awt.Graphics
import java.awt.Graphics2D
import java.awt.RenderingHints
import java.awt.event.FocusAdapter
import java.awt.event.FocusEvent
import java.awt.event.KeyAdapter
import java.awt.event.KeyEvent
import java.awt.event.MouseAdapter
import java.awt.event.MouseEvent
import java.awt.geom.AffineTransform
import java.awt.geom.Path2D
import java.awt.geom.RoundRectangle2D
import javax.swing.JComponent

/** A clickable tile showing a phone outline drawn in the given pose, with a caption. Theme aware. */
class PoseTile(val pose: String, private val onClick: (String) -> Unit) : JComponent() {
    var active = false
        set(v) { if (field != v) { field = v; repaint() } }
    private var hover = false

    init {
        isFocusable = true
        toolTipText = Poses.label(pose)
        cursor = java.awt.Cursor.getPredefinedCursor(java.awt.Cursor.HAND_CURSOR)
        addMouseListener(object : MouseAdapter() {
            override fun mouseEntered(e: MouseEvent) { hover = true; repaint() }
            override fun mouseExited(e: MouseEvent) { hover = false; repaint() }
            override fun mouseClicked(e: MouseEvent) { if (isEnabled) { requestFocusInWindow(); onClick(pose) } }
        })
        addKeyListener(object : KeyAdapter() {
            override fun keyPressed(e: KeyEvent) {
                if (isEnabled && (e.keyCode == KeyEvent.VK_SPACE || e.keyCode == KeyEvent.VK_ENTER)) onClick(pose)
            }
        })
        addFocusListener(object : FocusAdapter() {
            override fun focusGained(e: FocusEvent) = repaint()
            override fun focusLost(e: FocusEvent) = repaint()
        })
    }


    override fun getAccessibleContext(): javax.accessibility.AccessibleContext {
        if (accessibleContext == null) {
            accessibleContext = object : AccessibleJComponent() {
                override fun getAccessibleRole() = javax.accessibility.AccessibleRole.TOGGLE_BUTTON
            }.also { it.accessibleName = Poses.label(pose) }
        }
        return accessibleContext
    }

    override fun getPreferredSize() = Dimension(JBUI.scale(88), JBUI.scale(84))
    override fun getMinimumSize() = Dimension(JBUI.scale(60), JBUI.scale(70))

    override fun paintComponent(g0: Graphics) {
        val g = g0.create() as Graphics2D
        try {
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
            g.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE)
            val arc = JBUI.scale(8).toDouble()
            val box = RoundRectangle2D.Double(1.0, 1.0, width - 2.0, height - 2.0, arc, arc)
            if (active) {
                g.color = ACTIVE_BG; g.fill(box)
                g.color = ACCENT; g.stroke = BasicStroke(JBUI.scale(2).toFloat()); g.draw(box)
            } else {
                if (hover && isEnabled) { g.color = HOVER_BG; g.fill(box) }
                g.color = BORDER; g.stroke = BasicStroke(1f); g.draw(box)
            }
            if (isFocusOwner) {
                g.color = ACCENT; g.stroke = BasicStroke(1f, BasicStroke.CAP_BUTT, BasicStroke.JOIN_MITER, 10f, floatArrayOf(2f, 2f), 0f)
                g.draw(RoundRectangle2D.Double(3.0, 3.0, width - 6.0, height - 6.0, arc, arc))
            }
            val fm = g.getFontMetrics(UIUtil.getLabelFont().deriveFont(UIUtil.getFontSize(UIUtil.FontSize.SMALL)))
            val capH = fm.height + JBUI.scale(4)
            val phone = Math.min(width - JBUI.scale(12), height - capH - JBUI.scale(8)).toDouble()
            val line = if (!isEnabled) DISABLED else if (active) ACCENT else FG
            g.color = line
            drawPhone(g, width / 2.0, JBUI.scale(5) + (height - capH - JBUI.scale(5)) / 2.0, phone)
            g.font = fm.font
            g.color = if (!isEnabled) DISABLED else if (active) ACCENT else UIUtil.getContextHelpForeground()
            val text = Poses.label(pose)
            val shown = if (fm.stringWidth(text) > width - 4) text.substringBefore(',') else text
            g.drawString(shown, (width - fm.stringWidth(shown)) / 2, height - JBUI.scale(6))
        } finally {
            g.dispose()
        }
    }

    private fun drawPhone(g: Graphics2D, cx: Double, cy: Double, size: Double) {
        val h = size * 0.92
        val w = h * 0.5
        val stroke = BasicStroke(JBUI.scale(2).toFloat(), BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND)
        val body = RoundRectangle2D.Double(-w / 2, -h / 2, w, h, w * 0.28, w * 0.28)
        val screen = RoundRectangle2D.Double(-w / 2 + w * 0.12, -h / 2 + h * 0.12, w * 0.76, h * 0.76, w * 0.1, w * 0.1)
        g.stroke = stroke
        when (pose) {
            "flat", "face-down" -> {
                // Lying on a table: a skewed (perspective) slab seen from above.
                val sw = size * 0.95; val sh = size * 0.62; val skew = sw * 0.22
                val slab = Path2D.Double().apply {
                    moveTo(cx - sw / 2 + skew, cy - sh / 2); lineTo(cx + sw / 2 + skew * 0.0, cy - sh / 2)
                    lineTo(cx + sw / 2 - skew, cy + sh / 2); lineTo(cx - sw / 2, cy + sh / 2); closePath()
                }
                g.draw(slab)
                val ins = 0.14
                val inner = Path2D.Double().apply {
                    moveTo(cx - sw / 2 + skew + sw * ins * 0.9, cy - sh / 2 + sh * ins); lineTo(cx + sw / 2 - sw * ins * 0.5, cy - sh / 2 + sh * ins)
                    lineTo(cx + sw / 2 - skew - sw * ins * 0.9, cy + sh / 2 - sh * ins); lineTo(cx - sw / 2 + sw * ins * 0.5, cy + sh / 2 - sh * ins); closePath()
                }
                if (pose == "flat") g.draw(inner) else {
                    g.fill(java.awt.geom.Ellipse2D.Double(cx + sw * 0.06, cy - sh * 0.28, sh * 0.26, sh * 0.26))
                }
            }
            else -> {
                val angle = when (pose) { "reverse-portrait" -> Math.PI; "landscape" -> -Math.PI / 2; "reverse-landscape" -> Math.PI / 2; else -> 0.0 }
                val at = AffineTransform().apply { translate(cx, cy); rotate(angle) }
                val old = g.transform
                g.transform(at)
                g.draw(body)
                g.draw(screen)
                // Speaker slot marks the top edge, so upright and upside down differ.
                g.draw(java.awt.geom.Line2D.Double(-w * 0.12, -h / 2 + h * 0.06, w * 0.12, -h / 2 + h * 0.06))
                g.transform = old
            }
        }
    }

    companion object {
        private val FG = JBColor(Color(0x5A5D63), Color(0xB4B8BF))
        private val DISABLED = JBColor(Color(0xBFC1C5), Color(0x5A5D63))
        private val ACCENT = JBColor(Color(0x3574F0), Color(0x548AF7))
        private val ACTIVE_BG = JBColor(Color(0xEDF3FF), Color(0x25324D))
        private val HOVER_BG = JBColor(Color(0xF2F3F5), Color(0x35373B))
        private val BORDER = JBColor(Color(0xD3D5DB), Color(0x4B4D52))
    }
}
