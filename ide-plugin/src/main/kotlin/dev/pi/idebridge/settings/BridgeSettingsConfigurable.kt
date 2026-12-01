package dev.pi.idebridge.settings

import com.intellij.openapi.options.SearchableConfigurable
import com.intellij.openapi.project.ProjectManager
import com.intellij.openapi.ui.DialogPanel
import com.intellij.ui.dsl.builder.bindItem
import com.intellij.ui.dsl.builder.bindSelected
import com.intellij.ui.dsl.builder.bindText
import com.intellij.ui.dsl.builder.panel
import dev.pi.idebridge.bridge.BridgeService
import dev.pi.idebridge.bridge.tools.SelectionTool
import javax.swing.JComponent

/** Settings › Tools › Pi IDE Bridge. Exposes all State fields; pushes settings_changed on apply. */
class BridgeSettingsConfigurable : SearchableConfigurable {

    private var panel: DialogPanel? = null

    override fun getId(): String = "dev.pi.idebridge.settings"
    override fun getDisplayName(): String = "Pi IDE Bridge"

    override fun createComponent(): JComponent {
        val state = BridgeSettings.getInstance().state
        val p = panel {
            row("pi command:") {
                textField().bindText(state::piCommand)
                    .comment("Command used to launch pi in the terminal (e.g. 'pi' or an absolute path).")
            }
            row("Diff review mode:") {
                comboBox(listOf("intercept", "tool-only", "off"))
                    .bindItem(object : com.intellij.ui.dsl.builder.MutableProperty<String?> {
                        override fun get(): String = state.diffReviewMode
                        override fun set(value: String?) { state.diffReviewMode = value ?: "intercept" }
                    })
                    .comment("intercept: route pi edit/write through the IDE diff. tool-only: openDiff tool only. off: disabled.")
            }
            row { checkBox("Share selection context").bindSelected(state::shareSelection) }
            row { checkBox("Share diagnostics").bindSelected(state::shareDiagnostics) }
            row { checkBox("Bind bridge server to all interfaces (0.0.0.0)").bindSelected(state::bindAllInterfaces) }
            row { checkBox("Hide toolbar button").bindSelected(state::hideToolbarButton) }
            row { checkBox("Auto-install/update the pi extension").bindSelected(state::autoInstallExtension)
                .comment("On project startup, install/update the bundled pi-ide extension into pi's extensions dir.") }
        }
        panel = p
        return p
    }

    override fun isModified(): Boolean = panel?.isModified() ?: false

    override fun apply() {
        panel?.apply()
        val payload = SelectionTool.settingsPayload()
        for (project in ProjectManager.getInstance().openProjects) {
            if (!project.isDisposed) {
                BridgeService.getInstance(project).broadcast("settings_changed", payload)
            }
        }
    }

    override fun reset() {
        panel?.reset()
    }

    override fun disposeUIResources() {
        panel = null
    }
}