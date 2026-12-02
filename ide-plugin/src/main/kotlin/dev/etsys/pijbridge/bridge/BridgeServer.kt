package dev.etsys.pijbridge.bridge

import dev.etsys.pijbridge.rpc.JsonRpc
import dev.etsys.pijbridge.rpc.Parsed
import dev.etsys.pijbridge.rpc.ToolHandler
import io.ktor.server.application.install
import io.ktor.server.cio.CIO
import io.ktor.server.engine.EmbeddedServer
import io.ktor.server.engine.embeddedServer
import io.ktor.server.routing.routing
import io.ktor.server.websocket.WebSockets
import io.ktor.server.websocket.webSocket
import io.ktor.websocket.CloseReason
import io.ktor.websocket.DefaultWebSocketSession
import io.ktor.websocket.Frame
import io.ktor.websocket.close
import io.ktor.websocket.readText
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

/**
 * Multi-client JSON-RPC 2.0 over WebSocket server. One instance per IDE project.
 * Auth: ?token= query param, close 1008 on mismatch before any dispatch.
 */
class BridgeServer(
    private val host: String,
    private val port: Int,
    private val authToken: String,
    private val handlers: Map<String, ToolHandler>,
    private val notifications: (method: String, params: JsonObject, client: Client) -> Unit,
    private val scope: CoroutineScope,
    private val onConnected: (Client) -> Unit = {},
    private val onDisconnected: (Client) -> Unit = {},
) {
    class Client(val id: Long, @Volatile var pid: Long?) {
        internal lateinit var session: DefaultWebSocketSession

        suspend fun send(frame: String) {
            session.send(Frame.Text(frame))
        }
    }

    private val clientsMap = ConcurrentHashMap<Long, Client>()

    val clients: List<Client> get() = clientsMap.values.toList()

    companion object {
        // Globally unique across all servers/projects so the DiffTools (clientId, requestId)
        // registry cannot collide between two open IDE projects (Review Focus 5).
        private val idGen = AtomicLong(0)
    }

    private val engine: EmbeddedServer<*, *> = embeddedServer(CIO, host = host, port = port) {
        install(WebSockets) {
            pingPeriodMillis = 15_000
        }
        routing {
            webSocket("/pi-ide") {
                if (call.request.queryParameters["token"] != authToken) {
                    close(CloseReason(CloseReason.Codes.VIOLATED_POLICY, "invalid token"))
                    return@webSocket
                }
                handleClient(this)
            }
        }
    }

    fun start() {
        engine.start(wait = false)
    }

    fun stop() {
        engine.stop(500, 1500)
    }

    fun broadcast(method: String, params: JsonElement) {
        val frame = JsonRpc.notification(method, params)
        for (client in clients) {
            scope.launch { runCatching { client.send(frame) } }
        }
    }

    fun sendTo(clientId: Long, method: String, params: JsonElement) {
        val client = clientsMap[clientId] ?: return
        val frame = JsonRpc.notification(method, params)
        scope.launch { runCatching { client.send(frame) } }
    }

    private suspend fun handleClient(session: DefaultWebSocketSession) {
        val client = Client(idGen.incrementAndGet(), null)
        client.session = session
        clientsMap[client.id] = client
        // Per-client child scope: requests die with their client (tofix #9), and the
        // whole subtree dies with the service scope on dispose.
        val clientScope = CoroutineScope(SupervisorJob(scope.coroutineContext[Job]) + kotlinx.coroutines.Dispatchers.Default)
        onConnected(client)
        try {
            for (frame in session.incoming) {
                if (frame !is Frame.Text) continue
                when (val parsed = JsonRpc.parse(frame.readText())) {
                    is Parsed.Request -> clientScope.launch { dispatch(client, parsed) }
                    is Parsed.Notification -> notifications(parsed.method, parsed.params, client)
                    is Parsed.Invalid -> parsed.responseId?.let { rid ->
                        val frame = JsonRpc.error(rid, parsed.code, parsed.reason)
                        clientScope.launch { runCatching { client.send(frame) } }
                    }
                }
            }
        } finally {
            clientsMap.remove(client.id)
            // Close orphan tabs / abandon pending BEFORE cancelling the scope, so
            // DiffTools.cancelClient still sees the registered entries.
            onDisconnected(client)
            clientScope.cancel()
        }
    }

    private suspend fun dispatch(client: Client, req: Parsed.Request) {
        val handler = handlers[req.method]
        val response = if (handler == null) {
            JsonRpc.error(req.id, -32601, "Method not found: ${req.method}")
        } else {
            try {
                // Reserved keys give handlers the caller/request identity (DiffTools
                // keys its tab registry by (clientId, requestId)). Never sent back out.
                val params = JsonObject(
                    req.params + ("__clientId" to JsonPrimitive(client.id)) + ("__requestId" to req.id)
                )
                JsonRpc.response(req.id, handler.handle(params).toJson())
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                JsonRpc.error(req.id, -32603, e.message ?: e.toString())
            }
        }
        runCatching { client.send(response) }
    }
}