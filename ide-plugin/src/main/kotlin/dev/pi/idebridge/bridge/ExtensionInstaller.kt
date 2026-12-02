package dev.pi.idebridge.bridge

import java.io.File
import java.security.MessageDigest

/** The extension files bundled in the plugin, keyed by relative path (e.g. "src/index.ts"). */
data class BundledExtension(val files: Map<String, ByteArray>)

enum class InstallOutcome { INSTALLED, UPDATED, UP_TO_DATE, SKIPPED_LOCAL_EDITS, SKIPPED_UNMANAGED }

/** Outcome of the one-time legacy (pi-ide -> pijbridge) migration. Conflicts are surfaced, never silent. */
enum class MigrationResult { MIGRATED, NO_LEGACY, BOTH_EXIST, RENAME_FAILED }

/** Snapshot of the installed extension vs the bundled one (for startup prompt + settings panel). */
data class ExtensionStatus(
    val installed: Boolean,
    val installedVersion: String?,
    val bundledVersion: String,
    val upToDate: Boolean,
    val hasLocalEdits: Boolean,
    /** Populated directory without a version stamp: manually copied / legacy unmanaged install. */
    val unmanaged: Boolean = false,
) {
    val needsUpdate: Boolean get() = !upToDate
}

/**
 * Installs/updates the bundled pi extension into pi's extensions dir. Hash-stamped so a
 * changed bundle updates an untouched install but never clobbers the user's local edits.
 */
object ExtensionInstaller {

    private const val STAMP = ".pi-ide-bundle-version"
    private const val RESOURCE_ROOT = "/bundled-extension"

    /** `(PI_CODING_AGENT_DIR ?: ~/.pi/agent)/extensions/pijbridge`. */
    fun targetDir(home: File, env: Map<String, String>): File =
        File(agentDir(home, env), "extensions/pijbridge")

    private fun agentDir(home: File, env: Map<String, String>): File =
        env["PI_CODING_AGENT_DIR"]?.takeIf { it.isNotBlank() }?.let { File(it) }
            ?: File(home, ".pi/agent")

    /** One-time rename of the pre-rename install dir (extensions/pi-ide) so upgrades keep
     *  local edits and the hash stamp. No-op when the new dir exists or legacy is absent. */
    fun migrateLegacyInstall(home: File, env: Map<String, String>): MigrationResult {
        val legacy = File(agentDir(home, env), "extensions/pi-ide")
        val current = File(agentDir(home, env), "extensions/pijbridge")
        if (!legacy.isDirectory) return MigrationResult.NO_LEGACY
        if (current.exists()) return MigrationResult.BOTH_EXIST
        return if (legacy.renameTo(current)) MigrationResult.MIGRATED else MigrationResult.RENAME_FAILED
    }

    /** SHA-256 over sorted (relPath \0 content \0); stable regardless of map iteration order. */
    fun contentHash(files: Map<String, ByteArray>): String {
        val md = MessageDigest.getInstance("SHA-256")
        for (rel in files.keys.sorted()) {
            md.update(rel.toByteArray(Charsets.UTF_8)); md.update(0)
            md.update(files[rel] ?: ByteArray(0)); md.update(0)
        }
        return md.digest().joinToString("") { "%02x".format(it) }
    }

    fun installOrUpdate(target: File, bundled: BundledExtension, force: Boolean = false): InstallOutcome {
        val bundledHash = contentHash(bundled.files)
        val stampFile = File(target, STAMP)
        val stamp = if (stampFile.exists()) stampFile.readText().trim() else null
        if (stamp == null) {
            if (isPopulated(target)) {
                // Unmanaged install: never clobber without an explicit, backed-up force (tofix #2).
                if (!force) return InstallOutcome.SKIPPED_UNMANAGED
                backup(target)
            }
            write(target, bundled, bundledHash)
            return InstallOutcome.INSTALLED
        }
        if (stamp == bundledHash) return InstallOutcome.UP_TO_DATE
        val installed = bundled.files.keys.associateWith { rel ->
            val f = File(target, rel)
            if (f.exists()) f.readBytes() else ByteArray(0)
        }
        if (contentHash(installed) != stamp && !force) return InstallOutcome.SKIPPED_LOCAL_EDITS
        write(target, bundled, bundledHash)
        return InstallOutcome.UPDATED
    }

    private fun isPopulated(target: File): Boolean =
        target.isDirectory && (target.listFiles()?.isNotEmpty() == true)

    /** Copy the whole install dir to a timestamped sibling before a destructive overwrite. */
    private fun backup(target: File) {
        val stamp = java.time.LocalDateTime.now().format(java.time.format.DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss"))
        val dest = File(target.parentFile, "${target.name}.backup-$stamp")
        if (!target.copyRecursively(dest, overwrite = false)) {
            dest.deleteRecursively()
            throw java.io.IOException("Could not back up ${target.path} to ${dest.path}; refusing to overwrite")
        }
    }

    private fun write(target: File, bundled: BundledExtension, hash: String) {
        for ((rel, bytes) in bundled.files) {
            val f = File(target, rel)
            f.parentFile?.mkdirs()
            f.writeBytes(bytes)
        }
        File(target, STAMP).writeText(hash)
    }

    /** Read the bundled extension from plugin classpath resources (manifest-driven). */    fun fromClasspath(): BundledExtension? {
        val manifest = readResource("$RESOURCE_ROOT/manifest.txt") ?: return null
        val files = LinkedHashMap<String, ByteArray>()
        for (rel in manifest.toString(Charsets.UTF_8).lines().map { it.trim() }.filter { it.isNotEmpty() }) {
            val bytes = readResource("$RESOURCE_ROOT/$rel") ?: return null
            files[rel] = bytes
        }
        return if (files.isEmpty()) null else BundledExtension(files)
    }

    private fun readResource(path: String): ByteArray? =
        ExtensionInstaller::class.java.getResourceAsStream(path)?.use { it.readBytes() }

    /** Compare installed state against the bundle without writing anything. */
    fun status(target: File, bundled: BundledExtension): ExtensionStatus {
        val bundledVersion = versionOf(bundled.files["package.json"])
        val bundledHash = contentHash(bundled.files)
        val stampFile = File(target, STAMP)
        if (!stampFile.exists()) {
            return if (isPopulated(target)) {
                ExtensionStatus(true, versionOf(File(target, "package.json").takeIf { it.exists() }?.readBytes()),
                    bundledVersion, upToDate = false, hasLocalEdits = false, unmanaged = true)
            } else {
                ExtensionStatus(false, null, bundledVersion, upToDate = false, hasLocalEdits = false)
            }
        }
        val stamp = stampFile.readText().trim()
        val installedVersion = versionOf(File(target, "package.json").takeIf { it.exists() }?.readBytes())
        val upToDate = stamp == bundledHash
        val hasLocalEdits = if (upToDate) false else {
            val installed = bundled.files.keys.associateWith { rel ->
                val f = File(target, rel)
                if (f.exists()) f.readBytes() else ByteArray(0)
            }
            contentHash(installed) != stamp
        }
        return ExtensionStatus(true, installedVersion, bundledVersion, upToDate, hasLocalEdits)
    }

    /** Parse `version` from a package.json payload; "?" when absent/unparseable. */
    fun versionOf(packageJson: ByteArray?): String {
        if (packageJson == null) return "?"
        val m = Regex("\"version\"\\s*:\\s*\"([^\"]+)\"").find(packageJson.toString(Charsets.UTF_8))
        return m?.groupValues?.get(1) ?: "?"
    }
}
