package dev.etsys.pijbridge.settings

/** The bundled CHANGELOG.md (plugin resources root); null when unavailable. */
object Changelog {
    fun load(): String? =
        Changelog::class.java.getResourceAsStream("/CHANGELOG.md")
            ?.use { it.readBytes().toString(Charsets.UTF_8) }
}