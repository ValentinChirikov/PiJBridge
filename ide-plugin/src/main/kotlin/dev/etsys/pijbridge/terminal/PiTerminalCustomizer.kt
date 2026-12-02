package dev.etsys.pijbridge.terminal

import com.intellij.openapi.project.Project
import dev.etsys.pijbridge.bridge.BridgeService
import org.jetbrains.plugins.terminal.LocalTerminalCustomizer

/**
 * Injects PI_IDE_PORT / PI_IDE_INTEGRATION into every local terminal of the project.
 * Honored by both terminal engines; the launch action additionally prefixes the command
 * as a belt-and-braces fallback (see docs/superpowers/notes/terminal-spike.md).
 */
class PiTerminalCustomizer : LocalTerminalCustomizer() {
    override fun customizeCommandAndEnvironment(
        project: Project,
        workingDirectory: String?,
        command: Array<String>,
        envs: MutableMap<String, String>,
    ): Array<String> {
        val port = BridgeService.getInstance(project).port
        if (port > 0) {
            envs["PI_IDE_PORT"] = port.toString()
            envs["PI_IDE_INTEGRATION"] = "true"
        }
        return command
    }
}