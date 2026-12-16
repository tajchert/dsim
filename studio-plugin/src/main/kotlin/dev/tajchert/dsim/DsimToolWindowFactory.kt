package dev.tajchert.dsim

import com.intellij.icons.AllIcons
import com.intellij.openapi.actionSystem.ActionUpdateThread
import com.intellij.openapi.actionSystem.AnAction
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.actionSystem.DefaultActionGroup
import com.intellij.openapi.options.ShowSettingsUtil
import com.intellij.openapi.project.DumbAware
import com.intellij.openapi.project.DumbAwareAction
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.ComboBox
import com.intellij.openapi.ui.Messages
import com.intellij.openapi.util.Disposer
import com.intellij.openapi.wm.ToolWindow
import com.intellij.openapi.wm.ToolWindowFactory
import com.intellij.openapi.wm.ex.ToolWindowManagerListener
import com.intellij.ui.ColoredListCellRenderer
import com.intellij.ui.JBColor
import com.intellij.ui.SimpleTextAttributes
import com.intellij.ui.components.JBLabel
import com.intellij.ui.components.JBPanelWithEmptyText
import com.intellij.ui.components.JBTabbedPane
import com.intellij.util.ui.JBUI
import com.intellij.util.ui.UIUtil
import java.awt.BorderLayout
import java.awt.CardLayout
import javax.swing.DefaultComboBoxModel
import javax.swing.JList
import javax.swing.JPanel

class DsimToolWindowFactory : ToolWindowFactory, DumbAware {
    override fun createToolWindowContent(project: Project, toolWindow: ToolWindow) {
        val controller = DsimController.getInstance(project)
        val panel = DsimPanel(project, controller)
        val content = toolWindow.contentManager.factory.createContent(panel, null, false)
        content.setDisposer(panel)
        toolWindow.contentManager.addContent(content)

        toolWindow.setTitleActions(listOf(
            action("Refresh", AllIcons.Actions.Refresh) { controller.refresh() },
            action("Start Device", AllIcons.Actions.Execute) {
                controller.run("studio", withPort = false, timeoutMs = 60_000) {
                    controller.notify("droidsim started. Pick “droidsim (127.0.0.1:5600)” and press Run.")
                }
            },
            action("Stop App", AllIcons.Actions.Suspend) { controller.run("stop-app") },
            action("Clear App Data", AllIcons.Actions.GC) { ClearAppData.start(project, controller) },
            action("Reset Device Settings", AllIcons.General.Reset) {
                val d = controller.selected ?: return@action
                if (Messages.showOkCancelDialog(project,
                        "Forget the saved location, size, rotation, dark theme and pose of ${d.serial} and restore defaults?",
                        "Reset droidsim Settings", "Reset", "Cancel", null) == Messages.OK) {
                    controller.run("device", "reset")
                }
            },
        ))
        toolWindow.setAdditionalGearActions(DefaultActionGroup(
            action("dsim Settings…", AllIcons.General.Settings) {
                ShowSettingsUtil.getInstance().showSettingsDialog(project, DsimConfigurable::class.java)
            },
        ))
        project.messageBus.connect(panel).subscribe(ToolWindowManagerListener.TOPIC, object : ToolWindowManagerListener {
            override fun toolWindowShown(tw: ToolWindow) {
                if (tw.id == DsimController.TOOL_WINDOW_ID) controller.refresh()
            }
        })
        controller.refresh()
    }

    private fun action(text: String, icon: javax.swing.Icon, block: (AnActionEvent) -> Unit): AnAction =
        object : DumbAwareAction(text, null, icon) {
            override fun actionPerformed(e: AnActionEvent) = block(e)
            override fun getActionUpdateThread() = ActionUpdateThread.BGT
        }
}

/** Header (device picker + status) above the tabs; an empty state when no device runs. */
class DsimPanel(private val project: Project, private val controller: DsimController) : JPanel(CardLayout()), com.intellij.openapi.Disposable {
    private val tabs = DsimTabs.create(project, controller)
    private val devices = DefaultComboBoxModel<DeviceState>()
    private val picker = ComboBox(devices).apply {
        renderer = object : ColoredListCellRenderer<DeviceState>() {
            override fun customizeCellRenderer(list: JList<out DeviceState>, value: DeviceState?, index: Int,
                                               selected: Boolean, hasFocus: Boolean) {
                if (value == null) return
                icon = if (value.appRunning) AllIcons.RunConfigurations.TestState.Run else AllIcons.Nodes.EmptyNode
                append(if (value.isStudio) "droidsim" else "droidsim (agent)")
                append("  ${value.serial}", SimpleTextAttributes.GRAYED_ATTRIBUTES)
            }
        }
        addActionListener { if (!updating) controller.select((selectedItem as? DeviceState)?.port) }
    }
    private val status = JBLabel().apply {
        foreground = UIUtil.getContextHelpForeground()
        font = JBUI.Fonts.smallFont()
    }
    private val notRunning = JBLabel("No app running: changes are saved and applied when the app starts.").apply {
        icon = AllIcons.General.Information
        font = JBUI.Fonts.smallFont()
        border = JBUI.Borders.empty(4, 8)
        isOpaque = true
        background = JBColor.namedColor("Banner.infoBackground", JBColor(0xF5F8FE, 0x25324D))
    }
    private val empty = JBPanelWithEmptyText()
    private var emptyFor: String? = "-"

