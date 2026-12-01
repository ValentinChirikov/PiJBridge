package dev.pi.idebridge.bridge

import java.io.File
import java.security.MessageDigest

/** The extension files bundled in the plugin, keyed by relative path (e.g. "src/index.ts"). */
data class BundledExtension(val files: Map<String, ByteArray>)

enum class InstallOutcome { INSTALLED, UPDATED, UP_TO_DATE, SKIPPED_LOCAL_EDITS }

/**
 * Installs/updates the bundled pi extension into pi's extensions dir. Hash-stamped so a
 * changed bundle updates an untouched install but never clobbers the user's local edits.
 */
object ExtensionInstaller {

    private const val STAMP = ".pi-ide-bundle-version"
    private const val RESOURCE_ROOT = "/bundled-extension"

    /** `(PI_CODING_AGENT_DIR ?: ~/.pi/agent)/extensions/pi-ide`. */
    fun targetDir(home: File, env: Map<String, String>): File {
        val agent = env["PI_CODING_AGENT_DIR"]?.takeIf { it.isNotBlank() }?.let { File(it) }
            ?: File(home, ".pi/agent")
        return File(agent, "extensions/pi-ide")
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

    fun installOrUpdate(target: File, bundled: BundledExtension): InstallOutcome {
        val bundledHash = contentHash(bundled.files)
        val stampFile = File(target, STAMP)
        val stamp = if (stampFile.exists()) stampFile.readText().trim() else null
        if (stamp == null) {
            write(target, bundled, bundledHash)
            return InstallOutcome.INSTALLED
        }
        if (stamp == bundledHash) return InstallOutcome.UP_TO_DATE
        val installed = bundled.files.keys.associateWith { rel ->
            val f = File(target, rel)
            if (f.exists()) f.readBytes() else ByteArray(0)
        }
        if (contentHash(installed) != stamp) return InstallOutcome.SKIPPED_LOCAL_EDITS
        write(target, bundled, bundledHash)
        return InstallOutcome.UPDATED
    }

    private fun write(target: File, bundled: BundledExtension, hash: String) {
        for ((rel, bytes) in bundled.files) {
            val f = File(target, rel)
            f.parentFile?.mkdirs()
            f.writeBytes(bytes)
        }
        File(target, STAMP).writeText(hash)
    }

    /** Read the bundled extension from plugin classpath resources (manifest-driven). */
    fun fromClasspath(): BundledExtension? {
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
}
