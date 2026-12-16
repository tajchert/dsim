package dev.tajchert.dsim

import com.intellij.execution.configurations.GeneralCommandLine
import com.intellij.execution.configurations.PathEnvironmentVariableUtil
import com.intellij.execution.util.ExecUtil
import java.io.File

/** Result of one `dsim` invocation. */
data class DsimResult(val exitCode: Int, val stdout: String, val stderr: String, val timedOut: Boolean = false) {
    val ok get() = exitCode == 0 && !timedOut

    /** Short, human message for a failed call (dsim prints `dsim: ...` on stderr). */
    val error: String
        get() = when {
            timedOut -> "dsim timed out"
            else -> stderr.lines().lastOrNull { it.isNotBlank() }?.removePrefix("dsim: ")?.trim()
                ?: "dsim exited with $exitCode"
        }
}

/**
 * Runs the `dsim` command line tool. Blocking: call from a background thread only
 * (DsimController does this for UI code).
 */
object DsimCli {
    private val candidates = listOf(
        "/opt/homebrew/bin/dsim",
        "/usr/local/bin/dsim",
        "${System.getProperty("user.home")}/.local/bin/dsim",
        "${System.getProperty("user.home")}/bin/dsim",
    )

    /** The dsim executable: the configured path, then the usual Homebrew/user locations, then PATH. */
    fun find(): File? {
        DsimSettings.getInstance().dsimPath.trim().takeIf { it.isNotEmpty() }?.let { p ->
            return File(p).takeIf { it.canExecute() }
        }
        candidates.map(::File).firstOrNull { it.canExecute() }?.let { return it }
        return PathEnvironmentVariableUtil.findInPath("dsim")
    }

    fun run(args: List<String>, timeoutMs: Int = 30_000): DsimResult {
        val exe = find() ?: return DsimResult(127, "", "dsim not found. Install it with `brew install tajchert/tap/dsim` " +
            "or set its path in Settings > Tools > droidsim.")
        val cmd = GeneralCommandLine(listOf(exe.path) + args)
            .withParentEnvironmentType(GeneralCommandLine.ParentEnvironmentType.CONSOLE)
            .withCharset(Charsets.UTF_8)
        return try {
            val out = ExecUtil.execAndGetOutput(cmd, timeoutMs)
            DsimResult(out.exitCode, out.stdout, out.stderr, out.isTimeout)
        } catch (e: Exception) {
            DsimResult(1, "", e.message ?: e.toString())
        }
    }
}
