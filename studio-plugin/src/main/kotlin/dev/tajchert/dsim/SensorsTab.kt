package dev.tajchert.dsim

import com.intellij.icons.AllIcons
import com.intellij.openapi.project.Project
import com.intellij.ui.components.ActionLink
import com.intellij.ui.components.JBLabel
import com.intellij.ui.components.JBScrollPane
import com.intellij.ui.dsl.builder.AlignX
import com.intellij.ui.dsl.builder.panel
import com.intellij.util.ui.JBUI
import com.intellij.util.ui.UIUtil
import dev.tajchert.dsim.sensors.LuxScale
import dev.tajchert.dsim.sensors.PoseTile
import dev.tajchert.dsim.sensors.Poses
import dev.tajchert.dsim.sensors.SensorListParser
import java.awt.GridLayout
import java.awt.event.MouseAdapter
import java.awt.event.MouseEvent
import javax.swing.JButton
import javax.swing.JComponent
import javax.swing.JPanel
import javax.swing.JScrollPane
import javax.swing.JSlider
import javax.swing.ScrollPaneConstants

/** Device pose, live accelerometer/gyroscope/light values, and a light-level control. */
class SensorsTab(private val project: Project, private val controller: DsimController) : DsimTab {
    override val title = "Sensors"
    override val icon = AllIcons.Debugger.Db_watch

    private val tilesPanel = JPanel(GridLayout(0, 3, JBUI.scale(6), JBUI.scale(6)))
    private var tiles = emptyList<PoseTile>()
    private var tileKey = emptyList<String>()
    private val resetLink = ActionLink("Reset to upright") { setPose("reset") }
    private val poseHint = hint("")

    private val valueLabels = linkedMapOf(
        "accelerometer" to List(3) { valueLabel() },
        "gyroscope" to List(3) { valueLabel() },
    )
    private val lightValue = valueLabel()
    private val noApp = hint("Start the app to see live sensor values. The pose is saved and applied when it starts.")

    private val slider = JSlider(0, LuxScale.STEPS, LuxScale.toPos(300.0))
    private val sliderLabel = JBLabel(LuxScale.label(300))
    private val presetButtons = LuxScale.presets.map { (name, lux) ->
        JButton(name).apply {
            toolTipText = LuxScale.label(lux)
            addActionListener { sendLight(lux, moveSlider = true) }
        }
    }

    private var inFlight = false
    private var lastFetch = 0L
    private var running = false
    private var lightTouched = false

    override val component: JComponent

    init {
        slider.addChangeListener {
            sliderLabel.text = LuxScale.label(LuxScale.toLux(slider.value))
            lightTouched = true
        }
        slider.addMouseListener(object : MouseAdapter() {
            override fun mouseReleased(e: MouseEvent) = sendLight(LuxScale.toLux(slider.value), moveSlider = false)
        })
        slider.addKeyListener(object : java.awt.event.KeyAdapter() {
            override fun keyReleased(e: java.awt.event.KeyEvent) = sendLight(LuxScale.toLux(slider.value), moveSlider = false)
        })
        slider.toolTipText = "Light level, logarithmic scale (0 to ${LuxScale.MAX_LUX} lux)"

        val presets = JPanel(GridLayout(0, 3, JBUI.scale(4), JBUI.scale(4))).apply { presetButtons.forEach { add(it) } }

        val content = panel {
            group("Device pose") {
                row { cell(tilesPanel).align(AlignX.FILL) }
                row { cell(resetLink); cell(poseHint).align(AlignX.RIGHT) }
                row { comment("Saved: droidsim applies the pose every time the app starts.") }
            }
            group("Live values") {
                row { cell(noApp).align(AlignX.FILL) }
                row { cell(valuesTable()).align(AlignX.FILL) }
            }
            group("Light") {
                row { cell(slider).align(AlignX.FILL); cell(sliderLabel) }
                row { cell(presets).align(AlignX.FILL) }
                row { comment("Sensor values are not saved. They reset when the app restarts.") }
            }
        }.apply { border = JBUI.Borders.empty(0, 4) }
        component = JBScrollPane(content, ScrollPaneConstants.VERTICAL_SCROLLBAR_AS_NEEDED, ScrollPaneConstants.HORIZONTAL_SCROLLBAR_NEVER)
            .apply { border = JBUI.Borders.empty(); viewportBorder = null }
        applyEnabled(false)
    }

