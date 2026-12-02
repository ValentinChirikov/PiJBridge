package dev.etsys.pijbridge.settings

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File

class BridgeSettingsTest {

    @Test
    fun `fresh state defaults match spec (intercept on by default)`() {
        val s = BridgeSettings.State()
        assertEquals("pi", s.piCommand)
        assertEquals("intercept", s.diffReviewMode)
        assertEquals(true, s.skipDiffForAutoApprove)
        assertEquals(true, s.shareSelection)
        assertEquals(true, s.shareDiagnostics)
        assertEquals(false, s.bindAllInterfaces)
        assertEquals(false, s.hideToolbarButton)
    }

    @Test
    fun `legacy storage migrates once and never overwrites current`(@TempDir tmp: File) {
        val legacy = File(tmp, "pi-ide-bridge.xml")
        val current = File(tmp, "PiJBridge.xml")
        legacy.writeText("<legacy/>")
        assertEquals(true, BridgeSettings.migrateLegacyStorage(tmp))
        assertEquals("<legacy/>", current.readText())
        current.writeText("<current/>")
        assertEquals(false, BridgeSettings.migrateLegacyStorage(tmp))
        assertEquals("<current/>", current.readText())
        assertEquals(true, legacy.isFile, "legacy file left untouched")
    }

    @Test
    fun `no legacy file means no migration`(@TempDir tmp: File) {
        assertEquals(false, BridgeSettings.migrateLegacyStorage(tmp))
        assertEquals(false, File(tmp, "PiJBridge.xml").exists())
    }
}