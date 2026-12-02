package dev.etsys.pijbridge.actions

import com.intellij.openapi.actionSystem.ActionUpdateThread
import com.intellij.openapi.actionSystem.AnAction
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.actionSystem.CommonDataKeys
import com.intellij.openapi.fileEditor.FileEditorManager
import dev.etsys.pijbridge.bridge.BridgeService
import dev.etsys.pijbridge.icons.PiIcons

/** Ctrl+Alt+K: paste an @file#Lx-y reference for the current selection into pi. */
class SendToPiAction : AnAction(PiIcons.SEND_TO_PI) {
    override fun getActionUpdateThread(): ActionUpdateThread = ActionUpdateThread.EDT

    override fun update(e: AnActionEvent) {
        val project = e.project
        val editor = e.getData(CommonDataKeys.EDITOR)
        val hasSelection = editor != null && editor.selectionModel.hasSelection()
        val service = project?.let { BridgeService.getInstance(it) }
        e.presentation.isEnabled = project != null && hasSelection
        e.presentation.isVisible = service != null && service.clients().isNotEmpty()
    }

    override fun actionPerformed(e: AnActionEvent) {
        val project = e.project ?: return
        val editor = e.getData(CommonDataKeys.EDITOR)
            ?: FileEditorManager.getInstance(project).selectedTextEditor ?: return
        BridgeService.getInstance(project).notifier?.sendAtMention(editor)
    }
}