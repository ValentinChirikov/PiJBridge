package dev.etsys.pijbridge.actions

import com.intellij.notification.NotificationGroupManager
import com.intellij.notification.NotificationType
import com.intellij.openapi.actionSystem.ActionUpdateThread
import com.intellij.openapi.actionSystem.AnAction
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.project.Project
import com.intellij.openapi.wm.ToolWindowManager
import dev.etsys.pijbridge.bridge.BridgeService
import dev.etsys.pijbridge.icons.PiIcons
import dev.etsys.pijbridge.settings.BridgeSettings
import dev.etsys.pijbridge.terminal.LaunchCommand
import org.jetbrains.plugins.terminal.TerminalOptionsProvider
import org.jetbrains.plugins.terminal.TerminalToolWindowManager
import java.io.File

/** Ctrl+Esc / toolbar: open a "pi" terminal tab running the configured pi command. */
class OpenPiInTerminalAction : AnAction(PiIcons.PI) {
    override fun getActionUpdateThread(): ActionUpdateThread = ActionUpdateThread.EDT

    override fun update(e: AnActionEvent) {
        val project = e.project
        val hide = BridgeSettings.getInstance().state.hideToolbarButton
        // Tool-window registration reflects the terminal plugin being present AND enabled;
        // stable public API across 242..262 (plugin-descriptor isEnabled is deprecated on 253+,
        // PluginSet access is internal and changed static-ness between versions).
        val terminalAvailable = project != null &&
            ToolWindowManager.getInstance(project).getToolWindow("Terminal") != null
        e.presentation.isEnabledAndVisible = project != null && !hide && terminalAvailable
    }

    override fun actionPerformed(e: AnActionEvent) {
        val project = e.project ?: return
        ApplicationManager.getApplication().invokeLater {
            val basePath = project.basePath ?: return@invokeLater
            val port = BridgeService.getInstance(project).port
            val manager = TerminalToolWindowManager.getInstance(project)
            val widget = manager.createShellWidget(basePath, "pi", true, true)
            widget.sendCommandToExecute(launchCommand(port))
            manager.toolWindow.activate(null)
            warnIfCommandMissing(project)
        }
    }

    /** Shell-prefixed env assignment so the launched tab has the env even if the
     *  customizer is ignored by the engine (spike fallback). */
    private fun launchCommand(port: Int): String {
        val piCommand = BridgeSettings.getInstance().state.piCommand
        val shell = dev.etsys.pijbridge.terminal.ShellPathCompat.shellPath(
            ApplicationManager.getApplication().getService(TerminalOptionsProvider::class.java))
        return LaunchCommand.forShell(shell, port, piCommand, com.intellij.openapi.util.SystemInfo.isWindows)
    }

    private fun warnIfCommandMissing(project: Project) {
        val piCommand = BridgeSettings.getInstance().state.piCommand.trim()
        val exe = piCommand.substringBefore(' ').trim('"', '\'')
        ApplicationManager.getApplication().executeOnPooledThread {
            if (!onPath(exe)) {
                NotificationGroupManager.getInstance().getNotificationGroup("PiJBridge")
                    .createNotification(
                        "pi command not found",
                        "Could not find '$exe' on PATH. Set the pi command in Settings › Tools › PiJBridge.",
                        NotificationType.WARNING,
                    ).notify(project)
            }
        }
    }

    private fun onPath(exe: String): Boolean {
        if (exe.isEmpty()) return false
        if (File(exe).isAbsolute) return File(exe).exists()
        val path = System.getenv("PATH") ?: return false
        val exts = if (com.intellij.openapi.util.SystemInfo.isWindows) listOf("", ".exe", ".cmd", ".bat") else listOf("")
        for (dir in path.split(File.pathSeparator)) {
            if (dir.isBlank()) continue
            for (ext in exts) {
                if (File(dir, exe + ext).exists()) return true
            }
        }
        return false
    }
}