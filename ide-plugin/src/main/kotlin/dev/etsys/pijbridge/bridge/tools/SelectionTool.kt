package dev.etsys.pijbridge.bridge.tools

import com.intellij.openapi.application.EDT
import com.intellij.openapi.fileEditor.FileDocumentManager
import com.intellij.openapi.fileEditor.FileEditorManager
import com.intellij.openapi.project.Project
import dev.etsys.pijbridge.rpc.ToolHandler
import dev.etsys.pijbridge.rpc.ToolResult
import dev.etsys.pijbridge.settings.BridgeSettings
import dev.etsys.pijbridge.util.PathUtil
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject

/** get_current_selection (pull fallback) and get_settings. */
object SelectionTool {

    fun register(reg: MutableMap<String, ToolHandler>, project: Project) {
        reg["get_current_selection"] = ToolHandler { currentSelection(project) }
        reg["get_settings"] = ToolHandler { settings() }
    }

    /** Shared payload for get_settings and the settings_changed push. */
    fun settingsPayload(): JsonElement {
        val s = BridgeSettings.getInstance().state
        return buildJsonObject {
            put("diffReviewMode", s.diffReviewMode)
            put("skipDiffForAutoApprove", s.skipDiffForAutoApprove)
            put("shareSelection", s.shareSelection)
            put("shareDiagnostics", s.shareDiagnostics)
        }
    }

    private suspend fun settings(): ToolResult = ToolResult.json(settingsPayload())

    private suspend fun currentSelection(project: Project): ToolResult {
        val payload = withContext(Dispatchers.EDT) {
            val editor = FileEditorManager.getInstance(project).selectedTextEditor
            if (editor == null || !editor.selectionModel.hasSelection()) {
                buildJsonObject { put("isEmpty", true) }
            } else {
                val text = editor.selectionModel.selectedText ?: ""
                val filePath = FileDocumentManager.getInstance().getFile(editor.document)
                    ?.let { PathUtil.normalize(it.path) } ?: ""
                val start = editor.offsetToLogicalPosition(editor.selectionModel.selectionStart)
                val end = editor.offsetToLogicalPosition(editor.selectionModel.selectionEnd)
                buildJsonObject {
                    put("text", text)
                    put("filePath", filePath)
                    putJsonObject("selection") {
                        putJsonObject("start") { put("line", start.line); put("character", start.column) }
                        putJsonObject("end") { put("line", end.line); put("character", end.column) }
                    }
                }
            }
        }
        return ToolResult.json(payload)
    }
}