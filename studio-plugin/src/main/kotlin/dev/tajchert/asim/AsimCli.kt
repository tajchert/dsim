package dev.tajchert.asim

import com.intellij.execution.configurations.GeneralCommandLine
import com.intellij.execution.configurations.PathEnvironmentVariableUtil
import com.intellij.execution.util.ExecUtil
import java.io.File

/** Result of one `asim` invocation. */
data class AsimResult(val exitCode: Int, val stdout: String, val stderr: String, val timedOut: Boolean = false) {
    val ok get() = exitCode == 0 && !timedOut

    /** Short, human message for a failed call (asim prints `asim: ...` on stderr). */
    val error: String
        get() = when {
            timedOut -> "asim timed out"
            else -> (stderr.lines().lastOrNull { it.isNotBlank() }?.removePrefix("asim: ")?.trim()
                ?: "asim exited with $exitCode").let { if (it.length > 160) it.take(157) + "..." else it }
        }
}

/**
 * Runs the `asim` command line tool. Blocking: call from a background thread only
 * (AsimController does this for UI code).
 */
object AsimCli {
    private val candidates = listOf(
        "/opt/homebrew/bin/asim",
        "/usr/local/bin/asim",
        "${System.getProperty("user.home")}/.local/bin/asim",
        "${System.getProperty("user.home")}/bin/asim",
    )

    /** The asim executable: the configured path, then the usual Homebrew/user locations, then PATH. */
    fun find(): File? {
        System.getProperty("asim.path")?.takeIf { it.isNotBlank() }?.let { return File(it) } // runIde: the repo's asim
        AsimSettings.getInstance().asimPath.trim().takeIf { it.isNotEmpty() }?.let { p ->
            return File(p).takeIf { it.canExecute() }
        }
        candidates.map(::File).firstOrNull { it.canExecute() }?.let { return it }
        return PathEnvironmentVariableUtil.findInPath("asim")
    }

    /** Oldest asim with everything the plugin calls (`asim state`). */
    const val MIN_VERSION = "0.3.1"

    /** "0.2.0" from `asim --version`, or null. Blocking. */
    fun version(): String? = run(listOf("--version"), 5_000).takeIf { it.ok }?.stdout?.trim()?.removePrefix("asim ")

    fun isTooOld(version: String): Boolean {
        val have = version.split('.').map { it.toIntOrNull() ?: 0 }
        val need = MIN_VERSION.split('.').map { it.toInt() }
        for (i in need.indices) {
            val h = have.getOrElse(i) { 0 }
            if (h != need[i]) return h < need[i]
        }
        return false
    }

    fun run(args: List<String>, timeoutMs: Int = 30_000): AsimResult {
        val exe = find() ?: return AsimResult(127, "", "asim not found. Install it with `brew install tajchert/tap/asim` " +
            "or set its path in Settings > Tools > apksim.")
        val cmd = GeneralCommandLine(listOf(exe.path) + args)
            .withParentEnvironmentType(GeneralCommandLine.ParentEnvironmentType.CONSOLE)
            .withCharset(Charsets.UTF_8)
        return try {
            val out = ExecUtil.execAndGetOutput(cmd, timeoutMs)
            AsimResult(out.exitCode, out.stdout, out.stderr, out.isTimeout)
        } catch (e: Exception) {
            AsimResult(1, "", e.message ?: e.toString())
        }
    }
}
