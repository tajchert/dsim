package dev.tajchert.dsim

import com.intellij.icons.AllIcons
import com.intellij.openapi.fileChooser.FileChooserFactory
import com.intellij.openapi.fileEditor.FileEditorManager
import com.intellij.openapi.fileChooser.FileSaverDescriptor
import com.intellij.openapi.ide.CopyPasteManager
import com.intellij.openapi.project.Project
import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.ui.components.JBLabel
import com.intellij.ui.components.JBScrollPane
import com.intellij.ui.components.JBTextField
import com.intellij.ui.dsl.builder.AlignX
import com.intellij.ui.dsl.builder.panel
import com.intellij.util.ui.JBUI
import com.intellij.util.ui.UIUtil
import dev.tajchert.dsim.keys.DPad
import dev.tajchert.dsim.keys.KeySpec
import dev.tajchert.dsim.keys.KeySpecs
import dev.tajchert.dsim.keys.TextHistory
import java.awt.GridLayout
import java.awt.Image
import java.awt.datatransfer.DataFlavor
import java.awt.datatransfer.Transferable
import java.awt.datatransfer.UnsupportedFlavorException
import java.io.File
import javax.imageio.ImageIO
import javax.swing.Icon
import javax.swing.JButton
import javax.swing.JComponent
import javax.swing.JPanel
import javax.swing.ScrollPaneConstants

/** Hardware keys, D-pad, text typing and screenshots for the running app. */
class KeysTab(private val project: Project, private val controller: DsimController) : DsimTab {
    override val title = "Keys"
    override val icon = AllIcons.General.Keyboard

    private val gated = mutableListOf<JComponent>()
    private val noApp = JBLabel("Start the app to send keys, type text or take screenshots.").apply {
        foreground = UIUtil.getContextHelpForeground(); font = JBUI.Fonts.smallFont()
    }
    private val textField = JBTextField(8).apply { emptyText.text = "Text to type into the focused field" }
    private val history = TextHistory()
    private var lastShot: File? = null
    private lateinit var copyButton: JButton
    private lateinit var saveButton: JButton
    private lateinit var shotButton: JButton
    private var running = false

    override val component: JComponent

    init {
        val content = panel {
            group("Navigation") {
                row { cell(keyGrid(KeySpecs.navigation, 2) { navIcon(it) }).align(AlignX.FILL) }
            }
            group("D-pad") {
                row {
                    cell(gate(DPad { send(it) }).also { it.toolTipText = null }).align(AlignX.CENTER)
                }
                row { comment("Click, or focus it and use the arrow keys, Enter or Space.") }
            }
            group("Keys") {
                row { cell(keyGrid(KeySpecs.editing, 2)).align(AlignX.FILL) }
                row { cell(keyGrid(KeySpecs.hardware, 2)).align(AlignX.FILL) }
            }
            group("Type text") {
                row {
                    val historyButton = gate(JButton(AllIcons.Actions.SearchWithHistory).apply {
                        toolTipText = "Recent texts"
                        putClientProperty("JButton.buttonType", "borderless")
                        addActionListener { showHistory(this) }
                    })
                    val line = JPanel(java.awt.BorderLayout(JBUI.scale(4), 0)).apply {
                        isOpaque = false
                        add(gate(textField), java.awt.BorderLayout.CENTER)
                        add(historyButton, java.awt.BorderLayout.EAST)
                    }
                    cell(line).align(AlignX.FILL).resizableColumn()
                }
                row { comment("Press Enter to type it into the focused field of the app.") }
            }
            group("Screenshot") {
                row {
                    shotButton = JButton("Take screenshot", AllIcons.Actions.Dump).also { gate(it); it.addActionListener { screenshot() } }
                    cell(shotButton)
                }
                row {
                    copyButton = JButton("Copy").also { it.toolTipText = "Copy the last screenshot to the clipboard"; it.addActionListener { copyShot() } }
                    cell(copyButton)
                    saveButton = JButton("Save as...").also { it.toolTipText = "Save the last screenshot to a file"; it.addActionListener { saveShot() } }
                    cell(saveButton)
                }
                row { comment("Opens in an editor tab.") }
            }
        }.apply { border = JBUI.Borders.empty(0, 4) }

        // The hint sits above everything; wrap in a column.
        val wrapper = object : JPanel(java.awt.BorderLayout()), javax.swing.Scrollable {
            override fun getPreferredScrollableViewportSize() = preferredSize
            override fun getScrollableUnitIncrement(r: java.awt.Rectangle, o: Int, d: Int) = JBUI.scale(16)
            override fun getScrollableBlockIncrement(r: java.awt.Rectangle, o: Int, d: Int) = r.height
            override fun getScrollableTracksViewportWidth() = true
            override fun getScrollableTracksViewportHeight() = false
        }
        wrapper.add(JPanel(java.awt.BorderLayout()).apply { border = JBUI.Borders.empty(6, 14, 0, 8); add(noApp) }, java.awt.BorderLayout.NORTH)
        wrapper.add(content, java.awt.BorderLayout.CENTER)
        component = JBScrollPane(wrapper, ScrollPaneConstants.VERTICAL_SCROLLBAR_AS_NEEDED, ScrollPaneConstants.HORIZONTAL_SCROLLBAR_NEVER)
            .apply { border = JBUI.Borders.empty(); viewportBorder = null }

        textField.addActionListener { sendText() }
        copyButton.isEnabled = false
        saveButton.isEnabled = false
        applyEnabled(false)
    }

