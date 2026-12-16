package dev.tajchert.dsim

import com.intellij.icons.AllIcons
import com.intellij.openapi.project.Project
import com.intellij.ui.components.JBLabel
import javax.swing.JComponent

/** Placeholder: replaced by the Sensors tab implementation. */
class SensorsTab(private val project: Project, private val controller: DsimController) : DsimTab {
    override val title = "Sensors"
    override val icon = AllIcons.Debugger.Db_watch
    override val component: JComponent = JBLabel("Sensors: coming soon")
    override fun update(snapshot: DsimSnapshot, device: DeviceState?) {}
}
