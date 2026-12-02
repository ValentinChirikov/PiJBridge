package dev.etsys.pijbridge.bridge

import dev.etsys.pijbridge.bridge.tools.DiffTools
import dev.etsys.pijbridge.rpc.ToolHandler
import dev.etsys.pijbridge.rpc.ToolResult
import io.ktor.client.HttpClient
import io.ktor.client.engine.cio.CIO
import io.ktor.client.plugins.websocket.WebSockets as ClientWebSockets
import io.ktor.client.plugins.websocket.webSocket
import io.ktor.websocket.Frame
import io.ktor.websocket.close
import io.ktor.websocket.readText
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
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
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** tofix #9: requests must die with their client; tofix #21: tombstones must be bounded. */
class DiffLifecycleTest {

    private fun request(id: Int, method: String): String =
        buildJsonObject { put("jsonrpc", "2.0"); put("id", id); put("method", method); put("params", JsonObject(emptyMap())) }.toString()

    @Test
    fun `disconnect cancels in-flight requests of that client only`() {
        val started = CompletableDeferred<Unit>()
        val wasCancelled = CompletableDeferred<Boolean>()
        val handlers = mapOf(
            "hang" to ToolHandler {
                started.complete(Unit)
                try {
                    delay(60_000)
                    ToolResult.text("done")
                } catch (e: CancellationException) {
                    wasCancelled.complete(true)
                    throw e
                }
            },
            "echo" to ToolHandler { ToolResult.text("echo") },
        )
        val port = LockFile.findFreePort()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val server = BridgeServer("127.0.0.1", port, "tok", handlers, { _, _, _ -> }, scope)
        server.start()
        val client = HttpClient(CIO) { install(ClientWebSockets) }
        try {
            runBlocking {
                withTimeout(15_000) {
                    // Client 1 starts a hanging request, then disconnects.
                    withTimeoutOrNull(3000) {
                        client.webSocket("ws://127.0.0.1:$port/pi-ide?token=tok") {
                            send(Frame.Text(request(1, "hang")))
                            started.await()
                            close()
                        }
                    }
                    assertEquals(true, withTimeoutOrNull(3000) { wasCancelled.await() },
                        "in-flight request must be cancelled on disconnect")
                    // Client 2 is unaffected.
                    client.webSocket("ws://127.0.0.1:$port/pi-ide?token=tok") {
                        send(Frame.Text(request(2, "echo")))
                        val resp = Json.parseToJsonElement((incoming.receive() as Frame.Text).readText()).jsonObject
                        assertTrue("echo" in resp["result"].toString())
                    }
                }
            }
        } finally {
            client.close()
            server.stop()
            scope.cancel()
        }
    }

    // ---- bounded tombstones (tofix #21) ----

    @Test
    fun `tombstone consumed by late registration`() {
        val t = DiffTools.Tombstones()
        t.add("1:5")
        assertTrue(t.consume("1:5"))
        assertFalse(t.consume("1:5"), "single use")
    }

    @Test
    fun `expired tombstone does not cancel a fresh registration`() {
        var now = 1000L
        val t = DiffTools.Tombstones(ttlMs = 60_000, clock = { now })
        t.add("1:5")
        now += 61_000
        assertFalse(t.consume("1:5"))
    }

    @Test
    fun `cancelClient purges that client's tombstones only`() {
        val t = DiffTools.Tombstones()
        t.add("1:5")
        t.add("1:6")
        t.add("2:5")
        t.purgeClient("1:")
        assertFalse(t.consume("1:5"))
        assertFalse(t.consume("1:6"))
        assertTrue(t.consume("2:5"))
    }

    @Test
    fun `tombstones stay bounded under arbitrary cancellations`() {
        var now = 0L
        val t = DiffTools.Tombstones(ttlMs = 60_000, clock = { now })
        repeat(1000) { i ->
            now += 100
            t.add("9:$i")
        }
        assertTrue(t.size() <= 601, "tombstones grew unbounded: ${t.size()}")
    }
}