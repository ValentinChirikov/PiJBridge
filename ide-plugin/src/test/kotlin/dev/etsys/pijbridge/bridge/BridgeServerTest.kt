package dev.etsys.pijbridge.bridge

import dev.etsys.pijbridge.rpc.ToolHandler
import dev.etsys.pijbridge.rpc.ToolResult
import io.ktor.client.HttpClient
import io.ktor.client.engine.cio.CIO
import io.ktor.client.plugins.websocket.WebSockets as ClientWebSockets
import io.ktor.client.plugins.websocket.webSocket
import io.ktor.websocket.Frame
import io.ktor.websocket.readText
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import kotlinx.serialization.json.put
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.util.concurrent.ConcurrentLinkedQueue

class BridgeServerTest {

    private fun request(id: Int, method: String, params: JsonObject = JsonObject(emptyMap())): String =
        buildJsonObject {
            put("jsonrpc", "2.0")
            put("id", id)
            put("method", method)
            put("params", params)
        }.toString()

    private fun parse(frame: Frame): JsonObject =
        Json.parseToJsonElement((frame as Frame.Text).readText()).jsonObject

    private suspend fun await(cond: () -> Boolean) {
        withTimeout(5000) { while (!cond()) delay(20) }
    }

    private fun <T> withServer(
        host: String = "127.0.0.1",
        handlers: Map<String, ToolHandler> = mapOf(
            "echo" to ToolHandler { delay(50); ToolResult.text("echo") },
            "slow" to ToolHandler { delay(400); ToolResult.text("slow") },
            "fast" to ToolHandler { ToolResult.text("fast") },
            "boom" to ToolHandler { error("handler exploded") },
        ),
        notifications: (String, JsonObject, BridgeServer.Client) -> Unit = { m, p, c ->
            if (m == "ide_connected") c.pid = p["pid"]?.jsonPrimitive?.long
        },
        block: suspend (BridgeServer, HttpClient, Int) -> T,
    ): T {
        val port = LockFile.findFreePort()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val server = BridgeServer(host, port, "tok", handlers, notifications, scope)
        server.start()
        val client = HttpClient(CIO) { install(ClientWebSockets) }
        return try {
            runBlocking { withTimeout(20_000) { block(server, client, port) } }
        } finally {
            client.close()
            server.stop()
            scope.cancel()
        }
    }

    private fun url(port: Int, token: String = "tok") = "ws://127.0.0.1:$port/pi-ide?token=$token"

    @Test
    fun `correct token round-trips request and response`() = withServer { server, client, port ->
        client.webSocket(url(port)) {
            send(Frame.Text(request(1, "echo")))
            val resp = parse(incoming.receive())
            assertEquals(JsonPrimitive(1), resp["id"])
            val content = resp["result"]!!.jsonObject["content"]!!.toString()
            assertTrue("echo" in content, content)
        }
        Unit
    }

    @Test
    fun `wrong token closes with 1008`() = withServer { _, client, port ->
        client.webSocket(url(port, "wrong")) {
            val reason = withTimeout(5000) { closeReason.await() }
            assertEquals(1008.toShort(), reason?.code)
        }
        Unit
    }

    @Test
    fun `missing token closes with 1008`() = withServer { _, client, port ->
        client.webSocket("ws://127.0.0.1:$port/pi-ide") {
            val reason = withTimeout(5000) { closeReason.await() }
            assertEquals(1008.toShort(), reason?.code)
        }
        Unit
    }

    @Test
    fun `wrong token rejected on bind-all interfaces too`() =
        withServer(host = "0.0.0.0") { _, client, port ->
            client.webSocket(url(port, "nope")) {
                val reason = withTimeout(5000) { closeReason.await() }
                assertEquals(1008.toShort(), reason?.code)
            }
            Unit
        }

