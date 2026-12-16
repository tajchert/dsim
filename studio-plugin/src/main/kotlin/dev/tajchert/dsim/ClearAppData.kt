package dev.tajchert.dsim

import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.Messages
import com.intellij.openapi.ui.popup.JBPopupFactory

/**
 * "Clear App Data": `dsim clear`, i.e. pm clear, so the app starts like a fresh install (onboarding, login, local
 * databases). A running app is restarted fresh. Target: the running app, else the last one seen on this device,
 * else the user picks from `dsim apps`.
 */
object ClearAppData {
    fun start(project: Project, controller: DsimController) {
        val device = controller.selected ?: return controller.notify("No droidsim device selected")
        val running = device.app?.substringBefore('/')
        val known = running ?: controller.lastPackages[device.port]
        if (known != null) return confirm(project, controller, device, known, running == known)
        controller.run("apps") { out ->
            val pkgs = out.lines().map { it.trim() }.filter { it.isNotEmpty() }
            when (pkgs.size) {
                0 -> controller.notify("No app installed on ${device.serial}")
                1 -> confirm(project, controller, device, pkgs[0], false)
                else -> JBPopupFactory.getInstance().createPopupChooserBuilder(pkgs)
                    .setTitle("Clear Data of…")
                    .setItemChosenCallback { confirm(project, controller, device, it, false) }
                    .createPopup().showCenteredInCurrentWindow(project)
            }
        }
    }

    private fun confirm(project: Project, controller: DsimController, device: DeviceState, pkg: String, running: Boolean) {
        val restart = if (running) " The app restarts fresh." else " The next launch starts fresh."
        val ok = Messages.showOkCancelDialog(project,
            "Delete all data of $pkg on ${device.serial}: preferences, databases, files and caches, like a fresh " +
                "install (onboarding and sign-in show again).$restart",
            "Clear App Data", "Clear Data", "Cancel", Messages.getWarningIcon())
        if (ok != Messages.OK) return
        controller.run("clear", pkg, port = device.port, timeoutMs = 60_000) { controller.notify("Cleared $pkg data") }
    }
}
