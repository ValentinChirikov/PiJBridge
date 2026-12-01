package dev.pi.idebridge.settings

import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.components.PersistentStateComponent
import com.intellij.openapi.components.Service
import com.intellij.openapi.components.State
import com.intellij.openapi.components.Storage

@Service(Service.Level.APP)
@State(name = "PiBridgeSettings", storages = [Storage("pi-ide-bridge.xml")])
class BridgeSettings : PersistentStateComponent<BridgeSettings.State> {

    data class State(
        var piCommand: String = "pi",
        var diffReviewMode: String = "intercept",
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
    }
}