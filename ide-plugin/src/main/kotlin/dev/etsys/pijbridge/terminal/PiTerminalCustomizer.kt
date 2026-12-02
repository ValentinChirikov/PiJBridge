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
    // The non-deprecated replacement (List/EelDescriptor overload) only exists on 2025.2+;
    // with sinceBuild 242 this override is the only variant compilable for all supported IDEs.
    // The platform still invokes it on newer IDEs. Revisit when the floor rises to 252+.
    @Suppress("OVERRIDE_DEPRECATION")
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