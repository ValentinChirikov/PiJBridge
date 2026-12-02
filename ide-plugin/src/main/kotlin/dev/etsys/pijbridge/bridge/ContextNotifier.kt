package dev.etsys.pijbridge.bridge

import com.intellij.codeInsight.daemon.DaemonCodeAnalyzer
import com.intellij.openapi.application.EDT
import com.intellij.openapi.editor.Editor
import com.intellij.openapi.editor.event.SelectionEvent
import com.intellij.openapi.editor.event.SelectionListener
import com.intellij.openapi.fileEditor.FileDocumentManager
import com.intellij.openapi.fileEditor.FileEditorManager
import com.intellij.openapi.fileEditor.FileEditorManagerEvent
import com.intellij.openapi.fileEditor.FileEditorManagerListener
import com.intellij.openapi.fileEditor.TextEditor
import com.intellij.openapi.project.Project
import com.intellij.openapi.vfs.VirtualFile
import dev.etsys.pijbridge.bridge.tools.DiagnosticTools
import dev.etsys.pijbridge.settings.BridgeSettings
import dev.etsys.pijbridge.util.PathUtil
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject

/**
 * Pushes selection_changed (debounce 100ms) and diagnostics_changed (debounce 500ms),
 * gated by settings. At-mention targeting is fallback-first: most recently connected
 * client (Reworked-terminal pid retrieval unavailable per Task 2 spike).
 */
class ContextNotifier(
    private val project: Project,
    private val service: BridgeService,
    private val scope: CoroutineScope,
) {
    private var selectionJob: Job? = null
    private var diagnosticsJob: Job? = null
    private val connection = project.messageBus.connect(service)

    private val selectionListener = object : SelectionListener {
        override fun selectionChanged(e: SelectionEvent) {
            scheduleSelection(e.editor)
        }
    }

    /** Unsubscribe everything so a restarted service does not double-listen (tofix #14). */
    fun stop() {
        selectionJob?.cancel()
        diagnosticsJob?.cancel()
        connection.disconnect()
        com.intellij.openapi.application.ApplicationManager.getApplication().invokeLater {
            FileEditorManager.getInstance(project).allEditors.filterIsInstance<TextEditor>().forEach {
                it.editor.selectionModel.removeSelectionListener(selectionListener)
            }
        }
    }

    fun start() {
        com.intellij.openapi.application.ApplicationManager.getApplication().invokeLater {
            FileEditorManager.getInstance(project).allEditors.filterIsInstance<TextEditor>().forEach {
                it.editor.selectionModel.addSelectionListener(selectionListener)
            }
        }
        connection.subscribe(FileEditorManagerListener.FILE_EDITOR_MANAGER, object : FileEditorManagerListener {
            override fun selectionChanged(event: FileEditorManagerEvent) {
                (event.newEditor as? TextEditor)?.let {
                    it.editor.selectionModel.addSelectionListener(selectionListener)
                    scheduleSelection(it.editor)
                }
                (event.oldEditor as? TextEditor)?.editor?.selectionModel?.removeSelectionListener(selectionListener)
            }
        })
        connection.subscribe(DaemonCodeAnalyzer.DAEMON_EVENT_TOPIC, object : DaemonCodeAnalyzer.DaemonListener {
            override fun daemonFinished() {
                scheduleDiagnostics()
            }
        })
    }

    private fun scheduleSelection(editor: Editor) {
        if (!BridgeSettings.getInstance().state.shareSelection) return
        selectionJob?.cancel()
        selectionJob = scope.launch {
            delay(100)
            val payload = withContext(Dispatchers.EDT) { selectionPayload(editor) } ?: return@launch
            service.broadcast("selection_changed", payload)
        }
    }

    private fun selectionPayload(editor: Editor): JsonElement? {
        if (editor.isDisposed) return null
        val file = FileDocumentManager.getInstance().getFile(editor.document) ?: return null
        val sm = editor.selectionModel
        val start = editor.offsetToLogicalPosition(sm.selectionStart)
        val end = editor.offsetToLogicalPosition(sm.selectionEnd)
        return buildJsonObject {
            put("text", sm.selectedText ?: "")
            put("filePath", PathUtil.normalize(file.path))
            putJsonObject("selection") {
                putJsonObject("start") { put("line", start.line); put("character", start.column) }
                putJsonObject("end") { put("line", end.line); put("character", end.column) }
            }
        }
    }

    private fun scheduleDiagnostics() {
        if (!BridgeSettings.getInstance().state.shareDiagnostics) return
        diagnosticsJob?.cancel()
        diagnosticsJob = scope.launch {
            delay(500)
            val files = withContext(Dispatchers.EDT) {
                FileEditorManager.getInstance(project).openFiles.filter { it.isInLocalFileSystem }.toList()
            }
            // Read existing highlights without restarting the daemon (avoids a push loop).
            val diagnostics = DiagnosticTools.collect(project, files, awaitAnalysis = false)
            service.broadcast("diagnostics_changed", buildJsonObject { put("files", diagnostics.files) })
        }
    }

    /** Targeted at-mention: workspace-relative path, 1-based lines, most-recent client. */
    fun sendAtMention(editor: Editor) {
        val file = FileDocumentManager.getInstance().getFile(editor.document) ?: return
        val rel = workspaceRelative(PathUtil.normalize(file.path)) ?: return
        val sm = editor.selectionModel
        val start = editor.offsetToLogicalPosition(sm.selectionStart)
        val end = editor.offsetToLogicalPosition(sm.selectionEnd)
        val payload = buildJsonObject {
            put("filePath", rel)
            put("lineStart", start.line + 1)
            put("lineEnd", referenceEndLine(start.line, end.line, end.column))
        }
        val target = service.clients().maxByOrNull { it.id } ?: return
        service.sendTo(target.id, "at_mentioned", payload)
    }

    companion object {
        /** 1-based inclusive end line for an @ref. A whole-line selection ends at column 0 of
         * the next line, so its last selected line is really end.line - 1. */
        fun referenceEndLine(startLine: Int, endLine: Int, endCharacter: Int): Int {
            val adjusted = if (endCharacter == 0 && endLine > startLine) endLine - 1 else endLine
            return adjusted + 1
        }
    }

    private fun workspaceRelative(normalizedFile: String): String? {
        val folders = service.workspaceFolders
        val match = folders
            .filter { PathUtil.isInside(normalizedFile, listOf(it)) }
            .maxByOrNull { it.length } ?: return null
        return normalizedFile.removePrefix(match).removePrefix("/")
    }
}