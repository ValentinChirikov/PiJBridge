package dev.etsys.pijbridge.bridge.tools

/**
 * Restarts the code analyzer across platform versions without hard references to
 * deprecated members:
 * - 2025.x+: `restart(PsiFile, reason)` (the no-reason overloads are deprecated there)
 * - 2024.2–2025.1: `restart(PsiFile)` (not deprecated there; no reason-arg overload exists)
 *
 * Resolved reflectively because the Marketplace verifier scans bytecode references,
 * not reachability, and the two API surfaces have no common non-deprecated method.
 */
object DaemonRestartCompat {

    fun restart(daemon: Any, psiFile: Any) {
        val methods = daemon.javaClass.methods.filter { it.name == "restart" }
        methods.firstOrNull { it.parameterCount == 2 }?.let {
            it.invoke(daemon, psiFile, "PiJBridge diagnostics refresh")
            return
        }
        methods.firstOrNull { it.parameterCount == 1 && it.parameterTypes[0].isInstance(psiFile) }
            ?.invoke(daemon, psiFile)
    }
}