    @Test
    fun `broadcast reaches all clients, sendTo only one`() = withServer { server, client, port ->
        client.webSocket(url(port)) {
            val a = this
            client.webSocket(url(port)) {
                val b = this
                await { server.clients.size == 2 }
                val ids = server.clients.map { it.id }
                server.broadcast("selection_changed", buildJsonObject { put("text", "x") })
                val ra = parse(withTimeout(5000) { a.incoming.receive() })
                val rb = parse(withTimeout(5000) { b.incoming.receive() })
                assertEquals(JsonPrimitive("selection_changed"), ra["method"])
                assertEquals(JsonPrimitive("selection_changed"), rb["method"])

                server.sendTo(ids[0], "at_mentioned", buildJsonObject { put("filePath", "a.kt") })
                val target = if (server.clients[0].id == ids[0]) a else b
                val other = if (target === a) b else a
                val rt = parse(withTimeout(5000) { target.incoming.receive() })
                assertEquals(JsonPrimitive("at_mentioned"), rt["method"])
                assertNull(withTimeoutOrNull(300) { other.incoming.receive() })
            }
        }
        Unit
    }

    @Test
    fun `slow handler does not block other clients`() = withServer { _, client, port ->
        val order = ConcurrentLinkedQueue<String>()
        client.webSocket(url(port)) {
            val a = this
            send(Frame.Text(request(1, "slow")))
            delay(100) // slow handler is now in flight on client A
            client.webSocket(url(port)) {
                send(Frame.Text(request(1, "fast")))
                parse(withTimeout(5000) { incoming.receive() })
                order.add("B")
            }
            parse(withTimeout(5000) { a.incoming.receive() })
            order.add("A")
        }
        assertEquals(listOf("B", "A"), order.toList())
    }

    @Test
    fun `slow handler does not block later frames on same client`() = withServer { _, client, port ->
        client.webSocket(url(port)) {
            send(Frame.Text(request(1, "slow")))
            send(Frame.Text(request(2, "fast")))
            val first = parse(withTimeout(5000) { incoming.receive() })
            assertEquals(JsonPrimitive(2), first["id"], "fast request must answer before slow one")
            val second = parse(withTimeout(5000) { incoming.receive() })
            assertEquals(JsonPrimitive(1), second["id"])
        }
        Unit
    }

    @Test
    fun `unknown method returns -32601`() = withServer { _, client, port ->
        client.webSocket(url(port)) {
            send(Frame.Text(request(9, "no_such_method")))
            val resp = parse(withTimeout(5000) { incoming.receive() })
            assertEquals(JsonPrimitive(-32601), resp["error"]!!.jsonObject["code"])
        }
        Unit
    }

    @Test
    fun `handler throw returns -32603 with message`() = withServer { _, client, port ->
        client.webSocket(url(port)) {
            send(Frame.Text(request(9, "boom")))
            val resp = parse(withTimeout(5000) { incoming.receive() })
            val err = resp["error"]!!.jsonObject
            assertEquals(JsonPrimitive(-32603), err["code"])
            assertTrue("handler exploded" in err["message"]!!.jsonPrimitive.content)
        }
        Unit
    }

    @Test
    fun `onDisconnected fires when a client drops`() {
        val disconnected = java.util.concurrent.ConcurrentLinkedQueue<Long>()
        val port = LockFile.findFreePort()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val server = BridgeServer(
            "127.0.0.1", port, "tok", emptyMap(), { _, _, _ -> }, scope,
            onDisconnected = { c -> disconnected.add(c.id) },
        )
        server.start()
        val client = HttpClient(CIO) { install(ClientWebSockets) }
        try {
            runBlocking {
                withTimeout(10_000) {
                    client.webSocket(url(port)) {
                        await { server.clients.size == 1 }
                        val id = server.clients[0].id
                        send(Frame.Close())
                        await { disconnected.contains(id) }
                        assertTrue(disconnected.contains(id))
                    }
                }
            }
        } finally {
            client.close(); server.stop(); scope.cancel()
        }
    }

