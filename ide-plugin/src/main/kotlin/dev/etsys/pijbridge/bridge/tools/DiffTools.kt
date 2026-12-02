package dev.etsys.pijbridge.bridge.tools

import com.intellij.diff.DiffContentFactory
import com.intellij.diff.DiffDialogHints
import com.intellij.diff.DiffManagerEx
import com.intellij.diff.chains.SimpleDiffRequestChain
import com.intellij.diff.contents.DocumentContent
import com.intellij.diff.editor.ChainDiffVirtualFile
import com.intellij.diff.requests.SimpleDiffRequest
import com.intellij.diff.util.DiffUserDataKeys
import com.intellij.diff.util.DiffUserDataKeysEx
import com.intellij.diff.util.Side
import com.intellij.icons.AllIcons
import com.intellij.openapi.actionSystem.ActionUpdateThread
import com.intellij.openapi.actionSystem.AnAction
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.application.EDT
import com.intellij.openapi.command.WriteCommandAction
import com.intellij.openapi.fileEditor.FileDocumentManager
import com.intellij.openapi.fileEditor.FileEditorManager
import com.intellij.openapi.fileEditor.FileEditorManagerListener
import com.intellij.openapi.fileTypes.FileType
import com.intellij.openapi.fileTypes.FileTypeManager
import com.intellij.openapi.fileTypes.FileTypes
import com.intellij.openapi.project.Project
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.testFramework.LightVirtualFile
import dev.etsys.pijbridge.bridge.BridgeServer
import dev.etsys.pijbridge.rpc.ToolHandler
import dev.etsys.pijbridge.rpc.ToolResult
import dev.etsys.pijbridge.util.IdeUtil
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import javax.swing.BoxLayout
import javax.swing.JButton
import javax.swing.JPanel

/**
 * openDiff + diff_cancel. Preview mode (writeOnApply=false) never writes — pi stays the
 * single writer. Default mode writes on Apply.
 *
 * NOTE: standalone write-on-apply writes outside pi's file-mutation queue — a concurrent
 * pi edit can race it (rare, accepted).
 */
object DiffTools {

    /** Marks Pi-owned diff requests so DiffViewerExtension leaves unrelated IDE diffs alone (tofix #22). */
    val PI_DIFF_MARKER: com.intellij.openapi.util.Key<Boolean> = com.intellij.openapi.util.Key.create("pijbridge.diff.request")

    private class Pending(
        val project: Project,
        val chain: SimpleDiffRequestChain,
        val job: Job,
        val result: CompletableDeferred<ToolResult>,
        val applied: AtomicBoolean,
    )

    // Keyed by (clientId, requestId); client ids are globally unique across projects.
    private val pending = ConcurrentHashMap<String, Pending>()
    // diff_cancel can arrive before openDiff registers (requests are dispatched async,
    // notifications sync). Tombstones let a late registration notice it was already cancelled.
    // Bounded: TTL-expired on access and purged per client on disconnect (tofix #21).
    internal class Tombstones(
        private val ttlMs: Long = 60_000,
        private val clock: () -> Long = System::currentTimeMillis,
    ) {
        private val map = ConcurrentHashMap<String, Long>()
        fun add(key: String) { purge(); map[key] = clock() }
        fun consume(key: String): Boolean { purge(); return map.remove(key) != null }
        fun purgeClient(prefix: String) { map.keys.removeIf { it.startsWith(prefix) } }
        fun size(): Int = map.size
        private fun purge() {
            val now = clock()
            map.entries.removeIf { now - it.value > ttlMs }
        }
    }

    private val tombstones = Tombstones()
    private val lock = Any()

    fun register(reg: MutableMap<String, ToolHandler>, project: Project) {
        reg["openDiff"] = ToolHandler { params -> openDiff(project, params) }
    }

