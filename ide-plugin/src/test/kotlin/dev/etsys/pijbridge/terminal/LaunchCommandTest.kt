package dev.etsys.pijbridge.terminal

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/** Shell→launch-command mapping, incl. the unset-shellPath default (Windows platform default = PowerShell). */
class LaunchCommandTest {

    private val ps = "\$env:PI_IDE_PORT='59593'; \$env:PI_IDE_INTEGRATION='true'; pi"
    private val cmd = "set PI_IDE_PORT=59593&& set PI_IDE_INTEGRATION=true&& pi"
    private val sh = "PI_IDE_PORT=59593 PI_IDE_INTEGRATION=true pi"

    @Test
    fun `windows powershell path gets env-assignment syntax`() {
        assertEquals(ps, LaunchCommand.forShell("C:\\Windows\\System32\\WindowsPowerShell\\v1.0\\powershell.exe", 59593, "pi", true))
    }

    @Test
    fun `pwsh path gets env-assignment syntax`() {
        assertEquals(ps, LaunchCommand.forShell("C:\\Program Files\\PowerShell\\7\\pwsh.exe", 59593, "pi", true))
    }

    @Test
    fun `cmd path gets set-chain syntax`() {
        assertEquals(cmd, LaunchCommand.forShell("C:\\Windows\\system32\\cmd.exe", 59593, "pi", true))
    }

    @Test
    fun `posix shell path gets inline env syntax`() {
        assertEquals(sh, LaunchCommand.forShell("C:\\Program Files\\Git\\bin\\bash.exe", 59593, "pi", true))
        assertEquals(sh, LaunchCommand.forShell("/usr/bin/zsh", 59593, "pi", false))
    }

    @Test
    fun `unset shell path falls back to the OS default shell`() {
        // Regression: state.shellPath is null when the user never customized it;
        // the platform default on Windows is PowerShell, not a POSIX shell.
        assertEquals(ps, LaunchCommand.forShell(null, 59593, "pi", true))
        assertEquals(ps, LaunchCommand.forShell("", 59593, "pi", true))
        assertEquals(sh, LaunchCommand.forShell(null, 59593, "pi", false))
    }

    @Test
    fun `no port means bare command`() {
        assertEquals("pi", LaunchCommand.forShell(null, 0, "pi", true))
        assertEquals("pi", LaunchCommand.forShell(null, -1, "pi", false))
    }

    @Test
    fun `custom pi command is preserved verbatim`() {
        assertEquals(
            "\$env:PI_IDE_PORT='59593'; \$env:PI_IDE_INTEGRATION='true'; node -e \"console.log(1)\"",
            LaunchCommand.forShell(null, 59593, "node -e \"console.log(1)\"", true),
        )
    }
}
