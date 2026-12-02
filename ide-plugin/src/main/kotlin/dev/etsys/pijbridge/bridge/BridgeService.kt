package dev.etsys.pijbridge.bridge

import com.intellij.openapi.Disposable
import com.intellij.openapi.application.ApplicationNamesInfo
import com.intellij.openapi.components.Service
import com.intellij.openapi.components.service
import com.intellij.openapi.diagnostic.logger
import com.intellij.openapi.module.ModuleManager
import com.intellij.openapi.project.Project
import com.intellij.openapi.roots.ModuleRootManager
import com.intellij.openapi.util.SystemInfo
import dev.etsys.pijbridge.bridge.tools.DiagnosticTools
import dev.etsys.pijbridge.bridge.tools.DiffTools
import dev.etsys.pijbridge.bridge.tools.EditorTools
import dev.etsys.pijbridge.bridge.tools.FileTools
import dev.etsys.pijbridge.bridge.tools.SelectionTool
import dev.etsys.pijbridge.rpc.ToolHandler
import dev.etsys.pijbridge.settings.BridgeSettings
import dev.etsys.pijbridge.util.PathUtil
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
    private var boundHost: String? = null
    private var authToken: String? = null
    var workspaceFolders: List<String> = emptyList()
        private set
    var notifier: ContextNotifier? = null
        private set

    private val handlers = mutableMapOf<String, ToolHandler>()

    /** Failure-atomic (tofix #10): bind first, publish discovery metadata only after the
     * server is up; any failure rolls back all state so a later retry can succeed. */
    fun start() {
        start(LockFile.findFreePort(), LockFile.newToken())
    }

    private fun start(newPort: Int, token: String) {
        if (server != null) return
        workspaceFolders = computeWorkspaceFolders()
        val settings = BridgeSettings.getInstance().state
        val host = hostFor(settings.bindAllInterfaces)

        registerTools()

        val srv = BridgeServer(
            host = host,
            port = newPort,
            authToken = token,
            handlers = handlers,
            notifications = { method, params, client -> onNotification(method, params, client) },
            scope = scope,
            onConnected = { client -> log.info("pi client ${client.id} connected") },
            onDisconnected = { client -> DiffTools.cancelClient(client) },
        )
        var lockCreated = false
        try {
            srv.start() // throws on bind failure (verified by BridgeServerBindTest)
            LockFile.create(
                newPort,
                LockInfo(
                    workspaceFolders = workspaceFolders,
                    pid = ProcessHandle.current().pid(),
                    ideName = ApplicationNamesInfo.getInstance().fullProductNameWithEdition,
                    runningInWindows = SystemInfo.isWindows,
                    authToken = token,
                ),
            )
            lockCreated = true
            server = srv
            port = newPort
            boundHost = host
            authToken = token
            notifier = ContextNotifier(project, this, scope).also { it.start() }
            log.info("PiJBridge listening on $host:$newPort for ${project.name}")
        } catch (e: Exception) {
            runCatching { srv.stop() }
            if (lockCreated) runCatching { LockFile.delete(newPort) }
            runCatching { notifier?.stop() } // a half-started notifier must not leak listeners
            server = null
            port = -1
            boundHost = null
            authToken = null
            notifier = null
            log.warn("PiJBridge start failed for ${project.name}", e)
            runCatching {
                com.intellij.notification.NotificationGroupManager.getInstance().getNotificationGroup("PiJBridge")
                    .createNotification("PiJBridge failed to start", e.message ?: e.toString(),
                        com.intellij.notification.NotificationType.WARNING)
                    .notify(project)
            }
        }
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

    /** Stop everything the current run owns and rebind (bind-all apply, tofix #14).
     * REUSES port + token: pi discovery is env-only (PI_IDE_PORT fixed at launch), so a
     * new port/token would permanently orphan every running pi session (review I2). */
    fun restart() {
        val oldPort = port
        val oldToken = authToken
        notifier?.stop()
        notifier = null
        server?.stop()
        server = null
        if (port > 0) LockFile.delete(port)
        port = -1
        boundHost = null
        authToken = null
        start(if (oldPort > 0) oldPort else LockFile.findFreePort(), oldToken ?: LockFile.newToken())
    }

    /** Rebind only when the running server's host no longer matches the setting. */
    fun rebindIfNeeded() {
        if (needsRebind(server != null, boundHost, BridgeSettings.getInstance().state.bindAllInterfaces)) {
            log.info("PiJBridge rebinding: bind-all setting changed")
            restart()
        }
    }

    override fun dispose() {
        notifier?.stop()
        notifier = null
        server?.stop()
        server = null
        if (port > 0) LockFile.delete(port)
        scope.cancel()
        log.info("PiJBridge stopped for ${project.name}")
    }

    companion object {
        fun getInstance(p: Project): BridgeService = p.service()

        internal fun hostFor(bindAll: Boolean): String = if (bindAll) "0.0.0.0" else "127.0.0.1"

        internal fun needsRebind(running: Boolean, boundHost: String?, bindAll: Boolean): Boolean =
            running && boundHost != hostFor(bindAll)
    }
}