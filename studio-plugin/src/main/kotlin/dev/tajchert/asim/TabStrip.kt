package dev.tajchert.asim

import com.intellij.util.ui.JBUI
import com.intellij.util.ui.UIUtil
import dev.tajchert.asim.display.DisplayColors
import dev.tajchert.asim.display.aa
import java.awt.BasicStroke
import java.awt.BorderLayout
import java.awt.CardLayout
import java.awt.Container
import java.awt.Cursor
import java.awt.Dimension
import java.awt.Graphics
import java.awt.LayoutManager
import java.awt.event.ComponentAdapter
import java.awt.event.ComponentEvent
import java.awt.event.FocusAdapter
import java.awt.event.FocusEvent
import java.awt.event.KeyAdapter
import java.awt.event.KeyEvent
import java.awt.event.MouseAdapter
import java.awt.event.MouseEvent
import java.awt.geom.RoundRectangle2D
import javax.accessibility.AccessibleContext
import javax.accessibility.AccessibleRole
import javax.swing.Icon
import javax.swing.JComponent
import javax.swing.JPanel

/**
 * The tool window's tabs. A narrow tool window wraps them into balanced rows (3 + 2 at 360 px) that keep reading
 * order and never move when a tab is selected (a JTabbedPane reorders its rows on every click).
 */
class TabStrip(private val tabs: List<AsimTab>) : JPanel(BorderLayout()) {
    private val cards = CardLayout()
    private val content = JPanel(cards)
    private val buttons = tabs.mapIndexed { i, t -> TabButton(i, t.title, t.icon) }
    private val header = JPanel(BalancedRows()).apply {
        isOpaque = false
        border = JBUI.Borders.empty(2, 8, 6, 8)
        buttons.forEach(::add)
        addComponentListener(object : ComponentAdapter() {
            override fun componentResized(e: ComponentEvent) = revalidate() // row count depends on width
        })
    }

    val tabCount get() = tabs.size
    fun getTitleAt(i: Int) = tabs[i].title

    var selectedIndex = 0
        set(value) {
            if (value !in tabs.indices) return
            field = value
            cards.show(content, value.toString())
            buttons.forEach { it.repaint() }
        }

    init {
        tabs.forEachIndexed { i, t -> content.add(t.component, i.toString()) }
        add(JPanel(BorderLayout()).apply {
            add(header, BorderLayout.CENTER)
            add(com.intellij.ui.SeparatorComponent(0, com.intellij.ui.JBColor.border(), null), BorderLayout.SOUTH)
        }, BorderLayout.NORTH)
        add(content, BorderLayout.CENTER)
        selectedIndex = 0
    }

