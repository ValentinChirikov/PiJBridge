package dev.etsys.pijbridge.bridge.tools

import com.intellij.codeInsight.daemon.DaemonCodeAnalyzer
import com.intellij.codeInsight.daemon.impl.DaemonCodeAnalyzerEx
import com.intellij.codeInsight.daemon.impl.HighlightInfo
import com.intellij.lang.annotation.HighlightSeverity
import com.intellij.openapi.application.EDT
import com.intellij.openapi.application.readAction
import com.intellij.openapi.editor.Document
import com.intellij.openapi.fileEditor.FileEditorManager
import com.intellij.openapi.project.Project
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.psi.PsiFile
import com.intellij.psi.PsiManager
import dev.etsys.pijbridge.rpc.ToolHandler
import dev.etsys.pijbridge.rpc.ToolResult
import dev.etsys.pijbridge.util.IdeUtil
import dev.etsys.pijbridge.util.PathUtil
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

/** getDiagnostics. Severity strings: Error | Warning | Information | Hint. */
object DiagnosticTools {

    fun register(reg: MutableMap<String, ToolHandler>, project: Project) {
        reg["getDiagnostics"] = ToolHandler { params ->
            val uri = params["uri"]?.let {
                if (it is kotlinx.serialization.json.JsonPrimitive && it.isString) it.content else null
            }
            val files = targetFiles(project, uri)
            ToolResult.json(payload(collect(project, files)))
        }
    }

    /** tofix #12: analysis that timed out yields stale/partial highlights — flag it. */
    class DiagnosticsResult(val files: JsonArray, val incomplete: Boolean)

    internal fun payload(result: DiagnosticsResult): JsonObject = buildJsonObject {
        put("files", result.files)
        if (result.incomplete) put("incomplete", true)
    }

    private suspend fun targetFiles(project: Project, uri: String?): List<VirtualFile> =
        withContext(Dispatchers.EDT) {
            if (uri != null) {
                val path = PathUtil.normalize(uri.removePrefix("file://"))
                listOfNotNull(IdeUtil.resolveFile(project, path))
            } else {
                // No uri: diagnostics across the project's open editors (daemon highlights
                // only exist for analyzed files; see ledger ruling on "whole project").
                FileEditorManager.getInstance(project).openFiles.filter { it.isInLocalFileSystem }.toList()
            }
        }

    /**
     * Collect diagnostics for the given files as a JSON array of {uri, diagnostics}.
     * [awaitAnalysis] restarts the daemon and waits (getDiagnostics pull). The push path
     * passes false to read already-computed highlights WITHOUT restarting — restarting
     * from a daemonFinished listener would re-trigger itself in a loop.
     */
    suspend fun collect(project: Project, files: List<VirtualFile>, awaitAnalysis: Boolean = true): DiagnosticsResult {
        if (files.isEmpty()) return DiagnosticsResult(JsonArray(emptyList()), incomplete = false)
        val psiFiles = readAction { files.mapNotNull { PsiManager.getInstance(project).findFile(it) } }
        if (psiFiles.isEmpty()) return DiagnosticsResult(JsonArray(emptyList()), incomplete = false)

        var incomplete = false
        if (awaitAnalysis) {
            val done = CompletableDeferred<Unit>()
            val connection = project.messageBus.connect()
            try {
                connection.subscribe(DaemonCodeAnalyzer.DAEMON_EVENT_TOPIC, object : DaemonCodeAnalyzer.DaemonListener {
                    override fun daemonFinished() {
                        val daemon = DaemonCodeAnalyzerEx.getInstanceEx(project)
                        if (psiFiles.all { daemon.isErrorAnalyzingFinished(it) }) done.complete(Unit)
                    }
                })
                withContext(Dispatchers.EDT) {
                    val daemon = DaemonCodeAnalyzerEx.getInstanceEx(project)
                    psiFiles.forEach { DaemonRestartCompat.restart(daemon, it) }
                }
                incomplete = withTimeoutOrNull(5000) { done.await() } == null
            } finally {
                connection.disconnect() // cancellation-safe (review M6)
            }
        }

        val arr = readAction {
            kotlinx.serialization.json.buildJsonArray {
                for (psi in psiFiles) {
                    val doc = psi.fileDocument
                    val uri = "file://" + PathUtil.normalize(psi.virtualFile.path)
                    addJsonObject {
                        put("uri", uri)
                        put("diagnostics", diagnosticsFor(doc, project))
                    }
                }
            }
        }
        return DiagnosticsResult(arr, incomplete)
    }

    private fun diagnosticsFor(doc: Document, project: Project): JsonArray {
        val items = mutableListOf<JsonObject>()
        DaemonCodeAnalyzerEx.processHighlights(doc, project, HighlightSeverity.WEAK_WARNING, 0, doc.textLength) { info ->
            val desc = info.description
            if (desc != null) items.add(diagnosticJson(doc, info, desc))
            true
        }
        return JsonArray(items)
    }

    private fun diagnosticJson(doc: Document, info: HighlightInfo, desc: String): JsonObject {
        val startLine = doc.getLineNumber(info.startOffset)
        val startCol = info.startOffset - doc.getLineStartOffset(startLine)
        val endLine = doc.getLineNumber(info.endOffset)
        val endCol = info.endOffset - doc.getLineStartOffset(endLine)
        return buildJsonObject {
            put("message", desc)
            put("severity", severityName(info.severity))
            putJsonObject("range") {
                putJsonObject("start") { put("line", startLine); put("character", startCol) }
                putJsonObject("end") { put("line", endLine); put("character", endCol) }
            }
        }
    }

    private fun severityName(s: HighlightSeverity): String = when {
        s >= HighlightSeverity.ERROR -> "Error"
        s >= HighlightSeverity.WARNING -> "Warning"
        s >= HighlightSeverity.WEAK_WARNING -> "Warning"
        // processHighlights filters at WEAK_WARNING, so lower severities never reach here;
        // keep a defensive fallback (avoids the deprecated HighlightSeverity.INFO).
        else -> "Hint"
    }
}