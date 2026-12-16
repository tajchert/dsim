package dev.tajchert.dsim

import com.intellij.icons.AllIcons
import com.intellij.notification.NotificationType
import com.intellij.openapi.actionSystem.ActionUpdateThread
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.project.DumbAwareAction
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.InputValidatorEx
import com.intellij.openapi.ui.Messages
import com.intellij.openapi.util.text.StringUtil
import com.intellij.ui.ColoredListCellRenderer
import com.intellij.ui.JBColor
import com.intellij.ui.DoubleClickListener
import com.intellij.ui.SimpleTextAttributes
import com.intellij.ui.ToolbarDecorator
import com.intellij.ui.components.JBLabel
import com.intellij.ui.components.JBList
import com.intellij.ui.dsl.builder.AlignX
import com.intellij.ui.dsl.builder.panel
import com.intellij.util.text.DateFormatUtil
import com.intellij.util.ui.JBUI
import com.intellij.util.ui.UIUtil
import dev.tajchert.dsim.app.AppState
import dev.tajchert.dsim.app.AppStates
import java.awt.event.KeyAdapter
import java.awt.event.KeyEvent
import java.awt.event.MouseEvent
import javax.swing.DefaultListModel
import javax.swing.JButton
import javax.swing.JComponent
import javax.swing.JList
import javax.swing.ListSelectionModel

/**
 * The app on the device: clear its data, and save / restore / rename / delete snapshots of it (`dsim snapshot`),
 * e.g. a signed-in state to come back to after clearing data or reinstalling.
 */
class AppTab(private val project: Project, private val controller: DsimController) : DsimTab {
    override val title = "App"
    override val icon = AllIcons.Nodes.Artifact

    private val appLabel = JBLabel()
    private val appStatus = JBLabel().apply { foreground = UIUtil.getContextHelpForeground() }
    private val listError = JBLabel().apply { foreground = JBColor.RED; isVisible = false }
    private val model = DefaultListModel<AppState>()
    private val list = JBList(model).apply {
        selectionMode = ListSelectionModel.SINGLE_SELECTION
        visibleRowCount = 6
        emptyText.text = "No saved states yet"
        emptyText.appendLine("Save current state", SimpleTextAttributes.LINK_PLAIN_ATTRIBUTES) { save() }
        cellRenderer = object : ColoredListCellRenderer<AppState>() {
            override fun customizeCellRenderer(list: JList<out AppState>, value: AppState?, index: Int,
                                               selected: Boolean, hasFocus: Boolean) {
                value ?: return
                icon = AllIcons.Actions.MenuSaveall
                append(value.name)
                val details = listOfNotNull(
                    value.pkg.takeIf { it != pkg },
                    value.versionName,
                    DateFormatUtil.formatPrettyDateTime(value.created),
                    StringUtil.formatFileSize(value.size),
                ).joinToString(" · ")
                append("  $details", SimpleTextAttributes.GRAYED_ATTRIBUTES)
                toolTipText = "${value.pkg} ${value.versionName ?: ""}".trim()
            }
        }
    }
    private val restoreButton = JButton("Restore", AllIcons.Actions.Rollback).apply {
        toolTipText = "Replace the app's data with the selected state"
        addActionListener { restore() }
    }

    /** Package the tab acts on: the running app, else the last one seen on this device. Null: let dsim pick. */
    private var pkg: String? = null
    private var running = false
    private var port: Int? = null
    private var listedFor: Pair<Int?, String?>? = null
    private var lastList = 0L
    private var listing = false

    override val component: JComponent

    init {
        val decorated = ToolbarDecorator.createDecorator(list)
            .setAddAction { save() }
            .setAddActionName("Save Current State…")
            .setRemoveAction { delete() }
            .setRemoveActionName("Delete")
            .setEditAction { rename() }
            .setEditActionName("Rename…")
            .disableUpDownActions()
            .addExtraAction(object : DumbAwareAction("Restore", "Replace the app's data with the selected state",
                AllIcons.Actions.Rollback) {
                override fun actionPerformed(e: AnActionEvent) = restore()
                override fun update(e: AnActionEvent) { e.presentation.isEnabled = list.selectedValue != null }
                override fun getActionUpdateThread() = ActionUpdateThread.EDT
            })
            .createPanel()
        object : DoubleClickListener() {
            override fun onDoubleClick(event: MouseEvent): Boolean { restore(); return true }
        }.installOn(list)
        list.addKeyListener(object : KeyAdapter() {
            override fun keyPressed(e: KeyEvent) {
                if (e.keyCode == KeyEvent.VK_ENTER) restore()
                if (e.keyCode == KeyEvent.VK_DELETE || e.keyCode == KeyEvent.VK_BACK_SPACE) delete()
            }
        })
        list.addListSelectionListener { restoreButton.isEnabled = list.selectedValue != null }
        restoreButton.isEnabled = false

        val content = panel {
            group("App") {
                row { cell(appLabel) }
                row { cell(appStatus) }
                row {
                    button("Clear App Data…") { ClearAppData.start(project, controller) }
                        .applyToComponent { icon = AllIcons.Actions.GC }
                    button("Stop App") { controller.run("stop-app") }
                        .applyToComponent { icon = AllIcons.Actions.Suspend }
                }
                row { comment("Clear data starts the app like a fresh install: onboarding and sign-in again.") }
            }
            group("Saved States") {
                row { cell(listError) }
                row { cell(decorated).align(AlignX.FILL) }
                row {
                    cell(restoreButton)
                    button("Save Current State…") { save() }.applyToComponent { icon = AllIcons.Actions.MenuSaveall }
                }
                row {
                    comment("Saves preferences, databases and files (e.g. a signed-in user) to restore any time, " +
                        "on any droidsim device with the app. Saving or restoring restarts a running app.")
                }
            }
        }.apply { border = JBUI.Borders.empty(0, 4) }
        component = tabScrollPane(content)
    }

