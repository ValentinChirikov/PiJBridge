package dev.pi.idebridge.rpc

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject

sealed interface Parsed {
    data class Request(val id: JsonElement, val method: String, val params: JsonObject) : Parsed
    data class Notification(val method: String, val params: JsonObject) : Parsed
    data class Invalid(val reason: String) : Parsed
}

/** JSON-RPC 2.0 framing over WS text frames. Classifies only requests/notifications. */
object JsonRpc {

    fun parse(frame: String): Parsed {
        val obj = try {
            Json.parseToJsonElement(frame) as? JsonObject
                ?: return Parsed.Invalid("frame is not a JSON object")
        } catch (e: Exception) {
            return Parsed.Invalid("malformed JSON: ${e.message}")
        }
        if ((obj["jsonrpc"] as? JsonPrimitive)?.content != "2.0") {
            return Parsed.Invalid("missing or wrong jsonrpc version")
        }
        val method = (obj["method"] as? JsonPrimitive)?.takeIf { it.isString }?.content
            ?: return Parsed.Invalid("missing method")
        val params = when (val p = obj["params"]) {
            null -> JsonObject(emptyMap())
            is JsonObject -> p
            else -> return Parsed.Invalid("params is not an object")
        }
        val id = obj["id"]
        return if (id != null) Parsed.Request(id, method, params) else Parsed.Notification(method, params)
    }

    fun response(id: JsonElement, result: JsonElement): String =
        buildJsonObject {
            put("jsonrpc", "2.0")
            put("id", id)
            put("result", result)
        }.toString()

    fun error(id: JsonElement, code: Int, message: String): String =
        buildJsonObject {
            put("jsonrpc", "2.0")
            put("id", id)
            putJsonObject("error") {
                put("code", code)
                put("message", message)
            }
        }.toString()

    fun notification(method: String, params: JsonElement): String =
        buildJsonObject {
            put("jsonrpc", "2.0")
            put("method", method)
            put("params", params)
        }.toString()
}