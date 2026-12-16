package dev.tajchert.asim

import com.intellij.notification.NotificationGroupManager
import com.intellij.notification.NotificationType
import com.intellij.openapi.Disposable
import com.intellij.openapi.application.EDT
import com.intellij.openapi.application.ModalityState
import com.intellij.openapi.application.asContextElement
import com.intellij.openapi.components.Service
import com.intellij.openapi.diagnostic.thisLogger
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.Disposer
import com.intellij.openapi.wm.ToolWindowManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** Called on the EDT whenever a new snapshot arrives or the selected device changes. */
fun interface AsimListener {
    fun stateChanged(snapshot: AsimSnapshot, device: DeviceState?)
}

/**
 * The plugin's single source of truth, one per project: polls `asim state` while the apksim tool window is
 * visible, keeps the selected device, and runs commands against it off the EDT.
 *
 * UI code: read [snapshot] / [selected], register a [AsimListener] with [addListener], and call [run] for
 * anything that changes the device. Never call [AsimCli] from the EDT.
 */
@Service(Service.Level.PROJECT)
class AsimController(private val project: Project, private val scope: CoroutineScope) {
    @Volatile var snapshot: AsimSnapshot = AsimSnapshot.EMPTY
        private set

    /** Port of the device the tool window controls; null = none running. */
    @Volatile var selectedPort: Int? = null
        private set

    /** Last app package seen running per port, so "Clear App Data" knows its target after the app stopped. EDT only. */
    val lastPackages = mutableMapOf<Int, String>()

    val selected: DeviceState? get() = snapshot.device(selectedPort)

    /** Set when the last poll failed (asim missing, bad output); shown by the tool window. */
    @Volatile var lastError: String? = null
        private set

    /** EDT, also while a modal dialog is open (the tool window stays live behind dialogs). */
    private val ui get() = Dispatchers.EDT + ModalityState.any().asContextElement()

    private val listeners = mutableListOf<AsimListener>()
    private val commands = Dispatchers.IO.limitedParallelism(1)
    private val wake = Channel<Unit>(Channel.CONFLATED)

    init {
        scope.launch { pollLoop() }
    }

    fun addListener(parent: Disposable, l: AsimListener) {
        listeners += l
        Disposer.register(parent) { listeners -= l }
        l.stateChanged(snapshot, selected)
    }

    fun select(port: Int?) {
        if (port == selectedPort) return
        selectedPort = port
        notifyListeners()
    }

    /** Poll now (after a command, or when the tool window opens). */
    fun refresh() {
        wake.trySend(Unit)
    }

    /**
     * Runs `asim <command> <port> <args...>` against the selected device in the background, then refreshes.
     * Errors become a balloon unless [onError] handles them. [onSuccess] runs on the EDT with stdout.
     * Pass [withPort] = false for commands that take no PORT (e.g. "studio"). Pass [port] to target a specific
     * device (e.g. the one a confirm dialog named); default is the current selection, read when this is called.
     * Commands run one at a time, in call order.
     */
    fun run(command: String, vararg args: String, withPort: Boolean = true, port: Int? = null, timeoutMs: Int = 30_000,
            onError: ((String) -> Unit)? = null, onSuccess: ((String) -> Unit)? = null) {
        val port = port ?: selectedPort
        if (withPort && port == null) {
            notify("No apksim device selected", NotificationType.WARNING)
            return
        }
        val argv = listOf(command) + (if (withPort) listOf(port.toString()) else emptyList()) + args
        scope.launch(commands) {
            val r = AsimCli.run(argv, timeoutMs)
            withContext(ui) {
                if (r.ok) onSuccess?.invoke(r.stdout)
                else onError?.invoke(r.error) ?: notify("asim ${argv.joinToString(" ")}: ${r.error}", NotificationType.ERROR)
            }
            refresh()
        }
    }

    fun notify(message: String, type: NotificationType = NotificationType.INFORMATION) {
        NotificationGroupManager.getInstance().getNotificationGroup("apksim")
            .createNotification(message, type).notify(project)
    }

    private suspend fun pollLoop() {
        while (true) {
            try {
                if (toolWindowVisible()) poll()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                thisLogger().warn("asim poll failed", e)
            }
            withTimeoutOrNull(POLL_MS) { wake.receive() }
        }
    }

    private suspend fun toolWindowVisible(): Boolean = withContext(ui) {
        !project.isDisposed && ToolWindowManager.getInstance(project).getToolWindow(TOOL_WINDOW_ID)?.isVisible == true
    }

    private suspend fun poll() {
        val r = withContext(Dispatchers.IO) { AsimCli.run(listOf("state"), 10_000) }
        val tooOld = if (r.ok) null else withContext(Dispatchers.IO) {
            AsimCli.version()?.takeIf(AsimCli::isTooOld)?.let {
                "asim $it is too old for this plugin (needs ${AsimCli.MIN_VERSION}). Update: brew upgrade asim"
            }
        }
        val next = if (r.ok) runCatching { AsimSnapshot.parse(r.stdout) }.onFailure {
            thisLogger().warn("bad asim state output", it)
        }.getOrNull() else null
        withContext(ui) {
            lastError = when {
                !r.ok -> tooOld ?: r.error
                next == null -> "asim state returned unexpected output (update asim: brew upgrade asim)"
                else -> null
            }
            snapshot = next ?: AsimSnapshot.EMPTY
            snapshot.devices.forEach { d -> d.app?.substringBefore('/')?.let { lastPackages[d.port] = it } }
            // Re-select only after a successful poll: a failed one has no device list, and must not lose the choice.
            if (next != null && snapshot.device(selectedPort) == null) {
                // Prefer the Studio device, then any device with an app, then any.
                selectedPort = (snapshot.devices.firstOrNull { it.isStudio && it.appRunning }
                    ?: snapshot.devices.firstOrNull { it.appRunning }
                    ?: snapshot.devices.firstOrNull { it.isStudio }
                    ?: snapshot.devices.firstOrNull())?.port
            }
            notifyListeners()
        }
    }

    private fun notifyListeners() {
        val s = snapshot
        val d = selected
        listeners.toList().forEach { it.stateChanged(s, d) }
    }

    companion object {
        const val TOOL_WINDOW_ID = "apksim"
        const val POLL_MS = 2_000L
        fun getInstance(project: Project): AsimController = project.getService(AsimController::class.java)
    }
}
