package dev.tajchert.dsim.keys

import com.intellij.ui.JBColor
import com.intellij.util.ui.JBUI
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
import java.awt.geom.Area
import java.awt.geom.Ellipse2D
import java.awt.geom.Path2D
import javax.swing.JComponent
import kotlin.math.atan2
import kotlin.math.hypot

/** Round D-pad: four wedges plus a centre button. Arrow keys and Enter/Space work when focused. */
class DPad(private val onKey: (KeySpec) -> Unit) : JComponent() {
    private enum class Zone(val spec: KeySpec) {
        UP(KeySpecs.dpadUp), RIGHT(KeySpecs.dpadRight), DOWN(KeySpecs.dpadDown), LEFT(KeySpecs.dpadLeft), CENTER(KeySpecs.dpadCenter)
    }

    private var hover: Zone? = null
    private var pressed: Zone? = null

    init {
        isFocusable = true
        addMouseMotionListener(object : MouseAdapter() {
            override fun mouseMoved(e: MouseEvent) = setHover(zoneAt(e.x, e.y))
        })
        addMouseListener(object : MouseAdapter() {
            override fun mouseExited(e: MouseEvent) = setHover(null)
            override fun mousePressed(e: MouseEvent) {
                if (!isEnabled) return
                requestFocusInWindow(); pressed = zoneAt(e.x, e.y); repaint()
            }
            override fun mouseReleased(e: MouseEvent) {
                val z = pressed; pressed = null; repaint()
                if (isEnabled && z != null && z == zoneAt(e.x, e.y)) onKey(z.spec)
            }
        })
        addKeyListener(object : KeyAdapter() {
            override fun keyPressed(e: KeyEvent) {
                if (!isEnabled) return
                val z = when (e.keyCode) {
                    KeyEvent.VK_UP -> Zone.UP; KeyEvent.VK_DOWN -> Zone.DOWN
                    KeyEvent.VK_LEFT -> Zone.LEFT; KeyEvent.VK_RIGHT -> Zone.RIGHT
                    KeyEvent.VK_ENTER, KeyEvent.VK_SPACE -> Zone.CENTER
                    else -> return
                }
                e.consume(); onKey(z.spec)
            }
        })
        addFocusListener(object : FocusAdapter() {
            override fun focusGained(e: FocusEvent) = repaint()
            override fun focusLost(e: FocusEvent) = repaint()
        })
        focusTraversalKeysEnabled = true
    }


    override fun getAccessibleContext(): javax.accessibility.AccessibleContext {
        if (accessibleContext == null) {
            accessibleContext = object : AccessibleJComponent() {
                override fun getAccessibleRole() = javax.accessibility.AccessibleRole.PUSH_BUTTON
            }.also { it.accessibleName = "D-pad" }
        }
        return accessibleContext
    }

    override fun getPreferredSize() = Dimension(JBUI.scale(132), JBUI.scale(132))
    override fun getMinimumSize() = Dimension(JBUI.scale(100), JBUI.scale(100))

    private fun setHover(z: Zone?) {
        if (hover != z) {
            hover = z
            toolTipText = z?.spec?.tooltip
            repaint()
        }
    }

    private fun diameter() = Math.min(width, height) - 4
    private fun zoneAt(x: Int, y: Int): Zone? {
        val dx = x - width / 2.0; val dy = y - height / 2.0
        val r = hypot(dx, dy); val d = diameter() / 2.0
        if (r > d) return null
        if (r < d * 0.34) return Zone.CENTER
        val a = Math.toDegrees(atan2(dy, dx))   // 0 = right, 90 = down
        return when {
            a >= -135 && a < -45 -> Zone.UP
            a >= -45 && a < 45 -> Zone.RIGHT
            a >= 45 && a < 135 -> Zone.DOWN
            else -> Zone.LEFT
        }
    }

