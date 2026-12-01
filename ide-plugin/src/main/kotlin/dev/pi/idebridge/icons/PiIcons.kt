package dev.pi.idebridge.icons

import com.intellij.openapi.util.IconLoader
import javax.swing.Icon

/** Original pi-glyph icons. Palette gray #6E6E6E is theme-patched by IconLoader (lighter on Darcula). */
object PiIcons {
    @JvmField val PI: Icon = IconLoader.getIcon("/icons/pi.svg", PiIcons::class.java)
    @JvmField val SEND_TO_PI: Icon = IconLoader.getIcon("/icons/sendToPi.svg", PiIcons::class.java)
}
