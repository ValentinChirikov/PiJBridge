package dev.etsys.pijbridge.bridge

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class ContextNotifierTest {

    @Test
    fun `reference end line is 1-based inclusive for a mid-line end`() {
        // selection lines 2..8 (0-based), ends mid-line 8 -> ref lines 3-9
        assertEquals(9, ContextNotifier.referenceEndLine(2, 8, 5))
    }

    @Test
    fun `whole-line selection ending at column 0 does not overshoot`() {
        // Shift+Down style: ends at col 0 of line 9 (0-based) -> last selected line is 8 -> ref end 9
        assertEquals(9, ContextNotifier.referenceEndLine(2, 9, 0))
    }

    @Test
    fun `single-line selection is unaffected`() {
        assertEquals(3, ContextNotifier.referenceEndLine(2, 2, 0))
        assertEquals(3, ContextNotifier.referenceEndLine(2, 2, 7))
    }

    @Test
    fun `first-line whole-line selection`() {
        assertEquals(1, ContextNotifier.referenceEndLine(0, 1, 0))
    }
}