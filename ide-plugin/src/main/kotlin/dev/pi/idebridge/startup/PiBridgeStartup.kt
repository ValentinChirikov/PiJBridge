package dev.pi.idebridge.startup

import com.intellij.openapi.diagnostic.logger
import com.intellij.openapi.project.Project
import com.intellij.openapi.startup.ProjectActivity
import dev.pi.idebridge.bridge.BridgeService

class PiBridgeStartup : ProjectActivity {
    override suspend fun execute(project: Project) {
        logger<PiBridgeStartup>().info("Pi IDE Bridge starting for ${project.name}")
        BridgeService.getInstance(project).start()
    }
}