    /** Empty state: why nothing is shown, and the way out. setText clears the lines, so rebuild only on change. */
    private fun showEmpty(error: String?) {
        if (emptyFor == error) return
        emptyFor = error
        val t = empty.emptyText
        if (error != null) {
            t.text = error
            t.appendLine("Settings", SimpleTextAttributes.LINK_PLAIN_ATTRIBUTES) {
                ShowSettingsUtil.getInstance().showSettingsDialog(project, DsimConfigurable::class.java)
            }
        } else {
            t.text = "No droidsim device is running"
            t.appendLine(AllIcons.Actions.Execute, "Start device", SimpleTextAttributes.LINK_PLAIN_ATTRIBUTES) {
                controller.run("studio", withPort = false, timeoutMs = 60_000)
            }
            t.appendLine("or run dsim studio in a terminal", SimpleTextAttributes.GRAYED_ATTRIBUTES, null)
        }
    }
    private var updating = false

    init {
        val tabbed = StableTabbedPane().apply {
            tabComponentInsets = JBUI.emptyInsets()
            tabs.forEach { addTab(it.title, it.icon, it.component) }
        }
        val header = JPanel(BorderLayout(0, JBUI.scale(2))).apply {
            border = JBUI.Borders.empty(6, 8, 4, 8)
            add(picker, BorderLayout.NORTH)
            add(status, BorderLayout.CENTER)
        }
        val main = JPanel(BorderLayout()).apply {
            add(JPanel(BorderLayout()).apply {
                add(header, BorderLayout.NORTH)
                add(notRunning, BorderLayout.SOUTH)
            }, BorderLayout.NORTH)
            add(tabbed, BorderLayout.CENTER)
        }
        add(main, CARD_MAIN)
        add(empty, CARD_EMPTY)
        tabs.forEach { Disposer.register(this, it) }
        controller.addListener(this) { s, d -> render(s, d) }
    }

    private fun render(snapshot: DsimSnapshot, device: DeviceState?) {
        updating = true
        try {
            if (devices.size != snapshot.devices.size ||
                (0 until devices.size).any { devices.getElementAt(it).port != snapshot.devices[it].port }) {
                devices.removeAllElements()
                snapshot.devices.forEach(devices::addElement)
            } else {
                snapshot.devices.forEachIndexed { i, d ->  // keep the model's items fresh for the renderer
                    devices.removeElementAt(i); devices.insertElementAt(d, i)
                }
            }
            devices.selectedItem = device
        } finally {
            updating = false
        }
        showEmpty(controller.lastError)
        (layout as CardLayout).show(this, if (device == null) CARD_EMPTY else CARD_MAIN)

        status.text = when {
            device == null -> ""
            device.live?.display != null -> device.live.display.let {
                "${device.app?.substringBefore('/') ?: "app"} · ${it.width}×${it.height} px · " +
                    "${it.widthDp}×${it.heightDp} dp · ${it.densityDpi} dpi"
            }
            else -> "no app running"
        }
        notRunning.isVisible = device != null && !device.appRunning
        tabs.forEach { it.update(snapshot, device) }
    }

    override fun dispose() {}

    private companion object {
        const val CARD_MAIN = "main"
        const val CARD_EMPTY = "empty"
    }
}

/**
 * Tabs wrap onto two rows in a narrow tool window. Swing's default moves the selected tab's row next to the content,
 * so the tabs jump around on every click; keep the rows in place instead.
 */
private class StableTabbedPane : JBTabbedPane() {
    override fun updateUI() {
        super.updateUI()
        if (ui is com.intellij.ide.ui.laf.darcula.ui.DarculaTabbedPaneUI && ui !is NoRotateUI) setUI(NoRotateUI())
    }

    private class NoRotateUI : com.intellij.ide.ui.laf.darcula.ui.DarculaTabbedPaneUI() {
        override fun shouldRotateTabRuns(tabPlacement: Int) = false
    }
}
