package dev.etsys.pijbridge.bridge

import dev.etsys.pijbridge.bridge.tools.DiagnosticTools
import dev.etsys.pijbridge.bridge.tools.EditorTools
import dev.etsys.pijbridge.bridge.tools.FileTools
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** tofix #12, #24, #25: timeouts and failures must be reported honestly. */
class ToolResultHonestyTest {

    @Test
    fun `reformat timeout is an error, success is OK`() {
        assertTrue(EditorTools.reformatResult(finished = false).isError)
        val ok = EditorTools.reformatResult(finished = true)
        assertFalse(ok.isError)
        assertEquals(listOf("OK"), ok.texts)
    }

    @Test
    fun `open_files reports opened and failed paths`() {
        val r = FileTools.openFilesResult(opened = listOf("a.kt"), failed = listOf("missing.kt"))
        val obj = Json.parseToJsonElement(r.texts[0]).jsonObject
        assertEquals("a.kt", obj["opened"]!!.jsonArray[0].jsonPrimitive.content)
        assertEquals("missing.kt", obj["failed"]!!.jsonArray[0].jsonPrimitive.content)
        assertFalse(r.isError)
    }

    @Test
    fun `open_files with nothing opened is an error`() {
        val r = FileTools.openFilesResult(opened = emptyList(), failed = listOf("x", "y"))
        assertTrue(r.isError)
    }

    @Test
    fun `open_files with empty input is not an error`() {
        assertFalse(FileTools.openFilesResult(emptyList(), emptyList()).isError)
    }

    @Test
    fun `diagnostics payload flags incomplete analysis`() {
        val incomplete = DiagnosticTools.payload(DiagnosticTools.DiagnosticsResult(JsonArray(emptyList()), incomplete = true))
        assertTrue(incomplete["incomplete"]!!.jsonPrimitive.boolean)
        val complete = DiagnosticTools.payload(DiagnosticTools.DiagnosticsResult(JsonArray(emptyList()), incomplete = false))
        assertNull(complete["incomplete"])
    }

    @Test
    fun `findSelection locates start and optional end text`() {
        assertEquals(6 to 11, FileTools.findSelection("hello world", "world", null))
        assertEquals(0 to 11, FileTools.findSelection("hello world", "hello", "world"))
        assertNull(FileTools.findSelection("hello world", "absent", null))
    }
}
