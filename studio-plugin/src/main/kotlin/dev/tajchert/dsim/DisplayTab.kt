package dev.tajchert.dsim

import com.intellij.icons.AllIcons
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.IconLoader
import com.intellij.ui.components.ActionLink
import com.intellij.ui.components.JBLabel
import com.intellij.ui.components.JBScrollPane
import com.intellij.ui.components.JBTextField
import com.intellij.ui.dsl.builder.AlignX
import com.intellij.ui.dsl.builder.panel
import com.intellij.util.ui.JBUI
import com.intellij.util.ui.NamedColorUtil
import com.intellij.util.ui.UIUtil
import dev.tajchert.dsim.display.CustomSize
import dev.tajchert.dsim.display.DisplayLogic
import dev.tajchert.dsim.display.NightMode
import dev.tajchert.dsim.display.PillGroup
import dev.tajchert.dsim.display.PresetCard
import dev.tajchert.dsim.display.SizeUnit
import java.awt.GridLayout
import java.awt.event.KeyAdapter
import java.awt.event.KeyEvent
import javax.swing.JButton
import javax.swing.JComponent
import javax.swing.event.DocumentEvent
import javax.swing.event.DocumentListener
import javax.swing.JPanel
import javax.swing.ScrollPaneConstants

/** Screen size presets, custom size, rotation and theme of the selected device. */
class DisplayTab(private val project: Project, private val controller: DsimController) : DsimTab {
    override val title = "Display"
    override val icon = AllIcons.Actions.PreviewDetails

    private var snapshot = DsimSnapshot.EMPTY
    private var device: DeviceState? = null
    private var cardsKey = ""
    private var unit = SizeUnit.DP
    private var dirty = false
    private var updating = false

    private val liveLabel = JBLabel().apply { setAllowAutoWrapping(true); setCopyable(false) }
    private val savedLabel = JBLabel().apply { setAllowAutoWrapping(true); foreground = UIUtil.getContextHelpForeground() }
    // An empty GridLayout reports a negative height (one gap of -6), which breaks the UI DSL: clamp it.
    private val cardGrid = object : JPanel(GridLayout(0, 2, JBUI.scale(6), JBUI.scale(6))) {
        override fun getPreferredSize() = super.getPreferredSize().let { java.awt.Dimension(maxOf(0, it.width), maxOf(0, it.height)) }
        override fun getMinimumSize() = super.getMinimumSize().let { java.awt.Dimension(maxOf(0, it.width), maxOf(0, it.height)) }
    }.apply { isOpaque = false }
    private var cards = emptyList<PresetCard>()

    private val widthField = JBTextField(5).apply { emptyText.text = "Width"; toolTipText = "Width" }
    private val heightField = JBTextField(5).apply { emptyText.text = "Height"; toolTipText = "Height" }
    private val applyButton = JButton("Apply").apply { toolTipText = "Apply the custom size (Enter)" }
    private val errorLabel = JBLabel().apply { foreground = NamedColorUtil.getErrorForeground(); isVisible = false }
    private val unitPills = PillGroup(SizeUnit.values().map { it.label to it }, 2) { onUnitPicked(it) }

    private val rotateLeft = JButton("Rotate left", ICON_LEFT).apply { toolTipText = "Rotate the display 90° counterclockwise" }
    private val rotateRight = JButton("Rotate right", ICON_RIGHT).apply { toolTipText = "Rotate the display 90° clockwise" }
    private val rotationPills = PillGroup(
        listOf(0, 90, 180, 270).map { DisplayLogic.rotationLabel(it) to it }, 2,
    ) { controller.run("rotate", it.toString()) }
    private val themePills = PillGroup(NightMode.values().map { it.label to it }, 3) { controller.run("night", it.arg) }

    private val resizeLink = ActionLink("Reset size") { controller.run("size", "reset") }
    private val rotateLink = ActionLink("Reset rotation") { controller.run("rotate", "reset") }
    private val themeLink = ActionLink("Reset theme") { controller.run("night", "reset") }

    private val content: JComponent = panel {
        row { cell(liveLabel).align(AlignX.FILL) }
        row { cell(savedLabel).align(AlignX.FILL) }
        group("Screen size") {
            row { cell(cardGrid).align(AlignX.FILL) }
            row("Custom size:") {}.bottomGap(com.intellij.ui.dsl.builder.BottomGap.NONE)
            row {
                cell(widthField)
                label("×")
                cell(heightField)
                cell(applyButton)
            }
            row { cell(unitPills) ; comment("dp keeps the density, px is exact") }
            row { cell(errorLabel).align(AlignX.FILL) }
            row { cell(resizeLink) }
        }
        group("Rotation") {
            row { cell(rotateLeft); cell(rotateRight) }
            row { cell(rotationPills).align(AlignX.FILL) }
            row { cell(rotateLink) }
        }
        group("Theme") {
            row { cell(themePills).align(AlignX.FILL) }
            row { cell(themeLink) }
        }
    }.apply { border = JBUI.Borders.empty(8, 12, 12, 12) }

    override val component: JComponent = JBScrollPane(content).apply {
        border = JBUI.Borders.empty()
        horizontalScrollBarPolicy = ScrollPaneConstants.HORIZONTAL_SCROLLBAR_NEVER
    }

