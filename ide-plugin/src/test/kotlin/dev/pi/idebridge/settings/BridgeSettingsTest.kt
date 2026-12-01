package dev.pi.idebridge.settings

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class BridgeSettingsTest {

    @Test
    fun `fresh state defaults match spec (intercept on by default)`() {
        val s = BridgeSettings.State()
        assertEquals("pi", s.piCommand)
        assertEquals("intercept", s.diffReviewMode)
        assertEquals(true, s.shareSelection)
        assertEquals(true, s.shareDiagnostics)
        assertEquals(false, s.bindAllInterfaces)
        assertEquals(false, s.hideToolbarButton)
    }
}