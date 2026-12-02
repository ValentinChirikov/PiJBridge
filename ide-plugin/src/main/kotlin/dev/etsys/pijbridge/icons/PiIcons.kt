package dev.etsys.pijbridge.icons

import com.intellij.openapi.util.IconLoader
import javax.swing.Icon

/** Original pi-glyph icons. New UI toolbar palette (expui literals): light #6C707E, dark #CED0D6;
 *  1px strokes on half-pixel centers to match platform icon weight and crispness. */
object PiIcons {
    @JvmField val PI: Icon = IconLoader.getIcon("/icons/pi.svg", PiIcons::class.java)
    @JvmField val SEND_TO_PI: Icon = IconLoader.getIcon("/icons/sendToPi.svg", PiIcons::class.java)
}
