package dev.etsys.pijbridge.startup

import dev.etsys.pijbridge.bridge.ExtensionStatus

/**
 * Non-blocking startup notification spec. Marketplace's install-plugin-test times out on
 * modal dialogs, so startup must never ask via Messages.showYesNoDialog — the user confirms
 * through a notification action (or Settings) instead.
 */
data class InstallPrompt(
    val title: String,
    val body: String,
    val warning: Boolean,
    val action: Action,
) {
    enum class Action { INSTALL, UPDATE, OPEN_SETTINGS }
}

/** Maps an installer status to the notification to show; null = stay silent. */
fun installPromptFor(st: ExtensionStatus, targetPath: String): InstallPrompt? = when {
    st.upToDate -> null
    st.unmanaged -> InstallPrompt(
        "PiJBridge: unmanaged extension installation",
        "An unmanaged PiJBridge installation exists at $targetPath (no version stamp). " +
            "Review it in Settings › Tools › PiJBridge to install the bundled ${st.bundledVersion}; " +
            "a backup is kept before any overwrite.",
        warning = true, action = InstallPrompt.Action.OPEN_SETTINGS)
    st.hasLocalEdits -> InstallPrompt(
        "PiJBridge extension has local edits",
        "Bundled update skipped to preserve your changes in $targetPath. " +
            "Update from Settings › Tools › PiJBridge.",
        warning = false, action = InstallPrompt.Action.OPEN_SETTINGS)
    !st.installed -> InstallPrompt(
        "PiJBridge extension",
        "Install the PiJBridge extension (${st.bundledVersion}) into pi's extensions dir?\n$targetPath",
        warning = false, action = InstallPrompt.Action.INSTALL)
    else -> InstallPrompt(
        "PiJBridge extension update",
        "Update the PiJBridge extension ${st.installedVersion} → ${st.bundledVersion}?\n$targetPath",
        warning = false, action = InstallPrompt.Action.UPDATE)
}
