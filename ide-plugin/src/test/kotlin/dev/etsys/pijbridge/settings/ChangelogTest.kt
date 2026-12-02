package dev.etsys.pijbridge.settings

import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class ChangelogTest {

    @Test
    fun `bundled changelog loads and contains the current release section`() {
        val text = Changelog.load()
        assertNotNull(text, "CHANGELOG.md must be bundled into plugin resources")
        assertTrue(text!!.contains("## [0.2.2]"), "changelog must document the current version")
    }
}