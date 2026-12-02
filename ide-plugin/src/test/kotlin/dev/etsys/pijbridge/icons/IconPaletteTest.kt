package dev.etsys.pijbridge.icons

import com.intellij.util.SVGLoader
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.awt.image.BufferedImage
import java.io.File
import javax.imageio.ImageIO

/**
 * Icons must use the New UI toolbar palette (expui literals: light #6C707E, dark #CED0D6)
 * so they match neighboring platform icons. Also dumps 16px previews (4x nearest-neighbor
 * upscale) to build/icon-preview for visual comparison against platform icons.
 */
class IconPaletteTest {

    private fun render(resource: String): BufferedImage {
        val url = javaClass.getResource(resource) ?: error("missing $resource")
        return SVGLoader.load(url, 1f) as BufferedImage
    }

    private fun hasColor(img: BufferedImage, rgb: Int): Boolean {
        for (y in 0 until img.height) for (x in 0 until img.width) {
            if (img.getRGB(x, y) and 0xFFFFFF == rgb) return true
        }
        return false
    }

    private fun dumpPreview(name: String, img: BufferedImage) {
        val scale = 4
        val up = BufferedImage(img.width * scale, img.height * scale, BufferedImage.TYPE_INT_ARGB)
        for (y in 0 until up.height) for (x in 0 until up.width) {
            up.setRGB(x, y, img.getRGB(x / scale, y / scale))
        }
        val dir = File("build/icon-preview")
        dir.mkdirs()
        ImageIO.write(up, "png", File(dir, "$name.png"))
    }

    @Test
    fun `dark icons use the New UI dark toolbar color CED0D6`() {
        for (r in listOf("/icons/pi_dark.svg", "/icons/sendToPi_dark.svg")) {
            val img = render(r)
            dumpPreview(r.substringAfterLast('/').removeSuffix(".svg"), img)
            assertTrue(hasColor(img, 0xCED0D6), "$r must contain fully-covered #CED0D6 pixels")
        }
    }

    @Test
    fun `light icons use the New UI light toolbar color 6C707E`() {
        for (r in listOf("/icons/pi.svg", "/icons/sendToPi.svg")) {
            val img = render(r)
            dumpPreview(r.substringAfterLast('/').removeSuffix(".svg"), img)
            assertTrue(hasColor(img, 0x6C707E), "$r must contain fully-covered #6C707E pixels")
        }
    }

    @Test
    fun `platform reference icons render for comparison`() {
        for (r in listOf("/expui/general/search_dark.svg", "/expui/general/settings_dark.svg")) {
            val url = javaClass.getResource(r) ?: continue // platform resource layout varies
            val img = SVGLoader.load(url, 1f) as BufferedImage
            dumpPreview("platform_" + r.substringAfterLast('/').removeSuffix(".svg"), img)
        }
    }
}