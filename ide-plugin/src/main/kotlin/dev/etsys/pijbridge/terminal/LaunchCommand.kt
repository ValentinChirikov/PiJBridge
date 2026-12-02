package dev.etsys.pijbridge.terminal

/**
 * Shell-appropriate env-prefixed pi launch command (terminal-spike belt-and-braces fallback).
 * An unset/empty shellPath means the user never customized the shell: the platform default
 * applies — PowerShell on Windows, a POSIX shell elsewhere. (TerminalLocalOptionsImpl returns
 * the raw state value with no default resolution, so null must not be treated as POSIX.)
 */
object LaunchCommand {
    fun forShell(shellPath: String?, port: Int, piCommand: String, isWindows: Boolean): String {
        if (port <= 0) return piCommand
        val shell = shellPath?.lowercase() ?: ""
        val powershell = "pwsh" in shell || "powershell" in shell || (shell.isEmpty() && isWindows)
        return when {
            powershell ->
                "\$env:PI_IDE_PORT='$port'; \$env:PI_IDE_INTEGRATION='true'; $piCommand"
            "cmd.exe" in shell || shell == "cmd" ->
                "set PI_IDE_PORT=$port&& set PI_IDE_INTEGRATION=true&& $piCommand"
            else ->
                "PI_IDE_PORT=$port PI_IDE_INTEGRATION=true $piCommand"
        }
    }
}
