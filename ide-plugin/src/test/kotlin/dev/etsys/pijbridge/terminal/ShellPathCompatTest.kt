package dev.etsys.pijbridge.terminal

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

/**
 * Marketplace verifies against newer IDEs where TerminalOptionsProvider.getShellPath()
 * is deprecated, but TerminalLocalOptions does not exist on the 242 floor. The accessor
 * must work on both without a hard reference to the deprecated member.
 */
class ShellPathCompatTest {

    @Suppress("unused") // invoked reflectively
    class FakeLegacyProvider {
        fun getShellPath(): String = "C:/Git/bin/bash.exe"
    }

    @Suppress("unused")
    class ThrowingProvider {
        fun getShellPath(): String = throw IllegalStateException("boom")
    }

    @Test
    fun `no new API on test classpath and no provider yields null`() {
        assertNull(ShellPathCompat.shellPath(null))
    }

    @Test
    fun `falls back to the legacy provider reflectively`() {
        assertEquals("C:/Git/bin/bash.exe", ShellPathCompat.shellPath(FakeLegacyProvider()))
    }

    @Test
    fun `a throwing provider degrades to null instead of breaking the action`() {
        assertNull(ShellPathCompat.shellPath(ThrowingProvider()))
    }
}
