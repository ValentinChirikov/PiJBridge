package dev.etsys.pijbridge.rpc

import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.addJsonObject

/** MCP-ish tool result shape: {content:[{type:"text",text:...}], isError:bool}. */
data class ToolResult(val texts: List<String>, val isError: Boolean = false) {

    fun toJson(): JsonObject = buildJsonObject {
        putJsonArray("content") {
            for (t in texts) {
                addJsonObject {
                    put("type", "text")
                    put("text", t)
                }
            }
        }
        put("isError", isError)
    }

    companion object {
        fun text(s: String): ToolResult = ToolResult(listOf(s))
        fun json(j: JsonElement): ToolResult = ToolResult(listOf(j.toString()))
        fun error(s: String): ToolResult = ToolResult(listOf(s), isError = true)
    }
}

fun interface ToolHandler {
    suspend fun handle(params: JsonObject): ToolResult
}