package dev.etsys.pijbridge.bridge

import dev.etsys.pijbridge.bridge.tools.DiffTools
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
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** tofix #11 (server): invalid frames get protocol errors; tofix #22: Pi-only diff marker. */
class ProtocolAndMarkerTest {

    private fun withServer(block: suspend (io.ktor.client.HttpClient, Int) -> Unit) {
        val port = LockFile.findFreePort()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val server = BridgeServer("127.0.0.1", port, "tok",
            mapOf("echo" to ToolHandler { ToolResult.text("echo") }), { _, _, _ -> }, scope)
        server.start()
        val client = HttpClient(CIO) { install(ClientWebSockets) }
        try {
            runBlocking { withTimeout(15_000) { block(client, port) } }
        } finally {
            client.close(); server.stop(); scope.cancel()
        }
    }

    private fun errorOf(frame: Frame): kotlinx.serialization.json.JsonObject =
        Json.parseToJsonElement((frame as Frame.Text).readText()).jsonObject["error"]!!.jsonObject

    @Test
    fun `malformed JSON gets -32700 with null id, then normal requests work`() = withServer { client, port ->
        client.webSocket("ws://127.0.0.1:$port/pi-ide?token=tok") {
            send(Frame.Text("this is not json"))
            val err = errorOf(incoming.receive())
            assertEquals(-32700, err["code"]!!.jsonPrimitive.int)
            send(Frame.Text(buildJsonObject { put("jsonrpc", "2.0"); put("id", 1); put("method", "echo"); put("params", JsonObject(emptyMap())) }.toString()))
            val resp = Json.parseToJsonElement((incoming.receive() as Frame.Text).readText()).jsonObject
            assertTrue("echo" in resp["result"].toString())
        }
        Unit
    }

    @Test
    fun `request without method gets -32600 with its id`() = withServer { client, port ->
        client.webSocket("ws://127.0.0.1:$port/pi-ide?token=tok") {
            send(Frame.Text("""{"jsonrpc":"2.0","id":9}"""))
            val frame = Json.parseToJsonElement((incoming.receive() as Frame.Text).readText()).jsonObject
            assertEquals(JsonPrimitive(9), frame["id"])
            assertEquals(-32600, frame["error"]!!.jsonObject["code"]!!.jsonPrimitive.int)
        }
        Unit
    }

    @Test
    fun `non-object params gets -32602`() = withServer { client, port ->
        client.webSocket("ws://127.0.0.1:$port/pi-ide?token=tok") {
            send(Frame.Text("""{"jsonrpc":"2.0","id":3,"method":"echo","params":"str"}"""))
            val err = errorOf(incoming.receive())
            assertEquals(-32602, err["code"]!!.jsonPrimitive.int)
        }
        Unit
    }

    @Test
    fun `diff extension guards on the Pi marker`() {
        val marked = object : com.intellij.diff.requests.DiffRequest() { override fun getTitle(): String? = null }
        marked.putUserData(DiffTools.PI_DIFF_MARKER, true)
        val unmarked = object : com.intellij.diff.requests.DiffRequest() { override fun getTitle(): String? = null }
        assertTrue(DiffViewerExtension.isPiDiff(marked))
        org.junit.jupiter.api.Assertions.assertFalse(DiffViewerExtension.isPiDiff(unmarked))
    }
}
