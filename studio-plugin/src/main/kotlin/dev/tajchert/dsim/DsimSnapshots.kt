package dev.tajchert.dsim

import com.intellij.ide.ui.LafManager
import com.intellij.openapi.application.EDT
import com.intellij.openapi.application.ModalityState
import com.intellij.openapi.application.asContextElement
import com.intellij.openapi.project.Project
import com.intellij.openapi.startup.ProjectActivity
import com.intellij.openapi.wm.ToolWindowManager
import com.intellij.openapi.wm.ex.ToolWindowEx
import com.intellij.ui.components.JBTabbedPane
import com.intellij.util.ui.ImageUtil
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.awt.Component
import java.awt.Container
import java.io.File
import javax.imageio.ImageIO
import javax.swing.JComponent

/**
 * Development aid, off unless the IDE runs with `-Ddsim.snapshots=/dir` (see `runIde` in build.gradle.kts):
 * opens the droidsim tool window at `dsim.snapshots.width` px (default 360) and saves a PNG of every tab in the
 * default light and dark themes, so the UI can be checked without screen access.
 */
class DsimSnapshots : ProjectActivity {
    /** EDT even while a modal dialog (first-run sign-in) is open. */
    private val ui get() = Dispatchers.EDT + ModalityState.any().asContextElement()

    override suspend fun execute(project: Project) {
        val dir = System.getProperty("dsim.snapshots")?.takeIf { it.isNotBlank() }?.let(::File) ?: return
        val width = System.getProperty("dsim.snapshots.width")?.toIntOrNull() ?: 360
        dir.mkdirs()
        delay(4_000)
        withContext(ui) {
            val tw = ToolWindowManager.getInstance(project).getToolWindow(DsimController.TOOL_WINDOW_ID) ?: return@withContext
            tw.show()
        }
        delay(1_500)
        withContext(ui) {
            val tw = ToolWindowManager.getInstance(project).getToolWindow(DsimController.TOOL_WINDOW_ID) as? ToolWindowEx
            tw?.let { it.stretchWidth(width - it.component.width) }
        }
        delay(3_000)
        val laf = LafManager.getInstance()
        for ((name, theme) in listOf("light" to laf.defaultLightLaf, "dark" to laf.defaultDarkLaf)) {
            if (theme != null) withContext(ui) {
                laf.setCurrentLookAndFeel(theme, true)
                laf.updateUI()
            }
            delay(2_500)
            val count = withContext(ui) { tabs(project)?.tabCount ?: 0 }
            for (i in 0 until count) {
                withContext(ui) { tabs(project)?.selectedIndex = i }
                delay(2_500)
                withContext(ui) {
                    val tw = ToolWindowManager.getInstance(project).getToolWindow(DsimController.TOOL_WINDOW_ID) ?: return@withContext
                    val c = tw.component
                    val title = tabs(project)?.getTitleAt(i)?.lowercase() ?: "tab$i"
                    save(c, File(dir, "$name-$i-$title.png"))
                }
            }
        }
        File(dir, "done").writeText("ok")
    }

    private fun tabs(project: Project): JBTabbedPane? {
        val c = ToolWindowManager.getInstance(project).getToolWindow(DsimController.TOOL_WINDOW_ID)?.component ?: return null
        return find(c)
    }

    private fun find(c: Component): JBTabbedPane? {
        if (c is JBTabbedPane) return c
        if (c is Container) for (child in c.components) find(child)?.let { return it }
        return null
    }

    private fun save(c: JComponent, file: File) {
        if (c.width <= 0 || c.height <= 0) return
        val img = ImageUtil.createImage(c.graphicsConfiguration, c.width, c.height, java.awt.image.BufferedImage.TYPE_INT_ARGB)
        val g = img.createGraphics()
        try {
            c.printAll(g)
        } finally {
            g.dispose()
        }
        ImageIO.write(ImageUtil.toBufferedImage(img), "png", file)
    }
}