    override fun update(snapshot: DsimSnapshot, device: DeviceState?) {
        port = device?.port
        running = device?.appRunning == true
        pkg = device?.app?.substringBefore('/') ?: device?.port?.let { controller.lastPackages[it] }
        appLabel.text = pkg ?: "No app seen on this device yet"
        appLabel.icon = if (running) AllIcons.RunConfigurations.TestState.Run else AllIcons.Nodes.EmptyNode
        appStatus.text = when {
            device == null -> ""
            running -> "Running on ${device.serial}"
            pkg != null -> "Not running · last seen on ${device.serial}"
            else -> "Run the app once; dsim picks it if it is the only one installed"
        }
        val key = port to pkg
        if (key != listedFor || System.currentTimeMillis() - lastList > 15_000) reload()
    }

    private fun reload() {
        if (listing) return
        listing = true
        val forKey = port to pkg
        val args = listOfNotNull("list", pkg, "--json").toTypedArray()
        // Record the attempt on failure too, so a missing dsim is retried every 15 s, not on every poll.
        controller.run("snapshot", *args, withPort = false, onError = {
            listing = false
            listedFor = forKey
            lastList = System.currentTimeMillis()
            showListError("Could not list saved states: ${it.lineSequence().firstOrNull().orEmpty()}")
        }) { out ->
            listing = false
            listedFor = forKey
            lastList = System.currentTimeMillis()
            val parsed = runCatching { AppStates.parse(out) }
            showListError(parsed.exceptionOrNull()?.let { "Could not read the saved states list (update dsim?)" })
            val states = parsed.getOrDefault(emptyList())
            val selected = list.selectedValue?.let { it.pkg to it.name }
            if (states != model.elements().toList()) {
                model.clear()
                states.forEach(model::addElement)
                states.indexOfFirst { (it.pkg to it.name) == selected }.takeIf { it >= 0 }?.let(list::setSelectedIndex)
            }
        }
    }

    private fun showListError(text: String?) {
        listError.text = text.orEmpty()
        listError.isVisible = text != null
    }

    private fun names(p: String?) = (0 until model.size()).map(model::get).filter { p == null || it.pkg == p }.map { it.name }

    private fun validator(existing: Collection<String>) = object : InputValidatorEx {
        override fun getErrorText(s: String) = AppStates.nameError(s, existing)
        override fun checkInput(s: String) = getErrorText(s) == null
        override fun canClose(s: String) = checkInput(s)
    }

    private fun save() {
        val target = pkg
        val devicePort = port
        val suggestion = generateSequence(1) { it + 1 }.map { "State $it" }.first { it !in names(target) }
        val name = Messages.showInputDialog(project,
            "Name for the current data of ${target ?: "the app"}" + (if (running) " (the app restarts):" else ":"),
            "Save App State", null, suggestion, validator(names(target))) ?: return
        val args = listOfNotNull("save", name, target).toTypedArray()
        controller.run("snapshot", *args, port = devicePort, timeoutMs = 120_000) {
            controller.notify("Saved “$name”")
            reload()
        }
    }

    private fun restore() {
        val s = list.selectedValue ?: return
        val devicePort = port
        val restart = if (running && s.pkg == pkg) " The app restarts." else ""
        if (Messages.showOkCancelDialog(project,
                "Replace the current data of ${s.pkg} with “${s.name}”?$restart",
                "Restore App State", "Restore", "Cancel", null) != Messages.OK) return
        controller.run("snapshot", "restore", s.name, s.pkg, port = devicePort, timeoutMs = 120_000, onError = {
            controller.notify("Restore failed: $it", NotificationType.ERROR)
        }) { controller.notify("Restored “${s.name}”") }
    }

    private fun rename() {
        val s = list.selectedValue ?: return
        val name = Messages.showInputDialog(project, "New name:", "Rename Saved State", null, s.name,
            validator(names(s.pkg) - s.name)) ?: return
        if (name == s.name) return
        controller.run("snapshot", "rename", s.name, name, s.pkg, withPort = false) { reload() }
    }

    private fun delete() {
        val s = list.selectedValue ?: return
        if (Messages.showOkCancelDialog(project, "Delete the saved state “${s.name}” of ${s.pkg}?",
                "Delete Saved State", "Delete", "Cancel", Messages.getWarningIcon()) != Messages.OK) return
        controller.run("snapshot", "delete", s.name, s.pkg, withPort = false) { reload() }
    }
}
