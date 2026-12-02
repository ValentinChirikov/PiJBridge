package dev.etsys.pijbridge.util

import com.intellij.openapi.util.SystemInfo
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class PathUtilTest {

    @Test
    fun `normalize converts separators, lowercases drive, drops trailing slash`() {
        assertEquals("f:/DevCloud/X", PathUtil.normalize("F:\\DevCloud\\X\\"))
        assertEquals("f:/DevCloud/X", PathUtil.normalize("f:/DevCloud/X/"))
        assertEquals("f:/DevCloud/X", PathUtil.normalize("F:/DevCloud\\X"))
        assertEquals("/home/user/p", PathUtil.normalize("/home/user/p/"))
    }

    @Test
    fun `isInside matches folder case-insensitively on windows`() {
        val inside = PathUtil.isInside("f:/DevCloud/X/a.kt", listOf("F:/DevCloud/X"))
        if (SystemInfo.isWindows) assertTrue(inside) else assertFalse(inside)
        // exact-case match works on every platform
        assertTrue(PathUtil.isInside("f:/DevCloud/X/a.kt", listOf("f:/DevCloud/X")))
    }

    @Test
    fun `isInside requires path boundary, not string prefix`() {
        assertFalse(PathUtil.isInside("f:/DevCloud/XY/a.kt", listOf("f:/DevCloud/X")))
    }

    @Test
    fun `relative folder entries never match an absolute file`() {
        assertFalse(PathUtil.isInside("f:/DevCloud/X/a.kt", listOf("X")))
        assertFalse(PathUtil.isInside("f:/DevCloud/X/a.kt", listOf("DevCloud/X")))
    }

    @Test
    fun `file equal to folder is not inside`() {
        assertFalse(PathUtil.isInside("f:/DevCloud/X", listOf("f:/DevCloud/X")))
    }

    @Test
    fun `nested file is inside`() {
        assertTrue(PathUtil.isInside("f:/DevCloud/X/sub/deep/a.kt", listOf("f:/DevCloud/X")))
    }
}
// ---- tofix #23: drive-root workspaces ----

class PathUtilRootTest {

    @org.junit.jupiter.api.Test
    fun `normalize preserves drive roots and posix root`() {
        org.junit.jupiter.api.Assertions.assertEquals("c:/", PathUtil.normalize("C:\\"))
        org.junit.jupiter.api.Assertions.assertEquals("c:/", PathUtil.normalize("C:/"))
        org.junit.jupiter.api.Assertions.assertEquals("/", PathUtil.normalize("/"))
    }

    @org.junit.jupiter.api.Test
    fun `isInside handles root folders`() {
        org.junit.jupiter.api.Assertions.assertTrue(PathUtil.isInside("c:/x.txt", listOf("c:/")))
        org.junit.jupiter.api.Assertions.assertTrue(PathUtil.isInside("c:/sub/x.txt", listOf("C:\\")))
        org.junit.jupiter.api.Assertions.assertTrue(PathUtil.isInside("/x.txt", listOf("/")))
        org.junit.jupiter.api.Assertions.assertFalse(PathUtil.isInside("c:/", listOf("c:/")))
        org.junit.jupiter.api.Assertions.assertFalse(PathUtil.isInside("d:/x.txt", listOf("c:/")))
    }
}