    private fun valuesTable(): JComponent {
        val p = JPanel(GridLayout(0, 4, JBUI.scale(8), JBUI.scale(3)))
        p.add(JBLabel(""))
        listOf("x", "y", "z").forEach { p.add(JBLabel(it, javax.swing.SwingConstants.RIGHT).apply { foreground = UIUtil.getContextHelpForeground() }) }
        p.add(JBLabel("Accel (m/s²)").apply { toolTipText = "Accelerometer" })
        valueLabels.getValue("accelerometer").forEach { p.add(it) }
        p.add(JBLabel("Gyro (rad/s)").apply { toolTipText = "Gyroscope" })
        valueLabels.getValue("gyroscope").forEach { p.add(it) }
        p.add(JBLabel("Light (lux)"))
        p.add(lightValue); p.add(JBLabel("")); p.add(JBLabel(""))
        return p
    }

    private fun valueLabel() = JBLabel("-", javax.swing.SwingConstants.RIGHT).apply {
        font = java.awt.Font(java.awt.Font.MONOSPACED, java.awt.Font.PLAIN, UIUtil.getLabelFont().size)
    }

    private fun hint(text: String) = JBLabel(text).apply { foreground = UIUtil.getContextHelpForeground(); font = JBUI.Fonts.smallFont() }

    private fun setPose(name: String) {
        controller.run("sensor", "pose", name, onSuccess = { fetchSensors(force = true) })
    }

    private fun sendLight(lux: Int, moveSlider: Boolean) {
        if (!running) return
        if (moveSlider) slider.value = LuxScale.toPos(lux.toDouble())
        controller.run("sensor", "set", "light", lux.toString(), onSuccess = { fetchSensors(force = true) })
    }

    private fun fetchSensors(force: Boolean = false) {
        if (inFlight || !running) return
        val now = System.currentTimeMillis()
        if (!force && now - lastFetch < 1900) return
        inFlight = true
        lastFetch = now
        controller.run("sensor", "list", onError = { inFlight = false }, onSuccess = { out ->
            inFlight = false
            showValues(SensorListParser.parse(out))
        })
    }

    private fun showValues(m: Map<String, dev.tajchert.dsim.sensors.SensorReading>) {
        for ((name, labels) in valueLabels) {
            val v = m[name]?.values
            labels.forEachIndexed { i, l -> l.text = v?.getOrNull(i)?.let(SensorListParser::format) ?: "-" }
        }
        val light = m["light"]?.values?.firstOrNull()
        lightValue.text = light?.let { if (it >= 100) it.toInt().toString() else SensorListParser.format(it) } ?: "-"
        if (light != null && !slider.valueIsAdjusting && !slider.hasFocus()) {
            slider.value = LuxScale.toPos(light)
            sliderLabel.text = LuxScale.label(light.toInt())
        }
    }

    private fun applyEnabled(appRunning: Boolean) {
        running = appRunning
        slider.isEnabled = appRunning
        presetButtons.forEach { it.isEnabled = appRunning }
        noApp.isVisible = !appRunning
        if (!appRunning) {
            valueLabels.values.flatten().forEach { it.text = "-" }
            lightValue.text = "-"
        }
    }

    private fun rebuildTiles(poses: List<String>) {
        if (poses == tileKey) return
        tileKey = poses
        tilesPanel.removeAll()
        tiles = poses.map { p -> PoseTile(p) { setPose(it) }.also { tilesPanel.add(it) } }
        tilesPanel.revalidate(); tilesPanel.repaint()
    }

    override fun update(snapshot: DsimSnapshot, device: DeviceState?) {
        rebuildTiles(snapshot.poses.ifEmpty { listOf("portrait", "reverse-portrait", "landscape", "reverse-landscape", "flat", "face-down") })
        val active = Poses.active(device?.settings?.pose)
        tiles.forEach { it.active = it.pose == active; it.isEnabled = device != null }
        resetLink.isEnabled = device != null && device.settings.pose != null
        poseHint.text = if (device?.settings?.pose == null) "Default" else "Saved"
        val appRunning = device?.appRunning == true
        if (appRunning != running) applyEnabled(appRunning)
        if (component.isShowing) fetchSensors()
    }
}