    override fun paintComponent(g0: Graphics) {
        val g = g0.create() as Graphics2D
        try {
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
            val d = diameter().toDouble(); val cx = width / 2.0; val cy = height / 2.0
            val outer = Ellipse2D.Double(cx - d / 2, cy - d / 2, d, d)
            val inner = Ellipse2D.Double(cx - d * 0.34, cy - d * 0.34, d * 0.68, d * 0.68)
            val ring = Area(outer).apply { subtract(Area(inner)) }
            g.color = if (isEnabled) FILL else FILL_OFF
            g.fill(outer)
            // Wedges: fill the hovered/pressed one.
            Zone.values().filter { it != Zone.CENTER }.forEach { z ->
                val sel = isEnabled && (pressed == z || (pressed == null && hover == z))
                if (sel) {
                    val start = when (z) { Zone.UP -> 45.0; Zone.LEFT -> 135.0; Zone.DOWN -> 225.0; else -> 315.0 }
                    val wedge = Area(java.awt.geom.Arc2D.Double(cx - d / 2, cy - d / 2, d, d, start, 90.0, java.awt.geom.Arc2D.PIE))
                    wedge.intersect(ring)
                    g.color = if (pressed == z) PRESSED else HOVER; g.fill(wedge)
                }
            }
            val cSel = isEnabled && (pressed == Zone.CENTER || (pressed == null && hover == Zone.CENTER))
            g.color = if (!isEnabled) FILL_OFF else if (cSel) (if (pressed == Zone.CENTER) PRESSED else HOVER) else CENTER_FILL
            g.fill(inner)
            g.color = LINE; g.stroke = BasicStroke(1f)
            g.draw(outer); g.draw(inner)
            // Diagonal dividers.
            val k = Math.sqrt(0.5)
            for (s in listOf(-1.0 to -1.0, 1.0 to -1.0)) {
                g.draw(java.awt.geom.Line2D.Double(cx + s.first * d * 0.34 * k, cy + s.second * d * 0.34 * k, cx + s.first * d / 2 * k, cy + s.second * d / 2 * k))
                g.draw(java.awt.geom.Line2D.Double(cx - s.first * d * 0.34 * k, cy - s.second * d * 0.34 * k, cx - s.first * d / 2 * k, cy - s.second * d / 2 * k))
            }
            // Arrows.
            g.color = if (isEnabled) ARROW else LINE
            val a = d * 0.07; val off = d * 0.42
            fun tri(px: Double, py: Double, dx: Double, dy: Double) {
                val p = Path2D.Double()
                p.moveTo(px + dx * a, py + dy * a)
                p.lineTo(px - dy * a - dx * a, py + dx * a - dy * a)
                p.lineTo(px + dy * a - dx * a, py - dx * a - dy * a)
                p.closePath(); g.fill(p)
            }
            tri(cx, cy - off, 0.0, -1.0); tri(cx, cy + off, 0.0, 1.0)
            tri(cx - off, cy, -1.0, 0.0); tri(cx + off, cy, 1.0, 0.0)
            g.fill(Ellipse2D.Double(cx - d * 0.07, cy - d * 0.07, d * 0.14, d * 0.14))
            if (isFocusOwner) {
                g.color = FOCUS; g.stroke = BasicStroke(JBUI.scale(2).toFloat())
                g.draw(Ellipse2D.Double(cx - d / 2 - 1, cy - d / 2 - 1, d + 2, d + 2))
            }
        } finally {
            g.dispose()
        }
    }

    companion object {
        private val FILL = JBColor(Color(0xF7F8FA), Color(0x2B2D30))
        private val FILL_OFF = JBColor(Color(0xF2F3F5), Color(0x2B2D30))
        private val CENTER_FILL = JBColor(Color(0xFFFFFF), Color(0x393B40))
        private val HOVER = JBColor(Color(0xDFE1E5), Color(0x4E5157))
        private val PRESSED = JBColor(Color(0xC9CCD6), Color(0x5F6269))
        private val LINE = JBColor(Color(0xC9CCD6), Color(0x4E5157))
        private val ARROW = JBColor(Color(0x6C707E), Color(0xCED0D6))
        private val FOCUS = JBColor(Color(0x3574F0), Color(0x548AF7))
    }
}
