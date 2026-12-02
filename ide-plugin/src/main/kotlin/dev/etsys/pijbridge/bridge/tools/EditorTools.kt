package dev.etsys.pijbridge.bridge.tools

import com.intellij.codeInsight.actions.ReformatCodeProcessor
import com.intellij.openapi.application.EDT
import com.intellij.openapi.application.readAction
import com.intellij.openapi.project.Project
import com.intellij.psi.PsiManager
import dev.etsys.pijbridge.rpc.ToolHandler
import dev.etsys.pijbridge.rpc.ToolResult
import dev.etsys.pijbridge.util.IdeUtil
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonPrimitive

/** reformat_file. */
object EditorTools {

    fun register(reg: MutableMap<String, ToolHandler>, project: Project) {
        reg["reformat_file"] = ToolHandler { params -> reformat(project, params) }
    }

    private suspend fun reformat(project: Project, params: JsonObject): ToolResult {
        val filePath = params["filePath"]?.jsonPrimitive?.content
            ?: return ToolResult.error("filePath is required")
        val vf = IdeUtil.resolveFile(project, filePath)
            ?: return ToolResult.error("File not found: $filePath")
        val psiFile = readAction { PsiManager.getInstance(project).findFile(vf) }
            ?: return ToolResult.error("File not found: $filePath")
        val done = CompletableDeferred<Unit>()
        withContext(Dispatchers.EDT) {
            val processor = ReformatCodeProcessor(psiFile, false)
            processor.setPostRunnable { done.complete(Unit) }
            processor.run()
        }
        val finished = withTimeoutOrNull(10_000) { done.await() } != null
        return reformatResult(finished)
    }

    /** tofix #12: a reformat that did not finish must not report success. */
    internal fun reformatResult(finished: Boolean): ToolResult =
        if (finished) ToolResult.text("OK") else ToolResult.error("Reformat did not finish within 10s")
}