    /** diff_cancel notification: close this client's tab, abandon the request (no response). */
    fun cancel(client: BridgeServer.Client, params: JsonObject) {
        val id = params["id"] ?: return
        val k = key(client.id, id)
        val entry = synchronized(lock) {
            val e = pending.remove(k)
            if (e == null) tombstones.add(k)
            e
        }
        if (entry != null && entry.applied.compareAndSet(false, true)) {
            // Closing the tab + cancelling the job means dispatch never sends a response.
            closeTab(entry.project, entry.chain)
            entry.job.cancel()
        }
    }

    /** Client disconnected: close its orphan diff tabs and abandon its pending requests. */
    fun cancelClient(client: BridgeServer.Client) {
        val entries = synchronized(lock) {
            tombstones.purgeClient("${client.id}:")
            pending.keys.filter { it.startsWith("${client.id}:") }.mapNotNull { pending.remove(it) }
        }
        for (entry in entries) {
            if (entry.applied.compareAndSet(false, true)) {
                closeTab(entry.project, entry.chain)
                entry.job.cancel()
            }
        }
    }

    private fun key(clientId: Long, requestId: kotlinx.serialization.json.JsonElement): String =
        "$clientId:$requestId"

    private suspend fun openDiff(project: Project, params: JsonObject): ToolResult {
        val oldPath = params["old_file_path"]?.jsonPrimitive?.content
            ?: return ToolResult.error("old_file_path is required")
        val newContents = params["new_file_contents"]?.jsonPrimitive?.content
            ?: return ToolResult.error("new_file_contents is required")
        val tabName = params["tab_name"]?.jsonPrimitive?.content ?: "Pi diff"
        val writeOnApply = params["writeOnApply"]?.jsonPrimitive?.booleanOrNull ?: true
        val clientId = params["__clientId"]?.jsonPrimitive?.long ?: -1L
        val requestId = params["__requestId"] ?: kotlinx.serialization.json.JsonNull

        val result = CompletableDeferred<ToolResult>()
        val applied = AtomicBoolean(false)
        val job = currentCoroutineContext()[Job]!!
        val originalFile = IdeUtil.resolveFile(project, oldPath)

        val k = key(clientId, requestId)
        // One idempotent cleanup region covers registration, subscription, display and
        // await — failure or cancellation at ANY point leaves no registry/bus leak (tofix #9).
        val connection = project.messageBus.connect()
        var chain: SimpleDiffRequestChain? = null
        try {
            chain = withContext(Dispatchers.EDT) {
                buildDiff(project, oldPath, newContents, tabName, originalFile, writeOnApply, result, applied)
            }
            val entry = Pending(project, chain, job, result, applied)
            val cancelledEarly = synchronized(lock) {
                if (tombstones.consume(k)) true else { pending[k] = entry; false }
            }
            if (cancelledEarly) {
                applied.set(true)
                throw CancellationException("diff_cancel arrived before openDiff registered")
            }

            // Manual tab close without Apply/Reject => DIFF_REJECTED.
            connection.subscribe(FileEditorManagerListener.FILE_EDITOR_MANAGER, object : FileEditorManagerListener {
                override fun fileClosed(source: FileEditorManager, file: VirtualFile) {
                    if (isChain(file, chain!!) && applied.compareAndSet(false, true)) {
                        result.complete(ToolResult.text("DIFF_REJECTED"))
                    }
                }
            })

            withContext(Dispatchers.EDT) {
                DiffManagerEx.getInstance().showDiffBuiltin(project, chain!!, DiffDialogHints.DEFAULT)
            }

            return result.await()
        } catch (e: CancellationException) {
            chain?.let { closeTab(project, it) }
            throw e
        } catch (e: Exception) {
            chain?.let { closeTab(project, it) }
            throw e
        } finally {
            pending.remove(k)
            connection.disconnect()
        }
    }