    @Test
    fun `client ids are globally unique across servers (two projects)`() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val port1 = LockFile.findFreePort()
        val port2 = LockFile.findFreePort()
        val s1 = BridgeServer("127.0.0.1", port1, "tok", emptyMap(), { _, _, _ -> }, scope)
        val s2 = BridgeServer("127.0.0.1", port2, "tok", emptyMap(), { _, _, _ -> }, scope)
        s1.start(); s2.start()
        val client = HttpClient(CIO) { install(ClientWebSockets) }
        try {
            runBlocking {
                withTimeout(10_000) {
                    client.webSocket(url(port1)) {
                        client.webSocket(url(port2)) {
                            await { s1.clients.size == 1 && s2.clients.size == 1 }
                            assertNotEquals(s1.clients[0].id, s2.clients[0].id, "client ids must be unique across projects")
                        }
                    }
                }
            }
        } finally {
            client.close(); s1.stop(); s2.stop(); scope.cancel()
        }
    }

    @Test
    fun `ide_connected notification sets client pid via callback`() = withServer { server, client, port ->
        client.webSocket(url(port)) {
            send(
                Frame.Text(
                    buildJsonObject {
                        put("jsonrpc", "2.0")
                        put("method", "ide_connected")
                        put("params", buildJsonObject { put("pid", 7) })
                    }.toString()
                )
            )
            await { server.clients.singleOrNull()?.pid == 7L }
            assertEquals(7L, server.clients.single().pid)
        }
        Unit
    }
}
// ---- tofix #10: bind failure must be observable from start() ----

class BridgeServerBindTest {

    @Test
    fun `start on an occupied port throws`() {
        java.net.ServerSocket(0).use { occupied ->
            val server = BridgeServer(
                host = "127.0.0.1",
                port = occupied.localPort,
                authToken = "t",
                handlers = emptyMap(),
                notifications = { _, _, _ -> },
                scope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
            )
            try {
                org.junit.jupiter.api.Assertions.assertThrows(Exception::class.java) {
                    runBlocking { server.start() }
                }
            } finally {
                runCatching { server.stop() }
            }
        }
    }
}

// ---- Review I2: rebind must keep port+token so env-discovered pi sessions survive ----

class BridgeServerRebindTest {

    @Test
    fun `same port and token accept reconnects after a host rebind`() {
        val port = LockFile.findFreePort()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val handlers = mapOf("echo" to ToolHandler { ToolResult.text("echo") })
        val client = HttpClient(CIO) { install(ClientWebSockets) }
        val url = "ws://127.0.0.1:$port/pi-ide?token=tok"
        try {
            val s1 = BridgeServer("127.0.0.1", port, "tok", handlers, { _, _, _ -> }, scope)
            s1.start()
            runBlocking {
                withTimeout(10_000) {
                    client.webSocket(url) {
                        send(Frame.Text(buildJsonObject { put("jsonrpc", "2.0"); put("id", 1); put("method", "echo"); put("params", JsonObject(emptyMap())) }.toString()))
                        assertTrue("echo" in (incoming.receive() as Frame.Text).readText())
                    }
                }
            }
            s1.stop()
            // Rebind to 0.0.0.0 with the SAME port+token: existing client URLs must keep working.
            val s2 = BridgeServer("0.0.0.0", port, "tok", handlers, { _, _, _ -> }, scope)
            s2.start()
            try {
                runBlocking {
                    withTimeout(10_000) {
                        client.webSocket(url) {
                            send(Frame.Text(buildJsonObject { put("jsonrpc", "2.0"); put("id", 2); put("method", "echo"); put("params", JsonObject(emptyMap())) }.toString()))
                            assertTrue("echo" in (incoming.receive() as Frame.Text).readText())
                        }
                    }
                }
            } finally {
                s2.stop()
            }
        } finally {
            client.close()
            scope.cancel()
        }
    }
}
