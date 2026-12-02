package dev.etsys.pijbridge.startup

import com.intellij.notification.NotificationAction
import com.intellij.notification.NotificationGroupManager
import com.intellij.notification.NotificationType
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.diagnostic.logger
import com.intellij.openapi.options.ShowSettingsUtil
import com.intellij.openapi.project.Project
import com.intellij.openapi.startup.ProjectActivity
import dev.etsys.pijbridge.bridge.BridgeService
import dev.etsys.pijbridge.bridge.BundledExtension
import dev.etsys.pijbridge.bridge.ExtensionInstaller
import dev.etsys.pijbridge.bridge.InstallOutcome
import dev.etsys.pijbridge.bridge.MigrationResult
import dev.etsys.pijbridge.settings.BridgeSettings
import dev.etsys.pijbridge.settings.BridgeSettingsConfigurable
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

class PiBridgeStartup : ProjectActivity {
    override suspend fun execute(project: Project) {
        logger<PiBridgeStartup>().info("PiJBridge starting for ${project.name}")
        BridgeService.getInstance(project).start()
        if (BridgeSettings.getInstance().state.autoInstallExtension) installExtension(project)
    }

    /**
     * Check the installed extension; offer install/update via non-blocking notifications.
     * Never shows a modal dialog (Marketplace install-plugin-test times out on startup
     * dialogs) and never breaks startup.
     */
    private suspend fun installExtension(project: Project) {
        try {
            val bundled = withContext(Dispatchers.IO) { ExtensionInstaller.fromClasspath() } ?: return
            val home = File(System.getProperty("user.home"))
            when (withContext(Dispatchers.IO) { ExtensionInstaller.migrateLegacyInstall(home, System.getenv()) }) {
                MigrationResult.BOTH_EXIST -> notify(project, "PiJBridge: legacy extension still present",
                    "Both 'pi-ide' and 'pijbridge' extension dirs exist; pi may load both. " +
                    "Review and remove or disable the legacy 'pi-ide' dir manually — it was left untouched.",
                    NotificationType.WARNING)
                MigrationResult.RENAME_FAILED -> notify(project, "PiJBridge: legacy migration failed",
                    "Could not rename the legacy 'pi-ide' extension dir to 'pijbridge'. " +
                    "Both may load; migrate it manually when no pi session is using it.",
                    NotificationType.WARNING)
                else -> {}
            }
            val target = ExtensionInstaller.targetDir(home, System.getenv())
            val st = withContext(Dispatchers.IO) { ExtensionInstaller.status(target, bundled) }
            val prompt = installPromptFor(st, target.path) ?: return
            val type = if (prompt.warning) NotificationType.WARNING else NotificationType.INFORMATION
            val n = NotificationGroupManager.getInstance().getNotificationGroup("PiJBridge")
                .createNotification(prompt.title, prompt.body, type)
            when (prompt.action) {
                InstallPrompt.Action.INSTALL, InstallPrompt.Action.UPDATE -> {
                    val label = if (prompt.action == InstallPrompt.Action.UPDATE) "Update" else "Install"
                    n.addAction(NotificationAction.createSimple(label) {
                        n.expire()
                        runInstall(project, target, bundled)
                    })
                }
                InstallPrompt.Action.OPEN_SETTINGS ->
                    n.addAction(NotificationAction.createSimple("Open Settings") {
                        n.expire()
                        ShowSettingsUtil.getInstance().showSettingsDialog(project, BridgeSettingsConfigurable::class.java)
                    })
            }
            n.notify(project)
        } catch (e: Exception) {
            logger<PiBridgeStartup>().warn("PiJBridge extension auto-install failed", e)
        }
    }

    /** Runs after an explicit user click on the notification action; file I/O off the EDT. */
    private fun runInstall(project: Project, target: File, bundled: BundledExtension) {
        ApplicationManager.getApplication().executeOnPooledThread {
            try {
                when (ExtensionInstaller.installOrUpdate(target, bundled)) {
                    InstallOutcome.INSTALLED -> notify(project, "PiJBridge extension installed",
                        "Start pi in the IDE terminal (or run /reload).")
                    InstallOutcome.UPDATED -> notify(project, "PiJBridge extension updated",
                        "Run /reload in pi (or restart it) to apply.")
                    else -> {}
                }
            } catch (e: Exception) {
                logger<PiBridgeStartup>().warn("PiJBridge extension install failed", e)
                notify(project, "PiJBridge extension install failed", e.message ?: "See idea.log for details.",
                    NotificationType.ERROR)
            }
        }
    }

    private fun notify(project: Project, title: String, body: String, type: NotificationType = NotificationType.INFORMATION) {
        NotificationGroupManager.getInstance().getNotificationGroup("PiJBridge")
            .createNotification(title, body, type).notify(project)
    }
}