    private inner class TabButton(val index: Int, val label: String, val icon: Icon?) : JComponent() {
        private var hover = false

        init {
            isFocusable = true
            cursor = Cursor.getPredefinedCursor(Cursor.HAND_CURSOR)
            toolTipText = null
            addMouseListener(object : MouseAdapter() {
                override fun mouseEntered(e: MouseEvent) { hover = true; repaint() }
                override fun mouseExited(e: MouseEvent) { hover = false; repaint() }
                override fun mousePressed(e: MouseEvent) { selectedIndex = index }
            })
            addKeyListener(object : KeyAdapter() {
                override fun keyPressed(e: KeyEvent) {
                    when (e.keyCode) {
                        KeyEvent.VK_SPACE, KeyEvent.VK_ENTER -> selectedIndex = index
                        KeyEvent.VK_LEFT -> buttons.getOrNull(index - 1)?.let { it.requestFocusInWindow(); selectedIndex = it.index }
                        KeyEvent.VK_RIGHT -> buttons.getOrNull(index + 1)?.let { it.requestFocusInWindow(); selectedIndex = it.index }
                    }
                }
            })
            addFocusListener(object : FocusAdapter() {
                override fun focusGained(e: FocusEvent) = repaint()
                override fun focusLost(e: FocusEvent) = repaint()
            })
        }

        override fun getAccessibleContext(): AccessibleContext {
            if (accessibleContext == null) accessibleContext = object : AccessibleJComponent() {
                override fun getAccessibleRole() = AccessibleRole.PAGE_TAB
            }.also { it.accessibleName = label }
            return accessibleContext
        }

        private val gap get() = JBUI.scale(6)

        override fun getPreferredSize(): Dimension {
            val fm = getFontMetrics(font)
            val iw = icon?.let { it.iconWidth + gap } ?: 0
            return Dimension(iw + fm.stringWidth(label) + JBUI.scale(24), maxOf(fm.height, icon?.iconHeight ?: 0) + JBUI.scale(12))
        }

        override fun getMinimumSize() = Dimension(JBUI.scale(40), preferredSize.height)

        override fun paintComponent(g0: Graphics) {
            val g = g0.aa()
            try {
                val on = selectedIndex == index
                val arc = JBUI.scale(8).toDouble()
                val shape = RoundRectangle2D.Double(0.5, 0.5, width - 1.0, height - 1.0, arc, arc)
                when {
                    on -> {
                        g.color = DisplayColors.activeFill; g.fill(shape)
                        g.color = DisplayColors.activeBorder; g.stroke = BasicStroke(1f); g.draw(shape)
                    }
                    hover -> { g.color = DisplayColors.hoverFill; g.fill(shape) }
                }
                if (isFocusOwner && !on) {
                    g.color = DisplayColors.activeBorder
                    g.stroke = BasicStroke(JBUI.scale(1.5f))
                    g.draw(RoundRectangle2D.Double(1.5, 1.5, width - 3.0, height - 3.0, arc, arc))
                }
                g.font = font
                val fm = g.fontMetrics
                val iw = icon?.let { it.iconWidth + gap } ?: 0
                var x = (width - iw - fm.stringWidth(label)) / 2
                icon?.let { it.paintIcon(this, g, x, (height - it.iconHeight) / 2); x += iw }
                g.color = UIUtil.getLabelForeground()
                g.drawString(label, x, (height - fm.height) / 2 + fm.ascent)
            } finally { g.dispose() }
        }
    }

    /** Fewest rows that fit, tabs spread evenly over them; every row stretches to the full width. */
    private class BalancedRows : LayoutManager {
        private val hgap get() = JBUI.scale(4)
        private val vgap get() = JBUI.scale(4)

        private fun rows(parent: Container, width: Int): List<List<java.awt.Component>> {
            val items = parent.components.filter { it.isVisible }
            if (items.isEmpty()) return emptyList()
            val ins = parent.insets
            val avail = width - ins.left - ins.right
            val total = items.sumOf { it.preferredSize.width } + hgap * (items.size - 1)
            if (avail <= 0 || total <= avail) return listOf(items)
            val cell = items.maxOf { it.preferredSize.width }
            val cols = ((avail + hgap) / (cell + hgap)).coerceIn(1, items.size)
            val nRows = (items.size + cols - 1) / cols
            val perRow = (items.size + nRows - 1) / nRows
            return items.chunked(perRow)
        }

        override fun preferredLayoutSize(parent: Container): Dimension {
            val rows = rows(parent, parent.width)
            val ins = parent.insets
            val h = rows.sumOf { r -> r.maxOf { it.preferredSize.height } } + vgap * (rows.size - 1).coerceAtLeast(0)
            val w = rows.maxOfOrNull { r -> r.sumOf { it.preferredSize.width } + hgap * (r.size - 1) } ?: 0
            return Dimension(w + ins.left + ins.right, h + ins.top + ins.bottom)
        }

        override fun minimumLayoutSize(parent: Container) = Dimension(0, preferredLayoutSize(parent).height)

        override fun layoutContainer(parent: Container) {
            val ins = parent.insets
            val avail = parent.width - ins.left - ins.right
            var y = ins.top
            for (row in rows(parent, parent.width)) {
                val h = row.maxOf { it.preferredSize.height }
                val cellW = (avail - hgap * (row.size - 1)) / row.size
                row.forEachIndexed { i, c -> c.setBounds(ins.left + i * (cellW + hgap), y, cellW, h) }
                y += h + vgap
            }
        }

        override fun addLayoutComponent(name: String?, comp: java.awt.Component?) {}
        override fun removeLayoutComponent(comp: java.awt.Component?) {}
    }
}
