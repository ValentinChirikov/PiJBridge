package dev.etsys.pijbridge.bridge

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** tofix #14: disabling bind-all must rebind the running server, not wait for a restart. */
class RebindDecisionTest {

    @Test
    fun `hostFor maps the setting to the bind address`() {
        assertEquals("0.0.0.0", BridgeService.hostFor(bindAll = true))
        assertEquals("127.0.0.1", BridgeService.hostFor(bindAll = false))
    }

    @Test
    fun `running server with a different host needs rebind`() {
        assertTrue(BridgeService.needsRebind(running = true, boundHost = "0.0.0.0", bindAll = false))
        assertTrue(BridgeService.needsRebind(running = true, boundHost = "127.0.0.1", bindAll = true))
    }

    @Test
    fun `matching host or stopped server needs no rebind`() {
        assertFalse(BridgeService.needsRebind(running = true, boundHost = "127.0.0.1", bindAll = false))
        assertFalse(BridgeService.needsRebind(running = true, boundHost = "0.0.0.0", bindAll = true))
        assertFalse(BridgeService.needsRebind(running = false, boundHost = null, bindAll = true))
    }
}
