package dev.etsys.pijbridge.bridge.tools

import com.intellij.openapi.application.EDT
import com.intellij.openapi.fileEditor.FileEditorManager
import com.intellij.openapi.project.Project
import com.intellij.openapi.vfs.VirtualFile
import dev.etsys.pijbridge.rpc.ToolHandler
import dev.etsys.pijbridge.rpc.ToolResult
import dev.etsys.pijbridge.util.IdeUtil
import dev.etsys.pijbridge.util.PathUtil
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray

/** openFile, open_files, close_tab, get_all_opened_file_paths. */
object FileTools {

    fun register(reg: MutableMap<String, ToolHandler>, project: Project) {
        reg["openFile"] = ToolHandler { params -> openFile(project, params) }
        reg["open_files"] = ToolHandler { params -> openFiles(project, params) }
        reg["close_tab"] = ToolHandler { params -> closeTab(project, params) }
        reg["get_all_opened_file_paths"] = ToolHandler { getAllOpened(project) }
    }

    private suspend fun openFile(project: Project, params: JsonObject): ToolResult {
        val filePath = params["filePath"]?.jsonPrimitive?.content
            ?: return ToolResult.error("filePath is required")
        val file = IdeUtil.resolveFile(project, filePath)
            ?: return ToolResult.error("File not found: $filePath")
        val makeFrontmost = params["makeFrontmost"]?.jsonPrimitive?.booleanOrNull ?: true
        val startText = params["startText"]?.jsonPrimitive?.content
        val endText = params["endText"]?.jsonPrimitive?.content
        val selectToEndOfLine = params["selectToEndOfLine"]?.jsonPrimitive?.booleanOrNull ?: false
        // tofix #25: select in the editor OF THE OPENED FILE (works with makeFrontmost=false),
        // and report an error when the file has no text editor instead of silently no-oping.
        val selectionError = withContext(Dispatchers.EDT) {
            file.refresh(false, false)
            val editors = FileEditorManager.getInstance(project).openFile(file, makeFrontmost)
            if (startText != null) {
                val editor = editors.filterIsInstance<com.intellij.openapi.fileEditor.TextEditor>().firstOrNull()?.editor
                if (editor == null) {
                    "startText: no text editor available for $filePath"
                } else {
                    selectTextRange(editor, startText, endText, selectToEndOfLine)
                    null
                }
            } else null
        }
        return selectionError?.let { ToolResult.error(it) } ?: ToolResult.text("OK")
    }

    private fun selectTextRange(
        editor: com.intellij.openapi.editor.Editor,
        startText: String,
        endText: String?,
        selectToEndOfLine: Boolean,
    ) {
        val doc = editor.document
        val range = findSelection(doc.text, startText, endText) ?: return
        val start = range.first
        var end = range.second
        if (selectToEndOfLine) {
            val line = doc.getLineNumber(end)
            end = doc.getLineEndOffset(line)
        }
        editor.caretModel.moveToOffset(start)
        editor.selectionModel.setSelection(start, end)
        editor.scrollingModel.scrollToCaret(com.intellij.openapi.editor.ScrollType.CENTER)
    }

    /** Pure start/end offset lookup for startText..endText (tofix #25 testable core). */
    internal fun findSelection(text: String, startText: String, endText: String?): Pair<Int, Int>? {
        val start = text.indexOf(startText)
        if (start < 0) return null
        var end = start + startText.length
        if (endText != null) {
            val e = text.indexOf(endText, start)
            if (e >= 0) end = e + endText.length
        }
        return start to end
    }

    private suspend fun openFiles(project: Project, params: JsonObject): ToolResult {
        val paths = params["paths"]?.jsonArray?.map { it.jsonPrimitive.content }
            ?: return ToolResult.error("paths is required")
        val opened = mutableListOf<String>()
        val failed = mutableListOf<String>()
        withContext(Dispatchers.EDT) {
            val fem = FileEditorManager.getInstance(project)
            for (p in paths) {
                val file = IdeUtil.resolveFile(project, p)
                if (file == null || !file.exists()) { failed.add(p); continue }
                fem.openFile(file, true)
                opened.add(p)
            }
        }
        return openFilesResult(opened, failed)
    }

    /** tofix #24: report what actually opened; error when nothing did. */
    internal fun openFilesResult(opened: List<String>, failed: List<String>): ToolResult {
        val json = buildJsonObject {
            putJsonArray("opened") { opened.forEach { add(it) } }
            putJsonArray("failed") { failed.forEach { add(it) } }
        }
        return if (opened.isEmpty() && failed.isNotEmpty()) ToolResult(listOf(json.toString()), isError = true)
        else ToolResult.json(json)
    }

    private suspend fun closeTab(project: Project, params: JsonObject): ToolResult {
        val tabName = params["tab_name"]?.jsonPrimitive?.content
        return withContext(Dispatchers.EDT) {
            val fem = FileEditorManager.getInstance(project)
            if (tabName == null) {
                val current = fem.selectedEditor
                if (current != null) {
                    fem.closeFile(current.file)
                    ToolResult.text("OK")
                } else {
                    ToolResult.error("No active tab to close")
                }
            } else {
                val target = fem.allEditors.firstOrNull {
                    PathUtil.normalize(it.file.path) == PathUtil.normalize(tabName)
                }
                if (target != null) {
                    fem.closeFile(target.file)
                    ToolResult.text("OK")
                } else {
                    ToolResult.error("Tab not found")
                }
            }
        }
    }

    private suspend fun getAllOpened(project: Project): ToolResult {
        val files = withContext(Dispatchers.EDT) {
            FileEditorManager.getInstance(project).openFiles.map { PathUtil.normalize(it.path) }
        }
        return ToolResult.json(buildJsonObject {
            putJsonArray("files") { files.forEach { add(it) } }
        })
    }
}