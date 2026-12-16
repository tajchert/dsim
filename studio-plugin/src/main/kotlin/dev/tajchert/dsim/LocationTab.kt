package dev.tajchert.dsim

import com.intellij.icons.AllIcons
import com.intellij.openapi.project.Project
import com.intellij.ui.components.JBLabel
import javax.swing.JComponent

/** Placeholder: replaced by the Location tab implementation. */
class LocationTab(private val project: Project, private val controller: DsimController) : DsimTab {
    override val title = "Location"
    override val icon = AllIcons.General.Locate
    override val component: JComponent = JBLabel("Location: coming soon")
    override fun update(snapshot: DsimSnapshot, device: DeviceState?) {}
}
