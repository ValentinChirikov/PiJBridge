package dev.pi.idebridge.icons

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.fail
import javax.xml.parsers.DocumentBuilderFactory

/** Pins icon resources: presence, SVG validity, exact sizes, theme-patchable palette (no IDE fixture). */
class IconsTest {

    private fun resourceText(path: String): String =
        javaClass.getResourceAsStream(path)?.bufferedReader()?.use { it.readText() }
            ?: fail("missing icon resource: $path")

    private fun assertSvg(path: String, expectedViewBox: String): String {
        val text = resourceText(path)
        val doc = DocumentBuilderFactory.newInstance().newDocumentBuilder()
            .parse(text.byteInputStream())
        assertEquals("svg", doc.documentElement.tagName, "$path root must be <svg>")
        assertEquals(expectedViewBox, doc.documentElement.getAttribute("viewBox"), "$path viewBox")
        return text
    }

    @Test
    fun `plugin icon is a 40x40 svg in META-INF`() {
        assertSvg("/META-INF/pluginIcon.svg", "0 0 40 40")
    }

    @Test
    fun `action icons are 16x16 svgs with dark variants`() {
        assertSvg("/icons/pi.svg", "0 0 16 16")
        assertSvg("/icons/sendToPi.svg", "0 0 16 16")
        assertSvg("/icons/pi_dark.svg", "0 0 16 16")
        assertSvg("/icons/sendToPi_dark.svg", "0 0 16 16")
    }

    @Test
    fun `action icons use theme-correct palette grays`() {
        assertTrue(resourceText("/icons/pi.svg").contains("#6E6E6E"), "pi.svg light fill must be #6E6E6E")
        assertTrue(resourceText("/icons/sendToPi.svg").contains("#6E6E6E"), "sendToPi.svg light fill must be #6E6E6E")
        assertTrue(resourceText("/icons/pi_dark.svg").contains("#AFB1B3"), "pi_dark.svg must fill with #AFB1B3")
        assertTrue(resourceText("/icons/sendToPi_dark.svg").contains("#AFB1B3"), "sendToPi_dark.svg must fill with #AFB1B3")
    }
}
