package dev.etsys.pijbridge.terminal

/**
 * Reads the configured terminal shell path across platform versions:
 * - 2025.2+: `TerminalLocalOptions.getInstance().shellPath`
 * - 2024.2–2025.1: `TerminalOptionsProvider.getShellPath()` (not deprecated there)
 *
 * Both are looked up reflectively so the bytecode carries no reference to the member
 * that newer platforms deprecate — the Marketplace verifier scans references, not
 * reachability, and our 242 floor cannot compile against TerminalLocalOptions at all.
 */
object ShellPathCompat {

    fun shellPath(legacyProvider: Any?): String? {
        try {
            val cls = Class.forName("org.jetbrains.plugins.terminal.settings.TerminalLocalOptions")
            val instance = cls.getMethod("getInstance").invoke(null)
            (cls.getMethod("getShellPath").invoke(instance) as? String)?.let { return it }
        } catch (_: Exception) {
            // Pre-2025.2 platform (or terminal plugin absent): use the legacy provider.
        }
        val provider = legacyProvider ?: return null
        return try {
            provider.javaClass.getMethod("getShellPath").invoke(provider) as? String
        } catch (_: Exception) {
            null
        }
    }
}
