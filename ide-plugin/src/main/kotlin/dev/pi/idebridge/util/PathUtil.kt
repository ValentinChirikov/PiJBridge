package dev.pi.idebridge.util

import com.intellij.openapi.util.SystemInfo

object PathUtil {

    private val DRIVE = Regex("^[A-Za-z]:/")
    private val ABSOLUTE = Regex("^([A-Za-z]:/|/)")

    /** Backslashes → forward slashes, lowercase drive letter, drop trailing separator. */
    fun normalize(path: String): String {
        var p = path.replace('\\', '/')
        if (DRIVE.containsMatchIn(p)) {
            p = p[0].lowercaseChar() + p.substring(1)
        }
        while (p.length > 1 && p.endsWith("/")) p = p.dropLast(1)
        return p
    }

    /**
     * True iff [file] lies strictly inside one of [folders] at a path boundary.
     * Case-insensitive iff running on Windows (TS side mirrors via process.platform).
     * Relative folder entries never match.
     */
    fun isInside(file: String, folders: List<String>): Boolean {
        val f = fold(normalize(file))
        if (!ABSOLUTE.containsMatchIn(f)) return false
        for (folder in folders) {
            val dir = fold(normalize(folder))
            if (!ABSOLUTE.containsMatchIn(dir)) continue
            if (f.length > dir.length + 1 && f.startsWith(dir) && f[dir.length] == '/') return true
        }
        return false
    }

    private fun fold(p: String): String = if (SystemInfo.isWindows) p.lowercase() else p
}