package dev.etsys.pijbridge.bridge.tools

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/**
 * 2025.x deprecates every no-reason DaemonCodeAnalyzer.restart overload, but the
 * reason-arg replacement does not exist on the 242 floor. The shim must prefer the
 * 2-arg restart when present and fall back to the 1-arg one, without hard bytecode
 * references to either (the Marketplace verifier scans references, not reachability).
 */
class DaemonRestartCompatTest {

    @Suppress("unused")
    class NewDaemon {
        var calls = mutableListOf<String>()
        fun restart(file: Any, reason: Any) { calls.add("new:$file:$reason") }
        fun restart(file: Any) { calls.add("old:$file") }
    }

    @Suppress("unused")
    class OldDaemon {
        var calls = mutableListOf<String>()
        fun restart(file: Any) { calls.add("old:$file") }
    }

    @Test
    fun `prefers the reason-arg restart when available`() {
        val d = NewDaemon()
        DaemonRestartCompat.restart(d, "file")
        assertEquals(1, d.calls.size)
        assertEquals(true, d.calls[0].startsWith("new:file:"))
    }

    @Test
    fun `falls back to the single-arg restart on old platforms`() {
        val d = OldDaemon()
        DaemonRestartCompat.restart(d, "file")
        assertEquals(listOf("old:file"), d.calls)
    }

    @Test
    fun `a daemon without any restart method is a no-op, not a crash`() {
        DaemonRestartCompat.restart(Object(), "file")
    }
}
