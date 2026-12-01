package dev.pi.idebridge.util

import com.intellij.openapi.application.readAction
import com.intellij.openapi.project.Project
import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.openapi.vfs.VirtualFile
import java.nio.file.Path

/** File-resolution helpers (read-action based). */
object IdeUtil {

    fun projectDir(project: Project): Path? =
        project.basePath?.let { Path.of(it) }

    /** Resolve an absolute (or project-relative) path to a VirtualFile, refreshing if needed. */
    suspend fun resolveFile(project: Project, rawPath: String): VirtualFile? {
        val path = PathUtil.normalize(rawPath)
        val dir = projectDir(project)
        return readAction {
            val fs = LocalFileSystem.getInstance()
            fs.findFileByPath(path)
                ?: dir?.let { fs.refreshAndFindFileByNioFile(it.resolve(path)) }
        }
    }
}