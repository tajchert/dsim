package dev.tajchert.dsim

import com.intellij.icons.AllIcons
import com.intellij.openapi.project.Project
import com.intellij.ui.components.JBLabel
import javax.swing.JComponent

/** Placeholder: replaced by the Keys tab implementation. */
class KeysTab(private val project: Project, private val controller: DsimController) : DsimTab {
    override val title = "Keys"
    override val icon = AllIcons.General.Keyboard
    override val component: JComponent = JBLabel("Keys: coming soon")
    override fun update(snapshot: DsimSnapshot, device: DeviceState?) {}
}