    private fun <T : JComponent> gate(c: T): T { gated += c; return c }

    private fun keyGrid(keys: List<KeySpec>, cols: Int, iconFor: (KeySpec) -> Icon? = { null }): JPanel =
        object : JPanel(GridLayout(0, cols, JBUI.scale(4), JBUI.scale(4))) {
            // Fill whatever width the tool window has; GridLayout splits it evenly.
            override fun getPreferredSize() = super.getPreferredSize().also { it.width = JBUI.scale(120) }
            override fun getMinimumSize() = preferredSize
        }.apply {
            keys.forEach { k ->
                add(gate(JButton(k.label, iconFor(k)).apply {
                    toolTipText = k.tooltip
                    margin = JBUI.insets(2, 4)
                    iconTextGap = JBUI.scale(3)
                    addActionListener { send(k) }
                }))
            }
        }

    private fun navIcon(k: KeySpec): Icon? = when (k.code) {
        "BACK" -> AllIcons.Actions.Back
        "HOME" -> AllIcons.Nodes.HomeFolder
        "APP_SWITCH" -> AllIcons.Actions.SwapPanels
        "MENU" -> AllIcons.Actions.More
        else -> null
    }


    private fun send(k: KeySpec) {
        if (running) controller.run("key", k.code)
    }

    private fun sendText() {
        val t = textField.text
        if (t.isEmpty() || !running) return
        history.add(t)
        textField.text = ""
        controller.run("type", t)
    }

    private fun showHistory(anchor: JComponent) {
        val menu = com.intellij.openapi.ui.JBPopupMenu()
        val items = history.entries
        if (items.isEmpty()) menu.add(javax.swing.JMenuItem("No history yet").apply { isEnabled = false })
        items.forEach { t ->
            menu.add(javax.swing.JMenuItem(if (t.length > 40) t.take(40) + "..." else t).apply {
                addActionListener { textField.text = t; textField.requestFocusInWindow() }
            })
        }
        menu.show(anchor, 0, anchor.height)
    }

    private fun screenshot() {
        val file = File.createTempFile("dsim-shot-", ".png").also { it.deleteOnExit() }
        shotButton.isEnabled = false
        controller.run("shot", file.absolutePath, onError = {
            shotButton.isEnabled = running
            controller.notify("Screenshot failed: $it", com.intellij.notification.NotificationType.ERROR)
        }, onSuccess = {
            shotButton.isEnabled = running
            lastShot = file
            copyButton.isEnabled = true; saveButton.isEnabled = true
            LocalFileSystem.getInstance().refreshAndFindFileByIoFile(file)?.let {
                FileEditorManager.getInstance(project).openFile(it, true)
            }
        })
    }

    private fun copyShot() {
        val f = lastShot ?: return
        val img = runCatching { ImageIO.read(f) }.getOrNull() ?: return controller.notify("Cannot read the screenshot", com.intellij.notification.NotificationType.WARNING)
        CopyPasteManager.getInstance().setContents(object : Transferable {
            override fun getTransferDataFlavors() = arrayOf(DataFlavor.imageFlavor)
            override fun isDataFlavorSupported(flavor: DataFlavor) = flavor == DataFlavor.imageFlavor
            override fun getTransferData(flavor: DataFlavor): Any =
                if (flavor == DataFlavor.imageFlavor) img as Image else throw UnsupportedFlavorException(flavor)
        })
        controller.notify("Screenshot copied to the clipboard")
    }

    private fun saveShot() {
        val f = lastShot ?: return
        val dialog = FileChooserFactory.getInstance().createSaveFileDialog(FileSaverDescriptor("Save Screenshot", "", "png"), project)
        val target = dialog.save(null as com.intellij.openapi.vfs.VirtualFile?, "screenshot.png") ?: return
        runCatching { f.copyTo(target.file, overwrite = true) }
            .onSuccess { controller.notify("Saved ${target.file.name}") }
            .onFailure { controller.notify("Cannot save: ${it.message}", com.intellij.notification.NotificationType.ERROR) }
    }

    private fun applyEnabled(appRunning: Boolean) {
        running = appRunning
        gated.forEach { it.isEnabled = appRunning }
        noApp.isVisible = !appRunning
    }

    override fun update(snapshot: DsimSnapshot, device: DeviceState?) {
        val r = device?.appRunning == true
        if (r != running) applyEnabled(r)
    }
}