    init {
        val docListener = object : DocumentListener {
            override fun insertUpdate(e: DocumentEvent) = edited()
            override fun removeUpdate(e: DocumentEvent) = edited()
            override fun changedUpdate(e: DocumentEvent) = edited()
        }
        widthField.document.addDocumentListener(docListener)
        heightField.document.addDocumentListener(docListener)
        val enter = object : KeyAdapter() {
            override fun keyPressed(e: KeyEvent) { if (e.keyCode == KeyEvent.VK_ENTER) applyCustom() }
        }
        widthField.addKeyListener(enter)
        heightField.addKeyListener(enter)
        applyButton.addActionListener { applyCustom() }
        rotateLeft.addActionListener { controller.run("rotate", "left") }
        rotateRight.addActionListener { controller.run("rotate", "right") }
        unitPills.setSelected(unit)
        applyButton.isEnabled = false
    }

    private fun dpi() = device?.live?.display?.densityDpi ?: DisplayLogic.DEFAULT_DPI

    private fun edited() {
        if (updating) return
        dirty = true
        validateInput()
    }

    /** Returns the parsed input and shows or clears the inline error. */
    private fun validateInput(): CustomSize {
        val r = DisplayLogic.parseCustom(widthField.text, heightField.text, unit, dpi())
        errorLabel.text = (r as? CustomSize.Invalid)?.message ?: ""
        errorLabel.isVisible = r is CustomSize.Invalid
        applyButton.isEnabled = r is CustomSize.Valid && device != null
        return r
    }

    private fun applyCustom() {
        val r = validateInput() as? CustomSize.Valid ?: return
        if (device == null) return
        dirty = false
        controller.run("size", r.arg)
    }

    private fun onUnitPicked(picked: SizeUnit) {
        if (picked == unit) return
        val old = unit
        val w = widthField.text.trim().toIntOrNull()
        val h = heightField.text.trim().toIntOrNull()
        unit = picked
        unitPills.setSelected(picked)
        updating = true
        try {
            if (w != null && h != null) {
                val d = dpi()
                fun conv(v: Int) = if (old == SizeUnit.DP) DisplayLogic.dpToPx(v, d) else DisplayLogic.pxToDp(v, d)
                widthField.text = conv(w).toString()
                heightField.text = conv(h).toString()
            }
        } finally { updating = false }
        if (w == null || h == null) dirty = false
        validateInput()
    }

    override fun update(snapshot: DsimSnapshot, device: DeviceState?) {
        this.snapshot = snapshot
        this.device = device
        val enabled = device != null
        UIUtil.setEnabled(content, enabled, true)
        val live = device?.live?.display
        val saved = device?.settings

        liveLabel.text = when {
            device == null -> "No device selected"
            live != null -> DisplayLogic.liveLine(live)
            else -> "No app running: showing saved settings"
        }
        val summary = saved?.let { DisplayLogic.savedSummary(it, snapshot.presets, dpi()) }
        savedLabel.text = if (device == null) "" else "Saved: ${summary ?: "nothing, device defaults"}"

        rebuildCards(snapshot.presets)
        val active = DisplayLogic.activePreset(snapshot.presets, live, saved?.size, dpi())
        cards.forEach { it.active = it.presetName == active; it.isEnabled = enabled }

        rotationPills.setSelected(if (saved == null) null else DisplayLogic.effectiveRotation(live, saved))
        themePills.setSelected(saved?.let { DisplayLogic.effectiveNight(device.live?.night, it) })

        refillCustomFields(live, saved?.size)
        validateInput()
    }

    private fun rebuildCards(presets: List<SizePreset>) {
        val key = presets.joinToString("|") { "${it.name}:${it.widthPx}x${it.heightPx}@${it.dpi}" }
        if (key == cardsKey) return
        cardsKey = key
        cardGrid.removeAll()
        cards = presets.map { p ->
            PresetCard(p.name, DisplayLogic.presetTitle(p.name), DisplayLogic.presetDpLabel(p), p.widthPx, p.heightPx) {
                controller.run("size", p.name)
            }.also { cardGrid.add(it) }
        }
        cardGrid.revalidate()
        cardGrid.repaint()
    }

    /** Shows the current size (rotation 0) unless the user is typing or has unsent input. */
    private fun refillCustomFields(live: LiveDisplay?, savedSize: List<Int>?) {
        if (dirty || widthField.hasFocus() || heightField.hasFocus()) return
        val px: Pair<Int, Int>? = when {
            live != null && live.width > 0 -> DisplayLogic.naturalSize(live.width, live.height, live.rotation)
            savedSize != null && savedSize.size == 2 -> savedSize[0] to savedSize[1]
            else -> null
        }
        updating = true
        try {
            if (px == null) {
                widthField.text = ""; heightField.text = ""
            } else {
                val d = dpi()
                val (w, h) = if (unit == SizeUnit.DP) DisplayLogic.pxToDp(px.first, d) to DisplayLogic.pxToDp(px.second, d) else px
                widthField.text = w.toString()
                heightField.text = h.toString()
            }
        } finally { updating = false }
    }

    private companion object {
        val ICON = DisplayTab::class.java
        val ICON_LEFT = IconLoader.getIcon("/icons/display/rotateLeft.svg", ICON)
        val ICON_RIGHT = IconLoader.getIcon("/icons/display/rotateRight.svg", ICON)
    }
}
