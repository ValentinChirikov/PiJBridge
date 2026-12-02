package dev.etsys.pijbridge.bridge

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File

class LockFileTest {

    @TempDir
    lateinit var home: File

    @Test
    fun `token is 86 chars base64url without padding`() {
        val token = LockFile.newToken()
        assertEquals(86, token.length)
        assertTrue(token.all { it.isLetterOrDigit() || it == '-' || it == '_' }, "non-base64url char in $token")
        assertFalse('=' in token)
        assertFalse('+' in token)
        assertFalse('/' in token)
        assertTrue(LockFile.newToken() != token, "tokens must be random")
    }

    @Test
    fun `dir is home pi ide and exists`() {
        val dir = LockFile.dir(home)
        assertEquals(File(home, ".pi/ide").path, dir.path)
        assertTrue(dir.isDirectory)
    }

    @Test
    fun `create writes lock with exact field names`() {
        val info = LockInfo(
            workspaceFolders = listOf("f:/DevCloud/X"),
            pid = 1234L,
            ideName = "IntelliJ IDEA",
            runningInWindows = true,
            authToken = "tok",
        )
        val file = LockFile.create(4242, info, home)
        assertEquals(File(LockFile.dir(home), "4242.lock").path, file.path)
        val obj = Json.parseToJsonElement(file.readText()).jsonObject
        assertEquals(setOf("workspaceFolders", "pid", "ideName", "transport", "runningInWindows", "authToken"), obj.keys)
        assertEquals(JsonPrimitive("f:/DevCloud/X"), obj["workspaceFolders"]!!.jsonArray[0])
        assertEquals(1234L, obj["pid"]!!.jsonPrimitive.long)
        assertEquals(JsonPrimitive("IntelliJ IDEA"), obj["ideName"])
        assertEquals(JsonPrimitive("ws"), obj["transport"])
        assertEquals(true, obj["runningInWindows"]!!.jsonPrimitive.boolean)
        assertEquals(JsonPrimitive("tok"), obj["authToken"])
    }

    @Test
    fun `delete removes the lockfile`() {
        val info = LockInfo(listOf("f:/x"), 1L, "IDE", runningInWindows = true, authToken = "t")
        val file = LockFile.create(4243, info, home)
        assertTrue(file.exists())
        LockFile.delete(4243, home)
        assertFalse(file.exists())
        LockFile.delete(4243, home) // idempotent
    }

    @Test
    fun `findFreePort returns usable unprivileged port`() {
        val port = LockFile.findFreePort()
        assertTrue(port in 1024..65535, "port $port out of range")
    }
}
// ---- tofix #28: atomic publication + owner-only permissions ----

class LockFilePublicationTest {

    @TempDir lateinit var home: File

    private fun info(token: String) = LockInfo(listOf("f:/x"), 1L, "IDE", runningInWindows = true, authToken = token)

    @Test
    fun `create publishes complete JSON and leaves no temp files`() {
        LockFile.create(4244, info("first"), home)
        LockFile.create(4244, info("second"), home) // replace
        val dir = LockFile.dir(home)
        val names = dir.listFiles()?.map { it.name } ?: emptyList()
        assertEquals(listOf("4244.lock"), names, "no partial/temp files left behind")
        val obj = kotlinx.serialization.json.Json.parseToJsonElement(File(dir, "4244.lock").readText()).jsonObject
        assertEquals("second", obj["authToken"]!!.jsonPrimitive.content)
    }

    @Test
    fun `lockfile is owner-only on POSIX filesystems`() {
        val path = LockFile.create(4245, info("t"), home).toPath()
        org.junit.jupiter.api.Assumptions.assumeTrue(path.fileSystem.supportedFileAttributeViews().contains("posix"))
        val perms = java.nio.file.Files.getPosixFilePermissions(path)
        assertEquals(setOf(java.nio.file.attribute.PosixFilePermission.OWNER_READ, java.nio.file.attribute.PosixFilePermission.OWNER_WRITE), perms)
    }
}

class LockFileAtomicityTest {

    @TempDir lateinit var home: File

    @Test
    fun `concurrent readers never observe a partial lockfile`() {
        val info = LockInfo(listOf("f:/x"), 1L, "IDE", runningInWindows = true, authToken = "t0")
        LockFile.create(4246, info, home)
        val file = File(LockFile.dir(home), "4246.lock")
        val malformed = java.util.concurrent.atomic.AtomicInteger(0)
        val done = java.util.concurrent.atomic.AtomicBoolean(false)
        val reader = Thread {
            while (!done.get()) {
                val text = try {
                    file.readText()
                } catch (e: java.io.IOException) {
                    // Windows sharing violation while the target is being replaced: retryable, not partial data.
                    continue
                }
                try {
                    val obj = kotlinx.serialization.json.Json.parseToJsonElement(text).jsonObject
                    if (obj["authToken"] == null) malformed.incrementAndGet()
                } catch (e: Exception) {
                    malformed.incrementAndGet() // successfully read but partial/invalid JSON
                }
            }
        }
        reader.start()
        repeat(300) { i ->
            LockFile.create(4246, info.copy(authToken = "t$i"), home)
        }
        done.set(true)
        reader.join(5000)
        assertEquals(0, malformed.get(), "readers saw partial/invalid JSON during publication")
    }
}
