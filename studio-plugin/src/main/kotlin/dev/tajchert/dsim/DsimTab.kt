package dev.tajchert.dsim

import com.intellij.openapi.Disposable
import com.intellij.openapi.project.Project
import javax.swing.Icon
import javax.swing.JComponent

/**
 * One tab of the droidsim tool window. Created once per tool window; disposed with it.
 * [update] is called on the EDT with every poll (~2 s while visible) and on device switch: refresh what the
 * user sees, but never overwrite a field the user is editing (check `hasFocus()` / a dirty flag).
 */
interface DsimTab : Disposable {
    val title: String
    val icon: Icon?
    val component: JComponent
    fun update(snapshot: DsimSnapshot, device: DeviceState?)
    override fun dispose() {}
}

/** The tabs, in order. Each tab lives in its own file; add new tabs here. */
object DsimTabs {
    fun create(project: Project, controller: DsimController): List<DsimTab> = listOf(
        LocationTab(project, controller),
        DisplayTab(project, controller),
        SensorsTab(project, controller),
        KeysTab(project, controller),
        AppTab(project, controller),
    )
}

/**
 * A vertical scroll pane for a tab's content. Studio's scrollbars float over the view, so the view gets a right
 * gutter as wide as the scrollbar: buttons and text never sit under it.
 */
fun tabScrollPane(view: JComponent): JComponent =
    com.intellij.ui.components.JBScrollPane(
        view,
        javax.swing.ScrollPaneConstants.VERTICAL_SCROLLBAR_AS_NEEDED,
        javax.swing.ScrollPaneConstants.HORIZONTAL_SCROLLBAR_NEVER,
    ).apply {
        border = com.intellij.util.ui.JBUI.Borders.empty()
        viewportBorder = com.intellij.util.ui.JBUI.Borders.emptyRight(SCROLLBAR_GUTTER)
    }

/** Width kept free for the vertical scrollbar, in unscaled px. */
const val SCROLLBAR_GUTTER = 12
