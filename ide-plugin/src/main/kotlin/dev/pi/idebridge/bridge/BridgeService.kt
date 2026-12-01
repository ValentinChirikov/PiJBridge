package dev.pi.idebridge.bridge

import com.intellij.openapi.Disposable
import com.intellij.openapi.application.ApplicationNamesInfo
import com.intellij.openapi.components.Service
import com.intellij.openapi.components.service
import com.intellij.openapi.diagnostic.logger
import com.intellij.openapi.module.ModuleManager
import com.intellij.openapi.project.Project
import com.intellij.openapi.roots.ModuleRootManager
import com.intellij.openapi.util.SystemInfo
import dev.pi.idebridge.bridge.tools.DiagnosticTools
import dev.pi.idebridge.bridge.tools.DiffTools
import dev.pi.idebridge.bridge.tools.EditorTools
import dev.pi.idebridge.bridge.tools.FileTools
import dev.pi.idebridge.bridge.tools.SelectionTool
import dev.pi.idebridge.rpc.ToolHandler
import dev.pi.idebridge.settings.BridgeSettings
import dev.pi.idebridge.util.PathUtil
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull

/**
 * Per-project bridge: owns the WS server, lockfile, and tool handlers.
 * One instance per open IDE project; serves any number of pi sessions.
 */
@Service(Service.Level.PROJECT)
class BridgeService(private val project: Project) : Disposable {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val log = logger<BridgeService>()

    var port: Int = -1
        private set
    var server: BridgeServer? = null
        private set
    var workspaceFolders: List<String> = emptyList()
        private set
    var notifier: ContextNotifier? = null
        private set

    private val handlers = mutableMapOf<String, ToolHandler>()

    fun start() {
        if (server != null) return
        workspaceFolders = computeWorkspaceFolders()
        val settings = BridgeSettings.getInstance().state
        val host = if (settings.bindAllInterfaces) "0.0.0.0" else "127.0.0.1"
        port = LockFile.findFreePort()
        val token = LockFile.newToken()

        registerTools()

        val srv = BridgeServer(
            host = host,
            port = port,
            authToken = token,
            handlers = handlers,
            notifications = { method, params, client -> onNotification(method, params, client) },
            scope = scope,
            onConnected = { client -> log.info("pi client ${client.id} connected") },
            onDisconnected = { client -> DiffTools.cancelClient(client) },
        )
        server = srv

        LockFile.create(
            port,
            LockInfo(
                workspaceFolders = workspaceFolders,
                pid = ProcessHandle.current().pid(),
                ideName = ApplicationNamesInfo.getInstance().fullProductNameWithEdition,
                runningInWindows = SystemInfo.isWindows,
                authToken = token,
            ),
        )
        srv.start()
        notifier = ContextNotifier(project, this, scope).also { it.start() }
        log.info("Pi IDE Bridge listening on $host:$port for ${project.name}")
    }

    private fun registerTools() {
        FileTools.register(handlers, project)
        EditorTools.register(handlers, project)
        SelectionTool.register(handlers, project)
        DiffTools.register(handlers, project)
        DiagnosticTools.register(handlers, project)
    }

    private fun onNotification(method: String, params: kotlinx.serialization.json.JsonObject, client: BridgeServer.Client) {
        when (method) {
            "ide_connected" -> client.pid = params["pid"]?.jsonPrimitive?.longOrNull
            "diff_cancel" -> DiffTools.cancel(client, params)
        }
    }

    private fun computeWorkspaceFolders(): List<String> {
        val folders = linkedSetOf<String>()
        project.basePath?.let { folders.add(PathUtil.normalize(it)) }
        val base = project.basePath?.let { PathUtil.normalize(it) }
        for (module in ModuleManager.getInstance(project).modules) {
            for (root in ModuleRootManager.getInstance(module).contentRoots) {
                val norm = PathUtil.normalize(root.path)
                if (base == null || !PathUtil.isInside(norm, listOf(base))) {
                    folders.add(norm)
                }
            }
        }
        return folders.toList()
    }

    fun broadcast(method: String, params: JsonElement) {
        server?.broadcast(method, params)
    }

    fun sendTo(clientId: Long, method: String, params: JsonElement) {
        server?.sendTo(clientId, method, params)
    }

    fun clients(): List<BridgeServer.Client> = server?.clients ?: emptyList()

    override fun dispose() {
        notifier = null
        server?.stop()
        server = null
        if (port > 0) LockFile.delete(port)
        scope.cancel()
        log.info("Pi IDE Bridge stopped for ${project.name}")
    }

    companion object {
        fun getInstance(p: Project): BridgeService = p.service()
    }
}