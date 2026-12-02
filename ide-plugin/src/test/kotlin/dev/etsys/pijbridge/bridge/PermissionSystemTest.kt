package dev.etsys.pijbridge.bridge

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File

class PermissionSystemTest {

    @TempDir
    lateinit var tmp: File

    private fun install(name: String, json: String) {
        val dir = File(tmp, "npm/node_modules/$name")
        dir.mkdirs()
        File(dir, "package.json").writeText(json)
    }

    @Test
    fun `not installed yields null`() {
        assertNull(PermissionSystem.installedVersion(tmp))
    }

    @Test
    fun `scoped package version is detected`() {
        install("@gotgenes/pi-permission-system", """{"name":"@gotgenes/pi-permission-system","version":"46.1.0"}""")
        assertEquals("46.1.0", PermissionSystem.installedVersion(tmp))
    }

    @Test
    fun `plain package name is detected too`() {
        install("pi-permission-system", """{"name":"pi-permission-system","version":"47.0.0"}""")
        assertEquals("47.0.0", PermissionSystem.installedVersion(tmp))
    }

    @Test
    fun `unparseable package json yields null`() {
        install("@gotgenes/pi-permission-system", "not json")
        assertNull(PermissionSystem.installedVersion(tmp))
    }
}