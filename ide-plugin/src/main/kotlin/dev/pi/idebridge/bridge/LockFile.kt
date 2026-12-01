package dev.pi.idebridge.bridge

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

    fun create(port: Int, info: LockInfo, home: File = File(System.getProperty("user.home"))): File {
        val file = File(dir(home), "$port.lock")
        file.writeText(json.encodeToString(LockInfo.serializer(), info))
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