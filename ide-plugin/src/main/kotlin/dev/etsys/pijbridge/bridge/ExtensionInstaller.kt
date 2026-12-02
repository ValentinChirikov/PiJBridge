package dev.etsys.pijbridge.bridge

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
    /** Manifest-listed files missing from disk (corrupt/partial install). */
    val incomplete: Boolean = false,
) {
    val needsUpdate: Boolean get() = !upToDate
}

/**
 * Installs/updates the bundled pi extension into pi's extensions dir. Hash-stamped so a
 * changed bundle updates an untouched install but never clobbers the user's local edits.
 */
object ExtensionInstaller {

    private const val STAMP = ".pi-ide-bundle-version"
    private const val MANIFEST = ".pi-ide-bundle-manifest"
    private const val LOCK = ".install.lock"
    private const val RESOURCE_ROOT = "/bundled-extension"

    // FileChannel.lock is per-JVM: overlapping locks in one JVM throw. Serialize in-process too.
    private val jvmLock = Any()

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
        val manifest = readManifest(target)
        if (manifest != null) {
            val v = verifyAgainstManifest(target, manifest)
            if (v.edited && !force) return InstallOutcome.SKIPPED_LOCAL_EDITS
            if (stamp == bundledHash && !v.edited && !v.missing) return InstallOutcome.UP_TO_DATE
            write(target, bundled, bundledHash)
            return InstallOutcome.UPDATED
        }
        // Legacy stamp-only install (no manifest): verify over the bundle's key set.
        val installed = bundled.files.keys.associateWith { rel ->
            val f = File(target, rel)
            if (f.exists()) f.readBytes() else ByteArray(0)
        }
        val untouched = contentHash(installed) == stamp
        if (stamp == bundledHash && untouched) return InstallOutcome.UP_TO_DATE
        // Without a manifest the old file set is unknown; be conservative (tofix #5).
        if (!untouched && !force) return InstallOutcome.SKIPPED_LOCAL_EDITS
        write(target, bundled, bundledHash)
        return InstallOutcome.UPDATED
    }

    private class Verification(val edited: Boolean, val missing: Boolean)

    private fun verifyAgainstManifest(target: File, manifest: Map<String, String>): Verification {
        var edited = false
        var missing = false
        for ((rel, hash) in manifest) {
            val f = File(target, rel)
            if (!f.exists()) { missing = true; continue }
            if (sha256(f.readBytes()) != hash) edited = true
        }
        return Verification(edited, missing)
    }

    private fun sha256(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    /** relPath -> sha256 of the installed content; null when absent/unparseable (pre-manifest install). */
    private fun readManifest(target: File): Map<String, String>? {
        val f = File(target, MANIFEST)
        if (!f.exists()) return null
        val map = HashMap<String, String>()
        for (line in f.readLines()) {
            if (line.isBlank()) continue
            val parts = line.split("  ", limit = 2)
            if (parts.size != 2 || parts[0].length != 64) return null
            map[parts[1]] = parts[0]
        }
        return map.ifEmpty { null }
    }

    private fun writeManifest(target: File, files: Map<String, ByteArray>) {
        val text = files.keys.sorted().joinToString("\n") { rel -> "${sha256(files[rel] ?: ByteArray(0))}  $rel" }
        File(target, MANIFEST).writeText(text + "\n")
    }

    /** Any real file anywhere in the tree (nested-only installs count too); the lock file doesn't. */
    private fun isPopulated(target: File): Boolean =
        target.isDirectory && target.walkTopDown().any { it.isFile && it.name != LOCK }

    /** Copy the whole install dir to a timestamped sibling before a destructive overwrite.
     * Names are collision-free; only a freshly created dest is removed on failure (review M3). */
    private fun backup(target: File) {
        val stamp = java.time.LocalDateTime.now().format(java.time.format.DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss"))
        var dest = File(target.parentFile, "${target.name}.backup-$stamp")
        var n = 1
        while (dest.exists()) dest = File(target.parentFile, "${target.name}.backup-$stamp-${n++}")
        if (!target.copyRecursively(dest, overwrite = false)) {
            dest.deleteRecursively()
            throw java.io.IOException("Could not back up ${target.path} to ${dest.path}; refusing to overwrite")
        }
    }

    /** Locked, rollback-safe write: snapshot -> new files -> delete removed -> manifest -> stamp last. */
    private fun write(target: File, bundled: BundledExtension, hash: String) {
        synchronized(jvmLock) {
            target.mkdirs()
            java.io.RandomAccessFile(File(target, LOCK), "rw").use { raf ->
                raf.channel.lock().use { _ ->
                    val oldManifest = readManifest(target)
                    val hadFiles = target.listFiles()?.any { it.isFile && it.name != LOCK } == true
                    val snapshot = File(target.parentFile, "${target.name}.rollback-${System.nanoTime()}")
                    if (hadFiles) {
                        target.walkTopDown().filter { it.isFile && it.name != LOCK }.forEach { src ->
                            val dst = File(snapshot, src.relativeTo(target).path)
                            dst.parentFile?.mkdirs()
                            src.copyTo(dst, overwrite = true)
                        }
                    }
                    val written = mutableListOf<File>()
                    try {
                        for ((rel, bytes) in bundled.files) {
                            val f = File(target, rel)
                            f.parentFile?.mkdirs()
                            f.writeBytes(bytes)
                            written.add(f)
                        }
                        oldManifest?.keys?.filter { it !in bundled.files }?.forEach { File(target, it).delete() }
                        writeManifest(target, bundled.files)
                        File(target, STAMP).writeText(hash)
                    } catch (e: Exception) {
                        if (hadFiles) {
                            restore(target, snapshot)
                        } else {
                            // Failed FRESH install: remove partial files so the dir is not
                            // later misclassified as an unmanaged installation (review M1).
                            written.forEach { runCatching { it.delete() } }
                            runCatching { File(target, MANIFEST).delete() }
                            runCatching { File(target, STAMP).delete() }
                        }
                        throw e
                    } finally {
                        snapshot.deleteRecursively()
                    }
                }
            }
        }
    }

    private fun restore(target: File, snapshot: File) {
        val snapshotRels = snapshot.walkTopDown().filter { it.isFile }
            .map { it.relativeTo(snapshot).path.replace('\\', '/') }.toSet()
        target.walkTopDown().filter { it.isFile }.forEach { f ->
            val rel = f.relativeTo(target).path.replace('\\', '/')
            if (rel !in snapshotRels && rel != LOCK) f.delete()
        }
        snapshot.walkTopDown().filter { it.isFile }.forEach { src ->
            val rel = src.relativeTo(snapshot).path.replace('\\', '/')
            if (rel == LOCK) return@forEach
            val dst = File(target, rel)
            dst.parentFile?.mkdirs()
            dst.setWritable(true)
            src.copyTo(dst, overwrite = true)
        }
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
        val manifest = readManifest(target)
        if (manifest != null) {
            val v = verifyAgainstManifest(target, manifest)
            val upToDate = stamp == bundledHash && !v.edited && !v.missing
            return ExtensionStatus(true, installedVersion, bundledVersion, upToDate,
                hasLocalEdits = v.edited, incomplete = v.missing)
        }
        // Legacy stamp-only install: verify content, not just the stamp (tofix #6).
        val installed = bundled.files.keys.associateWith { rel ->
            val f = File(target, rel)
            if (f.exists()) f.readBytes() else ByteArray(0)
        }
        val untouched = contentHash(installed) == stamp
        val upToDate = stamp == bundledHash && untouched
        return ExtensionStatus(true, installedVersion, bundledVersion, upToDate, hasLocalEdits = !untouched)
    }

    /** Parse `version` from a package.json payload; "?" when absent/unparseable. */
    fun versionOf(packageJson: ByteArray?): String {
        if (packageJson == null) return "?"
        val m = Regex("\"version\"\\s*:\\s*\"([^\"]+)\"").find(packageJson.toString(Charsets.UTF_8))
        return m?.groupValues?.get(1) ?: "?"
    }
}
