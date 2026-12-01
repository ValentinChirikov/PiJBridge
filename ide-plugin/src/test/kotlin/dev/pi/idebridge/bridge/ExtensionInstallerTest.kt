package dev.pi.idebridge.bridge

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File

class ExtensionInstallerTest {

    @TempDir lateinit var tmp: File

    private fun bundle(indexContent: String, pkg: String = "{\"name\":\"pi-ide\"}"): BundledExtension =
        BundledExtension(mapOf("src/index.ts" to indexContent.toByteArray(), "package.json" to pkg.toByteArray()))

    private fun target() = File(tmp, "extensions/pi-ide")

    @Test
    fun `fresh install writes files and stamp`() {
        val t = target()
        val b = bundle("v1")
        assertEquals(InstallOutcome.INSTALLED, ExtensionInstaller.installOrUpdate(t, b))
        assertEquals("v1", File(t, "src/index.ts").readText())
        assertTrue(File(t, "package.json").exists())
        assertEquals(ExtensionInstaller.contentHash(b.files), File(t, ".pi-ide-bundle-version").readText().trim())
    }

    @Test
    fun `second install of same bundle is up to date`() {
        val t = target()
        ExtensionInstaller.installOrUpdate(t, bundle("v1"))
        assertEquals(InstallOutcome.UP_TO_DATE, ExtensionInstaller.installOrUpdate(t, bundle("v1")))
    }

    @Test
    fun `changed bundle updates an untouched install`() {
        val t = target()
        ExtensionInstaller.installOrUpdate(t, bundle("v1"))
        assertEquals(InstallOutcome.UPDATED, ExtensionInstaller.installOrUpdate(t, bundle("v2")))
        assertEquals("v2", File(t, "src/index.ts").readText())
    }

    @Test
    fun `local edits are never clobbered`() {
        val t = target()
        ExtensionInstaller.installOrUpdate(t, bundle("v1"))
        File(t, "src/index.ts").writeText("my local edit")
        assertEquals(InstallOutcome.SKIPPED_LOCAL_EDITS, ExtensionInstaller.installOrUpdate(t, bundle("v2")))
        assertEquals("my local edit", File(t, "src/index.ts").readText())
    }

    @Test
    fun `targetDir defaults under home pi agent`() {
        assertEquals(File(tmp, ".pi/agent/extensions/pi-ide"), ExtensionInstaller.targetDir(tmp, emptyMap()))
    }

    @Test
    fun `targetDir honors PI_CODING_AGENT_DIR`() {
        val custom = File(tmp, "custom-agent")
        assertEquals(File(custom, "extensions/pi-ide"), ExtensionInstaller.targetDir(tmp, mapOf("PI_CODING_AGENT_DIR" to custom.absolutePath)))
    }

    @Test
    fun `contentHash is order-independent and content-sensitive`() {
        val a = mapOf("src/index.ts" to "x".toByteArray(), "package.json" to "y".toByteArray())
        val b = mapOf("package.json" to "y".toByteArray(), "src/index.ts" to "x".toByteArray())
        assertEquals(ExtensionInstaller.contentHash(a), ExtensionInstaller.contentHash(b))
        assertNotEquals(ExtensionInstaller.contentHash(a), ExtensionInstaller.contentHash(mapOf("src/index.ts" to "z".toByteArray(), "package.json" to "y".toByteArray())))
    }
}
