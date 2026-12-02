package dev.etsys.pijbridge.util

import com.intellij.openapi.application.readAction
import com.intellij.openapi.project.Project
import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.openapi.vfs.VirtualFile
import java.nio.file.Path

/** File-resolution helpers (read-action based). */
object IdeUtil {

    fun projectDir(project: Project): Path? =
        project.basePath?.let { Path.of(it) }

    /** Resolve an absolute (or project-relative) path to a VirtualFile, refreshing if needed.
     * The synchronous refresh MUST run outside any read lock — the platform logs
     * "Do not perform a synchronous refresh under read lock" (deadlock risk) otherwise. */
    suspend fun resolveFile(project: Project, rawPath: String): VirtualFile? {
        val path = PathUtil.normalize(rawPath)
        val fs = LocalFileSystem.getInstance()
        val cached = readAction { fs.findFileByPath(path) }
        if (cached != null) return cached
        val dir = projectDir(project) ?: return null
        val nio = try { dir.resolve(path) } catch (e: java.nio.file.InvalidPathException) { return null }
        return fs.refreshAndFindFileByNioFile(nio)
    }
}