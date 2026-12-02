package dev.etsys.pijbridge.terminal

import com.intellij.execution.filters.HyperlinkInfo
import com.intellij.openapi.fileEditor.OpenFileDescriptor
import com.intellij.openapi.project.Project
import com.intellij.openapi.vfs.VirtualFile

/** Opens the file at the (1-based) line/column parsed from the terminal token. */
class PiFileHyperlinkInfo(
    private val file: VirtualFile,
    private val line: Int?,
    private val col: Int?,
) : HyperlinkInfo {
    override fun navigate(project: Project) {
        val logicalLine = ((line ?: 1) - 1).coerceAtLeast(0)
        val logicalCol = ((col ?: 1) - 1).coerceAtLeast(0)
        OpenFileDescriptor(project, file, logicalLine, logicalCol).navigate(true)
    }
}