package dev.etsys.pijbridge.bridge

import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.net.ServerSocket
import java.security.SecureRandom
import java.util.Base64

@Serializable
data class LockInfo(
    val workspaceFolders: List<String>,
    val pid: Long,
    val ideName: String,
    val transport: String = "ws",
    val runningInWindows: Boolean,
    val authToken: String,
)

/** Discovery data source: ~/.pi/ide/&lt;port&gt;.lock. Never scanned — env names the port. */
object LockFile {

    private val json = Json { encodeDefaults = true }
    private val random = SecureRandom()

    fun dir(home: File = File(System.getProperty("user.home"))): File =
        File(home, ".pi/ide").apply { mkdirs() }

    fun findFreePort(): Int = ServerSocket(0).use { it.localPort }

    /** Publish atomically: temp file in the same dir -> owner-only perms (POSIX) -> atomic move.
     * Readers see either the old or the new complete JSON, never a partial write (tofix #28). */
    fun create(port: Int, info: LockInfo, home: File = File(System.getProperty("user.home"))): File {
        val file = File(dir(home), "$port.lock")
        val tmp = java.nio.file.Files.createTempFile(dir(home).toPath(), "$port.", ".tmp")
        try {
            java.nio.file.Files.writeString(tmp, json.encodeToString(LockInfo.serializer(), info))
            if (tmp.fileSystem.supportedFileAttributeViews().contains("posix")) {
                java.nio.file.Files.setPosixFilePermissions(tmp, setOf(
                    java.nio.file.attribute.PosixFilePermission.OWNER_READ,
                    java.nio.file.attribute.PosixFilePermission.OWNER_WRITE,
                ))
            }
            val target = file.toPath()
            var moved = false
            var lastError: Exception? = null
            var attempts = 0
            while (!moved && attempts < 50) {
                attempts++
                try {
                    java.nio.file.Files.move(tmp, target, java.nio.file.StandardCopyOption.ATOMIC_MOVE)
                    moved = true
                } catch (e: java.nio.file.AtomicMoveNotSupportedException) {
                    java.nio.file.Files.move(tmp, target, java.nio.file.StandardCopyOption.REPLACE_EXISTING)
                    moved = true
                } catch (e: java.io.IOException) {
                    // Windows: a reader holding the target open can block the move; retry briefly.
                    lastError = e
                    Thread.sleep(10)
                }
            }
            // Never degrade to a copy+delete fallback: partial visibility is the bug we're fixing.
            if (!moved) throw lastError ?: java.io.IOException("Could not publish lockfile $file")
        } finally {
            java.nio.file.Files.deleteIfExists(tmp)
        }
        return file
    }

    fun delete(port: Int, home: File = File(System.getProperty("user.home"))) {
        File(dir(home), "$port.lock").delete()
    }

    /** 64 random bytes, base64url, no padding (86 chars). */
    fun newToken(): String {
        val bytes = ByteArray(64)
        random.nextBytes(bytes)
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
    }
}