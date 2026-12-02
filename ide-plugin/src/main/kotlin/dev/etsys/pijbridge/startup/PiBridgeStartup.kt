package dev.etsys.pijbridge.startup

import com.intellij.notification.NotificationGroupManager
import com.intellij.notification.NotificationType
import com.intellij.openapi.application.EDT
import com.intellij.openapi.diagnostic.logger
import com.intellij.openapi.project.Project
import com.intellij.openapi.startup.ProjectActivity
import com.intellij.openapi.ui.Messages
import dev.etsys.pijbridge.bridge.BridgeService
import dev.etsys.pijbridge.bridge.ExtensionInstaller
import dev.etsys.pijbridge.bridge.InstallOutcome
import dev.etsys.pijbridge.bridge.MigrationResult
import dev.etsys.pijbridge.settings.BridgeSettings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

class PiBridgeStartup : ProjectActivity {
    override suspend fun execute(project: Project) {
        logger<PiBridgeStartup>().info("PiJBridge starting for ${project.name}")
        BridgeService.getInstance(project).start()
        if (BridgeSettings.getInstance().state.autoInstallExtension) installExtension(project)
    }

    /** Check the installed extension; ask before installing/updating. Never break startup. */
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
            if (st.upToDate) return
            if (st.unmanaged) {
                val yes = withContext(Dispatchers.EDT) {
                    Messages.showYesNoDialog(project,
                        "An unmanaged PiJBridge installation exists at ${target.path} (no version stamp).\n" +
                        "Overwrite it with the bundled ${st.bundledVersion}? A backup is kept next to it.",
                        "PiJBridge", Messages.getWarningIcon()) == Messages.YES
                }
                if (!yes) return
                if (withContext(Dispatchers.IO) { ExtensionInstaller.installOrUpdate(target, bundled, force = true) } == InstallOutcome.INSTALLED) {
                    notify(project, "PiJBridge extension installed", "Previous files backed up. Start pi in the IDE terminal (or run /reload).")
                }
                return
            }
            if (st.hasLocalEdits) {
                notify(project, "PiJBridge extension has local edits",
                    "Bundled update skipped to preserve your changes in ${target.path}. Update from Settings › Tools › PiJBridge.")
                return
            }
            val msg = if (!st.installed)
                "Install the PiJBridge extension (${st.bundledVersion}) into pi's extensions dir?\n${target.path}"
            else
                "Update the PiJBridge extension ${st.installedVersion} → ${st.bundledVersion}?\n${target.path}"
            val yes = withContext(Dispatchers.EDT) {
                Messages.showYesNoDialog(project, msg, "PiJBridge", Messages.getQuestionIcon()) == Messages.YES
            }
            if (!yes) return
            when (withContext(Dispatchers.IO) { ExtensionInstaller.installOrUpdate(target, bundled) }) {
                InstallOutcome.INSTALLED -> notify(project, "PiJBridge extension installed", "Start pi in the IDE terminal (or run /reload).")
                InstallOutcome.UPDATED -> notify(project, "PiJBridge extension updated", "Run /reload in pi (or restart it) to apply.")
                else -> {}
            }
        } catch (e: Exception) {
            logger<PiBridgeStartup>().warn("PiJBridge extension auto-install failed", e)
        }
    }

    private fun notify(project: Project, title: String, body: String, type: NotificationType = NotificationType.INFORMATION) {
        NotificationGroupManager.getInstance().getNotificationGroup("PiJBridge")
            .createNotification(title, body, type).notify(project)
    }
}
