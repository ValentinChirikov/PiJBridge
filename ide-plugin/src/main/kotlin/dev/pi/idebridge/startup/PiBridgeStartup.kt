package dev.pi.idebridge.startup

import com.intellij.notification.NotificationGroupManager
import com.intellij.notification.NotificationType
import com.intellij.openapi.diagnostic.logger
import com.intellij.openapi.project.Project
import com.intellij.openapi.startup.ProjectActivity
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
        if (BridgeSettings.getInstance().state.autoInstallExtension) {
            withContext(Dispatchers.IO) { installExtension(project) }
        }
    }

    /** Best-effort: never break project startup. Notifies on install/update/skip. */
    private fun installExtension(project: Project) {
        try {
            val bundled = ExtensionInstaller.fromClasspath() ?: return
            val home = File(System.getProperty("user.home"))
            val target = ExtensionInstaller.targetDir(home, System.getenv())
            val outcome = ExtensionInstaller.installOrUpdate(target, bundled)
            val (title, body) = when (outcome) {
                InstallOutcome.INSTALLED ->
                    "pi-ide extension installed" to "Installed to ${target.path}. Start pi in the IDE terminal (or run /reload)."
                InstallOutcome.UPDATED ->
                    "pi-ide extension updated" to "Run /reload in pi (or restart it) to apply the new version."
                InstallOutcome.SKIPPED_LOCAL_EDITS ->
                    "pi-ide extension has local edits" to "Bundled update skipped to preserve your changes in ${target.path}."
                InstallOutcome.UP_TO_DATE -> return
            }
            NotificationGroupManager.getInstance().getNotificationGroup("Pi IDE Bridge")
                .createNotification(title, body, NotificationType.INFORMATION).notify(project)
        } catch (e: Exception) {
            logger<PiBridgeStartup>().warn("pi-ide extension auto-install failed", e)
        }
    }
}
