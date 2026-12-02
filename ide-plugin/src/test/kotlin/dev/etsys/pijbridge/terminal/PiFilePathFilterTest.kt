package dev.etsys.pijbridge.terminal

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class PiFilePathFilterTest {

    @Test
    fun `matches relative path with line and column`() {
        val m = PiFilePathFilter.findMatches("src/Main.kt:12:5")
        assertEquals(1, m.size)
        assertEquals("src/Main.kt", m[0].path)
        assertEquals(12, m[0].line)
        assertEquals(5, m[0].col)
    }

    @Test
    fun `matches windows backslash path with line`() {
        val m = PiFilePathFilter.findMatches("F:\\proj\\a.kt:3")
        assertEquals(1, m.size)
        assertEquals("F:\\proj\\a.kt", m[0].path)
        assertEquals(3, m[0].line)
        assertEquals(null, m[0].col)
    }

    @Test
    fun `matches forward-slash drive path without line`() {
        val m = PiFilePathFilter.findMatches("f:/proj/a.kt")
        assertEquals(1, m.size)
        assertEquals("f:/proj/a.kt", m[0].path)
        assertEquals(null, m[0].line)
    }

    @Test
    fun `rejects url, time, and bare word`() {
        assertTrue(PiFilePathFilter.findMatches("http://x").isEmpty(), "url must not match")
        assertTrue(PiFilePathFilter.findMatches("12:30").isEmpty(), "time must not match")
        assertTrue(PiFilePathFilter.findMatches("word").isEmpty(), "bare word must not match")
    }

    @Test
    fun `matches path embedded in a sentence`() {
        val m = PiFilePathFilter.findMatches("see src/Main.kt:12 for details")
        assertEquals(1, m.size)
        assertEquals("src/Main.kt", m[0].path)
        assertEquals(12, m[0].line)
    }

    @Test
    fun `matches bare filename with extension`() {
        val m = PiFilePathFilter.findMatches("Main.kt:7")
        assertEquals(1, m.size)
        assertEquals("Main.kt", m[0].path)
        assertEquals(7, m[0].line)
    }

    @Test
    fun `highlight range covers the path token only`() {
        val line = "see src/Main.kt:12 for details"
        val m = PiFilePathFilter.findMatches(line)
        assertEquals("src/Main.kt:12", line.substring(m[0].start, m[0].end))
    }
}
// ---- tofix #18: VFS lookup needs system-independent separators ----

class PiFilePathFilterResolveTest {

    @org.junit.jupiter.api.Test
    fun `relative resolution yields forward slashes for VFS lookup`() {
        val resolved = PiFilePathFilter.resolve("src/Main.kt", java.nio.file.Path.of("F:\\proj"))
        org.junit.jupiter.api.Assertions.assertEquals("F:/proj/src/Main.kt", resolved)
    }

    @org.junit.jupiter.api.Test
    fun `absolute paths keep forward slashes`() {
        org.junit.jupiter.api.Assertions.assertEquals("F:/proj/src/Main.kt",
            PiFilePathFilter.resolve("F:\\proj\\src\\Main.kt", null))
        org.junit.jupiter.api.Assertions.assertEquals("/home/p/a.kt", PiFilePathFilter.resolve("/home/p/a.kt", null))
    }

    @org.junit.jupiter.api.Test
    fun `relative path without project dir is unresolved`() {
        org.junit.jupiter.api.Assertions.assertNull(PiFilePathFilter.resolve("src/Main.kt", null))
    }
}
