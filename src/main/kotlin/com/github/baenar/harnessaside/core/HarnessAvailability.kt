package com.github.baenar.harnessaside.core

import com.intellij.execution.configurations.PathEnvironmentVariableUtil
import com.intellij.execution.wsl.WSLCommandLineOptions
import com.intellij.execution.wsl.WSLDistribution
import com.intellij.execution.wsl.WslPath
import com.intellij.openapi.diagnostic.logger
import com.intellij.openapi.util.io.FileUtil

/**
 * Which harnesses' CLIs aren't installed where their terminal runs them: inside the distro for a project in WSL,
 * on the IDE's PATH otherwise. A failed check counts everything as installed, so nothing is greyed out by mistake.
 * The WSL check starts a process, so this runs off the EDT.
 */
object HarnessAvailability {

    private val LOG = logger<HarnessAvailability>()
    private const val WSL_TIMEOUT_MS = 10_000

    fun missing(projectPath: String?, harnesses: List<Harness>): Set<Harness> {
        val executables = harnesses.mapNotNull { it.executable }.toSet()
        if (executables.isEmpty()) return emptySet()
        val distro = projectPath?.let { WslPath.getDistributionByWindowsUncPath(FileUtil.toSystemDependentName(it)) }
        val found = if (distro != null) {
            foundInWsl(distro, executables) ?: return emptySet()
        } else {
            executables.filterTo(HashSet()) { PathEnvironmentVariableUtil.findExecutableInPathOnAnyOS(it) != null }
        }
        return harnesses.filterTo(LinkedHashSet()) { it.executable != null && it.executable !in found }
    }

    /**
     * One `command -v` per CLI in the user's interactive login shell, which is what the terminal starts and where
     * `~/.profile` or `~/.bashrc` put `~/.local/bin` on PATH. Null when the check itself failed.
     */
    private fun foundInWsl(distro: WSLDistribution, executables: Set<String>): Set<String>? = try {
        val names = executables.joinToString(" ")
        val script = "for c in $names; do command -v \"\$c\" >/dev/null 2>&1 && echo \"\$c\"; done; exit 0"
        val options = WSLCommandLineOptions()
            .setExecuteCommandInShell(true)
            .setExecuteCommandInInteractiveShell(true)
            .setExecuteCommandInLoginShell(true)
        val output = distro.executeOnWsl(listOf("sh", "-c", script), options, WSL_TIMEOUT_MS, null)
        if (output.isTimeout || output.exitCode != 0) {
            LOG.info("Could not look up harness CLIs in ${distro.msId}: exit ${output.exitCode}, ${output.stderr}")
            null
        } else {
            // A noisy shell profile may print more; only our own names count.
            output.stdoutLines.map { it.trim() }.filterTo(HashSet()) { it in executables }
        }
    } catch (e: Exception) {
        LOG.info("Could not look up harness CLIs in ${distro.msId}", e)
        null
    }
}
