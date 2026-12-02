package dev.etsys.pijbridge.terminal

import com.intellij.execution.filters.Filter
import com.intellij.openapi.project.Project
import com.intellij.openapi.vfs.LocalFileSystem
import java.nio.file.InvalidPathException
import java.nio.file.Path

/**
 * Classic-engine console filter: turns `path[:line[:col]]` tokens in pi terminal output
 * into clickable links that open the editor at position. Reworked 2025 has no public
 * hyperlink-filter API, so this extra is classic-only in v1 (see terminal-spike.md).
 */
class PiFilePathFilter(private val project: Project) : Filter {

    data class PathMatch(val path: String, val line: Int?, val col: Int?, val start: Int, val end: Int)

    companion object {
        // Path with a slash (abs/relative, Windows drive or backslash) OR a bare name.ext,
        // optionally followed by :line[:col]. Whole-token boundaries reject times and URLs.
        val FILE_PATH_PATTERN = Regex(
            """(?:^|(?<=\s))((?:[A-Za-z]:)?[^\s:()]*[\\/][^\s:()]+|[^\s:().]+\.[a-zA-Z0-9]+)(?::(\d+)(?::(\d+))?)?(?=\s|$)"""
        )

        fun findMatches(line: String): List<PathMatch> =
            FILE_PATH_PATTERN.findAll(line).mapNotNull { m ->
                val path = m.groupValues[1]
                if ("://" in path) return@mapNotNull null
                PathMatch(path, m.groupValues[2].toIntOrNull(), m.groupValues[3].toIntOrNull(), m.range.first, m.range.last + 1)
            }.toList()

        /** Resolve to an absolute, system-independent path for VFS lookup (tofix #18):
         * Windows Path.toString() yields backslashes, which findFileByPathIfCached rejects. */
        fun resolve(path: String, projectDir: Path?): String? {
            val p = path.replace('\\', '/')
            val isAbsolute = p.startsWith("/") || Regex("^[A-Za-z]:/").containsMatchIn(p)
            return try {
                val resolved = if (isAbsolute) p else projectDir?.resolve(p)?.toString() ?: return null
                com.intellij.openapi.util.io.FileUtil.toSystemIndependentName(resolved)
            } catch (e: InvalidPathException) {
                null
            }
        }
    }

    override fun applyFilter(line: String, entireLength: Int): Filter.Result? {
        val lineStart = entireLength - line.length
        val projectDir = project.basePath?.let { Path.of(it) }
        val fs = LocalFileSystem.getInstance()
        val items = findMatches(line).mapNotNull { match ->
            val abs = Companion.resolve(match.path, projectDir) ?: return@mapNotNull null
            // Cache-only lookup (as the original): a synchronous VFS refresh here would run
            // on the EDT for every console line and could freeze the UI.
            val vf = fs.findFileByPathIfCached(abs)
            if (vf == null || vf.isDirectory) return@mapNotNull null
            Filter.ResultItem(lineStart + match.start, lineStart + match.end, PiFileHyperlinkInfo(vf, match.line, match.col))
        }
        return if (items.isEmpty()) null else Filter.Result(items)
    }

}