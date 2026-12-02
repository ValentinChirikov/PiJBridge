package dev.etsys.pijbridge.bridge

import java.io.File

/**
 * Installed-state detection for pi-permission-system — the pi package that adjudicates
 * tool permissions and enables auto-approve (which the skipDiffForAutoApprove toggle
 * defers to). Mirrors the pi-extension detection roots: <agentDir>/npm/node_modules,
 * scoped and plain package names.
 */
object PermissionSystem {
    const val INSTALL_ARG = "npm:@gotgenes/pi-permission-system"

    fun agentDir(): File =
        System.getenv("PI_CODING_AGENT_DIR")?.let { File(it) }
            ?: File(System.getProperty("user.home"), ".pi/agent")

    /** Installed package version, or null when not installed/unparseable. */
    fun installedVersion(dir: File = agentDir()): String? {
        for (name in listOf("@gotgenes/pi-permission-system", "pi-permission-system")) {
            val pkg = File(dir, "npm/node_modules/$name/package.json")
            if (pkg.isFile) {
                val v = ExtensionInstaller.versionOf(pkg.readBytes())
                if (v != "?") return v
            }
        }
        return null
    }
}