package dev.etsys.pijbridge.startup

import dev.etsys.pijbridge.bridge.ExtensionStatus
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * Marketplace install-plugin-test rejects modal dialogs at startup: the install/update
 * decision must map to a non-blocking notification spec instead of a Yes/No dialog.
 */
class InstallPromptTest {

    private fun status(
        installed: Boolean = false,
        installedVersion: String? = null,
        upToDate: Boolean = false,
        hasLocalEdits: Boolean = false,
        unmanaged: Boolean = false,
    ) = ExtensionStatus(installed, installedVersion, "0.2.4", upToDate, hasLocalEdits, unmanaged)

    @Test
    fun `up to date stays silent`() {
        assertNull(installPromptFor(status(installed = true, installedVersion = "0.2.4", upToDate = true), "/x"))
    }

    @Test
    fun `fresh install offers an Install action, not a dialog`() {
        val p = installPromptFor(status(), "/target")!!
        assertEquals(InstallPrompt.Action.INSTALL, p.action)
        assertTrue(p.body.contains("0.2.4"))
        assertTrue(p.body.contains("/target"))
    }

    @Test
    fun `stale managed install offers an Update action with both versions`() {
        val p = installPromptFor(status(installed = true, installedVersion = "0.2.3"), "/target")!!
        assertEquals(InstallPrompt.Action.UPDATE, p.action)
        assertTrue(p.body.contains("0.2.3"))
        assertTrue(p.body.contains("0.2.4"))
    }

    @Test
    fun `unmanaged install never auto-overwrites - routes to Settings with a warning`() {
        val p = installPromptFor(status(unmanaged = true), "/target")!!
        assertEquals(InstallPrompt.Action.OPEN_SETTINGS, p.action)
        assertTrue(p.warning)
    }

    @Test
    fun `local edits are preserved and routed to Settings without warning`() {
        val p = installPromptFor(status(installed = true, installedVersion = "0.2.3", hasLocalEdits = true), "/target")!!
        assertEquals(InstallPrompt.Action.OPEN_SETTINGS, p.action)
        assertEquals(false, p.warning)
    }

    @Test
    fun `unmanaged takes precedence over local edits`() {
        val p = installPromptFor(status(unmanaged = true, hasLocalEdits = true), "/target")!!
        assertEquals(InstallPrompt.Action.OPEN_SETTINGS, p.action)
        assertTrue(p.warning)
    }
}
