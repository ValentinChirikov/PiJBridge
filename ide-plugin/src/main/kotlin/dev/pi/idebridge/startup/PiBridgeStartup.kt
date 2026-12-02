package dev.pi.idebridge.startup

import com.intellij.notification.NotificationGroupManager
import com.intellij.notification.NotificationType
import com.intellij.openapi.application.EDT
import com.intellij.openapi.diagnostic.logger
import com.intellij.openapi.project.Project
import com.intellij.openapi.startup.ProjectActivity
import com.intellij.openapi.ui.Messages
import dev.pi.idebridge.bridge.BridgeService
import dev.pi.idebridge.bridge.ExtensionInstaller
import dev.pi.idebridge.bridge.InstallOutcome
import dev.pi.idebridge.settings.BridgeSettings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

class PiBridgeStartup : ProjectActivity {
    override suspend fun execute(project: Project) {
        logger<PiBridgeStartup>().info("Pi IDE Bridge starting for ${project.name}")
        BridgeService.getInstance(project).start()
        if (BridgeSettings.getInstance().state.autoInstallExtension) installExtension(project)
    }

    /** Check the installed extension; ask before installing/updating. Never break startup. */
    private suspend fun installExtension(project: Project) {
        try {
            val bundled = withContext(Dispatchers.IO) { ExtensionInstaller.fromClasspath() } ?: return
            val home = File(System.getProperty("user.home"))
            val target = ExtensionInstaller.targetDir(home, System.getenv())
            val st = withContext(Dispatchers.IO) { ExtensionInstaller.status(target, bundled) }
            if (st.upToDate) return
            if (st.hasLocalEdits) {
                notify(project, "pi-ide extension has local edits",
                    "Bundled update skipped to preserve your changes in ${target.path}. Update from Settings › Tools › Pi IDE Bridge.")
                return
            }
            val msg = if (!st.installed)
                "Install the pi-ide extension (${st.bundledVersion}) into pi's extensions dir?\n${target.path}"
            else
                "Update the pi-ide extension ${st.installedVersion} → ${st.bundledVersion}?\n${target.path}"
            val yes = withContext(Dispatchers.EDT) {
                Messages.showYesNoDialog(project, msg, "Pi IDE Bridge", Messages.getQuestionIcon()) == Messages.YES
            }
            if (!yes) return
            when (withContext(Dispatchers.IO) { ExtensionInstaller.installOrUpdate(target, bundled) }) {
                InstallOutcome.INSTALLED -> notify(project, "pi-ide extension installed", "Start pi in the IDE terminal (or run /reload).")
                InstallOutcome.UPDATED -> notify(project, "pi-ide extension updated", "Run /reload in pi (or restart it) to apply.")
                else -> {}
            }
        } catch (e: Exception) {
            logger<PiBridgeStartup>().warn("pi-ide extension auto-install failed", e)
        }
    }

    private fun notify(project: Project, title: String, body: String) {
        NotificationGroupManager.getInstance().getNotificationGroup("Pi IDE Bridge")
            .createNotification(title, body, NotificationType.INFORMATION).notify(project)
    }
}
