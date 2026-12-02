package dev.pi.idebridge.bridge

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File

class ExtensionInstallerTest {

    @TempDir lateinit var tmp: File

    private fun bundle(indexContent: String, pkg: String = "{\"name\":\"pijbridge\",\"version\":\"0.1.0\"}"): BundledExtension =
        BundledExtension(mapOf("src/index.ts" to indexContent.toByteArray(), "package.json" to pkg.toByteArray()))

    private fun target() = File(tmp, "extensions/pijbridge")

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
        assertEquals(File(tmp, ".pi/agent/extensions/pijbridge"), ExtensionInstaller.targetDir(tmp, emptyMap()))
    }

    @Test
    fun `targetDir honors PI_CODING_AGENT_DIR`() {
        val custom = File(tmp, "custom-agent")
        assertEquals(File(custom, "extensions/pijbridge"), ExtensionInstaller.targetDir(tmp, mapOf("PI_CODING_AGENT_DIR" to custom.absolutePath)))
    }

    @Test
    fun `contentHash is order-independent and content-sensitive`() {
        val a = mapOf("src/index.ts" to "x".toByteArray(), "package.json" to "y".toByteArray())
        val b = mapOf("package.json" to "y".toByteArray(), "src/index.ts" to "x".toByteArray())
        assertEquals(ExtensionInstaller.contentHash(a), ExtensionInstaller.contentHash(b))
        assertNotEquals(ExtensionInstaller.contentHash(a), ExtensionInstaller.contentHash(mapOf("src/index.ts" to "z".toByteArray(), "package.json" to "y".toByteArray())))
    }

    @Test
    fun `status of absent install reports not installed and needs update`() {
        val st = ExtensionInstaller.status(target(), bundle("v1"))
        assertEquals(false, st.installed)
        assertEquals(false, st.upToDate)
        assertEquals(true, st.needsUpdate)
        assertEquals("0.1.0", st.bundledVersion)
        assertEquals(false, st.hasLocalEdits)
    }

    @Test
    fun `status of current install is up to date with version`() {
        val t = target()
        ExtensionInstaller.installOrUpdate(t, bundle("v1"))
        val st = ExtensionInstaller.status(t, bundle("v1"))
        assertEquals(true, st.installed)
        assertEquals(true, st.upToDate)
        assertEquals(false, st.needsUpdate)
        assertEquals("0.1.0", st.installedVersion)
    }

    @Test
    fun `status flags update available when bundle changed`() {
        val t = target()
        ExtensionInstaller.installOrUpdate(t, bundle("v1"))
        val st = ExtensionInstaller.status(t, bundle("v2"))
        assertEquals(false, st.upToDate)
        assertEquals(true, st.needsUpdate)
        assertEquals(false, st.hasLocalEdits)
    }

    @Test
    fun `status flags local edits`() {
        val t = target()
        ExtensionInstaller.installOrUpdate(t, bundle("v1"))
        File(t, "src/index.ts").writeText("edited")
        val st = ExtensionInstaller.status(t, bundle("v2"))
        assertEquals(true, st.hasLocalEdits)
        assertEquals(false, st.upToDate)
    }

    @Test
    fun `force update overwrites local edits`() {
        val t = target()
        ExtensionInstaller.installOrUpdate(t, bundle("v1"))
        File(t, "src/index.ts").writeText("edited")
        assertEquals(InstallOutcome.UPDATED, ExtensionInstaller.installOrUpdate(t, bundle("v2"), force = true))
        assertEquals("v2", File(t, "src/index.ts").readText())
    }

    @Test
    fun `legacy install dir migrates once, preserving contents`() {
        val legacy = File(tmp, ".pi/agent/extensions/pi-ide")
        legacy.mkdirs()
        File(legacy, "src/index.ts").apply { parentFile.mkdirs(); writeText("local edit") }
        assertEquals(true, ExtensionInstaller.migrateLegacyInstall(tmp, emptyMap()))
        val current = File(tmp, ".pi/agent/extensions/pijbridge")
        assertEquals("local edit", File(current, "src/index.ts").readText())
        assertEquals(false, legacy.exists())
        assertEquals(false, ExtensionInstaller.migrateLegacyInstall(tmp, emptyMap()))
    }

    @Test
    fun `migration never overwrites an existing new dir`() {
        val legacy = File(tmp, ".pi/agent/extensions/pi-ide")
        legacy.mkdirs()
        val current = File(tmp, ".pi/agent/extensions/pijbridge")
        current.mkdirs()
        assertEquals(false, ExtensionInstaller.migrateLegacyInstall(tmp, emptyMap()))
        assertEquals(true, legacy.isDirectory)
    }

    @Test
    fun `no legacy dir means no migration`() {
        assertEquals(false, ExtensionInstaller.migrateLegacyInstall(tmp, emptyMap()))
    }
}
