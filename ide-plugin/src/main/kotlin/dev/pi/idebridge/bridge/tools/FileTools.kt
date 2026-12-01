package dev.pi.idebridge.bridge.tools

import com.intellij.openapi.application.EDT
import com.intellij.openapi.fileEditor.FileEditorManager
import com.intellij.openapi.project.Project
import com.intellij.openapi.vfs.VirtualFile
import dev.pi.idebridge.rpc.ToolHandler
import dev.pi.idebridge.rpc.ToolResult
import dev.pi.idebridge.util.IdeUtil
import dev.pi.idebridge.util.PathUtil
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
        withContext(Dispatchers.EDT) {
            file.refresh(false, false)
            FileEditorManager.getInstance(project).openFile(file, makeFrontmost)
            if (startText != null) {
                selectTextRange(project, file, startText, endText, selectToEndOfLine)
            }
        }
        return ToolResult.text("OK")
    }

    private fun selectTextRange(
        project: Project,
        file: VirtualFile,
        startText: String,
        endText: String?,
        selectToEndOfLine: Boolean,
    ) {
        val editor = FileEditorManager.getInstance(project).selectedTextEditor ?: return
        val doc = editor.document
        if (com.intellij.openapi.fileEditor.FileDocumentManager.getInstance().getFile(doc) != file) return
        val text = doc.text
        val start = text.indexOf(startText)
        if (start < 0) return
        var end = start + startText.length
        if (endText != null) {
            val e = text.indexOf(endText, start)
            if (e >= 0) end = e + endText.length
        }
        if (selectToEndOfLine) {
            val line = doc.getLineNumber(end)
            end = doc.getLineEndOffset(line)
        }
        editor.caretModel.moveToOffset(start)
        editor.selectionModel.setSelection(start, end)
        editor.scrollingModel.scrollToCaret(com.intellij.openapi.editor.ScrollType.CENTER)
    }

    private suspend fun openFiles(project: Project, params: JsonObject): ToolResult {
        val paths = params["paths"]?.jsonArray?.map { it.jsonPrimitive.content }
            ?: return ToolResult.error("paths is required")
        val opened = mutableListOf<String>()
        withContext(Dispatchers.EDT) {
            val fem = FileEditorManager.getInstance(project)
            for (p in paths) {
                val file = IdeUtil.resolveFile(project, p) ?: continue
                if (!file.exists()) continue
                fem.openFile(file, true)
                opened.add(p)
            }
        }
        return ToolResult.text("OK")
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