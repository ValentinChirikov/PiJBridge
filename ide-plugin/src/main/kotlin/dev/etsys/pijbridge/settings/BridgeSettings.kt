package dev.etsys.pijbridge.settings

import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.application.PathManager
import com.intellij.openapi.components.PersistentStateComponent
import com.intellij.openapi.components.Service
import com.intellij.openapi.components.State
import com.intellij.openapi.components.Storage
import java.io.File

@Service(Service.Level.APP)
@State(name = "PiBridgeSettings", storages = [Storage("PiJBridge.xml")])
class BridgeSettings : PersistentStateComponent<BridgeSettings.State> {

    init {
        // One-time carry-over of pre-rename settings (pi-ide-bridge.xml) so upgrades keep state.
        migrateLegacyStorage(File(PathManager.getConfigPath(), "options"))
    }

    data class State(
        var piCommand: String = "pi",
        var diffReviewMode: String = "intercept",
        var skipDiffForAutoApprove: Boolean = true,
        var shareSelection: Boolean = true,
        var shareDiagnostics: Boolean = true,
        var bindAllInterfaces: Boolean = false,
        var hideToolbarButton: Boolean = false,
        var autoInstallExtension: Boolean = true,
    )

    private var state = State()

    override fun getState(): State = state

    override fun loadState(state: State) {
        this.state = state
    }

    companion object {
        fun getInstance(): BridgeSettings =
            ApplicationManager.getApplication().getService(BridgeSettings::class.java)

        /** Copy legacy pi-ide-bridge.xml to PiJBridge.xml when the new file is absent.
         *  Returns true when a migration happened. Leaves the legacy file untouched. */
        fun migrateLegacyStorage(optionsDir: File): Boolean {
            val legacy = File(optionsDir, "pi-ide-bridge.xml")
            val current = File(optionsDir, "PiJBridge.xml")
            if (!legacy.isFile || current.exists()) return false
            legacy.copyTo(current)
            return true
        }
    }
}