package dev.tajchert.dsim

import com.intellij.icons.AllIcons
import com.intellij.openapi.project.Project
import com.intellij.ui.components.JBLabel
import javax.swing.JComponent

/** Placeholder: replaced by the Display tab implementation. */
class DisplayTab(private val project: Project, private val controller: DsimController) : DsimTab {
    override val title = "Display"
    override val icon = AllIcons.Actions.PreviewDetails
    override val component: JComponent = JBLabel("Display: coming soon")
    override fun update(snapshot: DsimSnapshot, device: DeviceState?) {}
}