    private fun buildDiff(
        project: Project,
        oldPath: String,
        newContents: String,
        tabName: String,
        originalFile: VirtualFile?,
        writeOnApply: Boolean,
        result: CompletableDeferred<ToolResult>,
        applied: AtomicBoolean,
    ): SimpleDiffRequestChain {
        val contentFactory = DiffContentFactory.getInstance()
        val fileName = oldPath.substringAfterLast('/')
        var fileType: FileType? = originalFile?.fileType
            ?: FileTypeManager.getInstance().getFileTypeByFileName(fileName)
        if (fileType == FileTypes.UNKNOWN) fileType = null

        val originalContent = if (originalFile != null) {
            contentFactory.createDocument(project, originalFile)
                ?: contentFactory.create(project, FileDocumentManager.getInstance().getDocument(originalFile)?.text ?: "", fileType)
        } else {
            contentFactory.create(project, "", fileType)
        }

        val proposedFile = LightVirtualFile(fileName, fileType, newContents)
        val proposedContent = contentFactory.createDocument(project, proposedFile)
            ?: contentFactory.create(project, proposedFile)

        val request = SimpleDiffRequest(
            tabName, originalContent, proposedContent,
            (if (originalFile != null) "Original: " else "New: ") + oldPath, "Proposed",
        )
        request.putUserData(PI_DIFF_MARKER, true)
        request.putUserData(DiffUserDataKeys.FORCE_READ_ONLY_CONTENTS, booleanArrayOf(true, false))
        request.putUserData(DiffUserDataKeys.PREFERRED_FOCUS_SIDE, Side.RIGHT)

        val chain = SimpleDiffRequestChain(request)

        fun apply() {
            if (!applied.compareAndSet(false, true)) return
            val finalText = ((proposedContent as? DocumentContent)?.document?.text ?: newContents)
                .replace("\r\n", "\n")
            if (writeOnApply && originalFile != null) {
                WriteCommandAction.runWriteCommandAction(project) {
                    val doc = FileDocumentManager.getInstance().getDocument(originalFile)
                    if (doc != null) {
                        doc.setText(finalText)
                        FileDocumentManager.getInstance().saveDocument(doc)
                    }
                }
                originalFile.refresh(false, false)
            }
            result.complete(ToolResult(listOf("FILE_SAVED", finalText)))
            closeTab(project, chain)
        }

        fun reject() {
            if (!applied.compareAndSet(false, true)) return
            result.complete(ToolResult.text("DIFF_REJECTED"))
            closeTab(project, chain)
        }

        val rejectAction = object : AnAction("Reject", "Reject the change and revert to the original file", AllIcons.Actions.Cancel) {
            override fun actionPerformed(e: AnActionEvent) = reject()
            override fun getActionUpdateThread(): ActionUpdateThread = ActionUpdateThread.EDT
        }
        val applyAction = object : AnAction("Apply", "Apply the proposed changes", AllIcons.Actions.Checked) {
            override fun actionPerformed(e: AnActionEvent) = apply()
            override fun getActionUpdateThread(): ActionUpdateThread = ActionUpdateThread.EDT
        }
        val actions = (request.getUserData(DiffUserDataKeysEx.CONTEXT_ACTIONS) ?: emptyList()).toMutableList()
        actions.add(rejectAction)
        actions.add(applyAction)
        request.putUserData(DiffUserDataKeysEx.CONTEXT_ACTIONS, actions)

        val rejectButton = JButton("Reject", AllIcons.Actions.Cancel).apply { addActionListener { reject() } }
        val applyButton = JButton("Apply", AllIcons.Actions.Checked).apply { addActionListener { apply() } }
        val buttons = JPanel().apply { add(rejectButton); add(applyButton) }
        val bottom = JPanel().apply {
            layout = BoxLayout(this, BoxLayout.Y_AXIS)
            add(buttons)
        }
        chain.putUserData(DiffUserDataKeysEx.BOTTOM_PANEL, bottom)
        return chain
    }

    private fun isChain(file: VirtualFile, chain: SimpleDiffRequestChain): Boolean =
        file is ChainDiffVirtualFile && file.chain === chain

    private fun closeTab(project: Project, chain: SimpleDiffRequestChain) {
        com.intellij.openapi.application.ApplicationManager.getApplication().invokeLater {
            val fem = FileEditorManager.getInstance(project)
            for (file in fem.openFiles) {
                if (isChain(file, chain)) {
                    fem.closeFile(file)
                    break
                }
            }
        }
    }
}