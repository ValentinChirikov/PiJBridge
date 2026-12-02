package dev.etsys.pijbridge.rpc

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.add
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class JsonRpcTest {

    @Test
    fun `parse request with id and params`() {
        val parsed = JsonRpc.parse("""{"jsonrpc":"2.0","id":1,"method":"openFile","params":{"filePath":"a"}}""")
        assertTrue(parsed is Parsed.Request, "expected Request, got $parsed")
        parsed as Parsed.Request
        assertEquals(JsonPrimitive(1), parsed.id)
        assertEquals("openFile", parsed.method)
        assertEquals(JsonPrimitive("a"), parsed.params["filePath"])
    }

    @Test
    fun `parse notification without id`() {
        val parsed = JsonRpc.parse("""{"jsonrpc":"2.0","method":"ide_connected","params":{"pid":42}}""")
        assertTrue(parsed is Parsed.Notification, "expected Notification, got $parsed")
        parsed as Parsed.Notification
        assertEquals("ide_connected", parsed.method)
        assertEquals(JsonPrimitive(42), parsed.params["pid"])
    }

    @Test
    fun `missing params becomes empty object`() {
        val parsed = JsonRpc.parse("""{"jsonrpc":"2.0","id":7,"method":"get_settings"}""")
        assertTrue(parsed is Parsed.Request)
        assertEquals(JsonObject(emptyMap()), (parsed as Parsed.Request).params)
    }

    @Test
    fun `garbage is invalid`() {
        assertTrue(JsonRpc.parse("not json at all") is Parsed.Invalid)
        assertTrue(JsonRpc.parse("""{"hello":"world"}""") is Parsed.Invalid)
        assertTrue(JsonRpc.parse("""{"jsonrpc":"2.0","id":1}""") is Parsed.Invalid)
    }

    @Test
    fun `response survives round trip with matching id`() {
        val result = buildJsonObject { putJsonArray("files") { add("a") } }
        val frame = JsonRpc.response(JsonPrimitive(1), result)
        val back = Json.parseToJsonElement(frame).jsonObject
        assertEquals(JsonPrimitive("2.0"), back["jsonrpc"])
        assertEquals(JsonPrimitive(1), back["id"])
        assertEquals(result, back["result"])
        // parse classifies only requests/notifications — a response frame is Invalid
        assertTrue(JsonRpc.parse(frame) is Parsed.Invalid)
    }

    @Test
    fun `error frame carries code and message`() {
        val frame = JsonRpc.error(JsonPrimitive(3), -32601, "Method not found")
        val back = Json.parseToJsonElement(frame).jsonObject
        assertEquals(JsonPrimitive(3), back["id"])
        val err = back["error"]!!.jsonObject
        assertEquals(JsonPrimitive(-32601), err["code"])
        assertEquals(JsonPrimitive("Method not found"), err["message"])
    }

    @Test
    fun `notification frame has no id`() {
        val frame = JsonRpc.notification("selection_changed", buildJsonObject { put("text", "x") })
        val back = Json.parseToJsonElement(frame).jsonObject
        assertEquals(JsonPrimitive("selection_changed"), back["method"])
        assertTrue("id" !in back)
    }

    @Test
    fun `tool result json embeds serialized payload as text`() {
        val payload = Json.parseToJsonElement("""{"files":["a"]}""")
        val result = ToolResult.json(payload).toJson()
        val content = result["content"]!!.jsonArray
        assertEquals(JsonPrimitive("text"), content[0].jsonObject["type"])
        assertEquals("""{"files":["a"]}""", content[0].jsonObject["text"]!!.jsonPrimitive.content)
        assertEquals(JsonPrimitive(false), result["isError"])
    }

    @Test
    fun `tool result text and error helpers`() {
        val ok = ToolResult.text("OK").toJson()
        assertEquals(JsonPrimitive("OK"), ok["content"]!!.jsonArray[0].jsonObject["text"])
        assertEquals(JsonPrimitive(false), ok["isError"])
        val err = ToolResult.error("boom").toJson()
        assertEquals(JsonPrimitive("boom"), err["content"]!!.jsonArray[0].jsonObject["text"])
        assertEquals(JsonPrimitive(true), err["isError"])
    }
}
// ---- tofix #11: protocol error classification ----

class JsonRpcErrorClassTest {

    private fun invalid(frame: String): Parsed.Invalid = JsonRpc.parse(frame) as Parsed.Invalid

    @org.junit.jupiter.api.Test
    fun `malformed JSON is parse error -32700 with null response id`() {
        val p = invalid("not json at all")
        org.junit.jupiter.api.Assertions.assertEquals(-32700, p.code)
        org.junit.jupiter.api.Assertions.assertEquals(kotlinx.serialization.json.JsonNull, p.responseId)
    }

    @org.junit.jupiter.api.Test
    fun `non-object frame is invalid request -32600`() {
        org.junit.jupiter.api.Assertions.assertEquals(-32600, invalid("[1,2,3]").code)
        org.junit.jupiter.api.Assertions.assertEquals(-32600, invalid("""{"hello":"world"}""").code)
    }

    @org.junit.jupiter.api.Test
    fun `missing method keeps the request id for the error response`() {
        val p = invalid("""{"jsonrpc":"2.0","id":7}""")
        org.junit.jupiter.api.Assertions.assertEquals(-32600, p.code)
        org.junit.jupiter.api.Assertions.assertEquals(kotlinx.serialization.json.JsonPrimitive(7), p.responseId)
    }

    @org.junit.jupiter.api.Test
    fun `non-object params is invalid params -32602 with id`() {
        val p = invalid("""{"jsonrpc":"2.0","id":7,"method":"m","params":"str"}""")
        org.junit.jupiter.api.Assertions.assertEquals(-32602, p.code)
        org.junit.jupiter.api.Assertions.assertEquals(kotlinx.serialization.json.JsonPrimitive(7), p.responseId)
    }

    @org.junit.jupiter.api.Test
    fun `notification with invalid params stays silent`() {
        val p = invalid("""{"jsonrpc":"2.0","method":"m","params":"str"}""")
        org.junit.jupiter.api.Assertions.assertEquals(-32602, p.code)
        org.junit.jupiter.api.Assertions.assertNull(p.responseId)
    }
}
