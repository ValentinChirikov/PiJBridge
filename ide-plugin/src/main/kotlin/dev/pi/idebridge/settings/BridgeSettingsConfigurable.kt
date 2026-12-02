package dev.pi.idebridge.settings

import com.intellij.openapi.options.SearchableConfigurable
import com.intellij.openapi.project.ProjectManager
import com.intellij.openapi.ui.DialogPanel
import com.intellij.openapi.ui.Messages
import com.intellij.ui.JBColor
import com.intellij.ui.dsl.builder.bindItem
import com.intellij.ui.dsl.builder.bindSelected
import com.intellij.ui.dsl.builder.bindText
import com.intellij.ui.dsl.builder.panel
import dev.pi.idebridge.bridge.BridgeService
import dev.pi.idebridge.bridge.ExtensionInstaller
import dev.pi.idebridge.bridge.tools.SelectionTool
import java.awt.Color
import java.io.File
import javax.swing.JComponent
import javax.swing.JLabel

/** Settings › Tools › Pi IDE Bridge. Exposes all State fields; pushes settings_changed on apply. */
class BridgeSettingsConfigurable : SearchableConfigurable {

    private var panel: DialogPanel? = null
    private var extensionLabel: JLabel? = null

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
                .comment("On project startup, check the bundled pi-ide extension and ask before installing/updating.") }
            row("pi extension:") {
                extensionLabel = label("").component
                button("Update pi extension") { updateExtension() }
            }
        }
        panel = p
        refreshExtensionRow()
        return p
    }

    private fun refreshExtensionRow() {
        val lbl = extensionLabel ?: return
        val bundled = ExtensionInstaller.fromClasspath()
        if (bundled == null) { lbl.text = "bundle unavailable"; lbl.foreground = JBColor.RED; return }
        val target = ExtensionInstaller.targetDir(File(System.getProperty("user.home")), System.getenv())
        val st = ExtensionInstaller.status(target, bundled)
        val green = JBColor(Color(0x2E7D32), Color(0x59A869))
        val amber = JBColor(Color(0xB8860B), Color(0xD9A62E))
        lbl.foreground = if (st.upToDate) green else amber
        lbl.text = when {
            !st.installed -> "not installed (plugin bundles ${st.bundledVersion})"
            st.upToDate -> "${st.installedVersion} — up to date"
            st.hasLocalEdits -> "${st.installedVersion} — local edits, update available"
            else -> "${st.installedVersion} — update available (${st.bundledVersion})"
        }
    }

    private fun updateExtension() {
        val bundled = ExtensionInstaller.fromClasspath() ?: return
        val target = ExtensionInstaller.targetDir(File(System.getProperty("user.home")), System.getenv())
        val st = ExtensionInstaller.status(target, bundled)
        if (st.upToDate) {
            Messages.showInfoMessage("pi-ide extension is up to date (${st.bundledVersion}).", "Pi IDE Bridge")
            return
        }
        if (st.hasLocalEdits) {
            val ok = Messages.showYesNoDialog(
                "Local edits detected in ${target.path}.\nOverwrite with bundled ${st.bundledVersion}?",
                "Pi IDE Bridge", Messages.getWarningIcon(),
            ) == Messages.YES
            if (!ok) return
            ExtensionInstaller.installOrUpdate(target, bundled, force = true)
        } else {
            ExtensionInstaller.installOrUpdate(target, bundled)
        }
        refreshExtensionRow()
        Messages.showInfoMessage("pi-ide extension updated to ${st.bundledVersion}. Run /reload in pi to apply.", "Pi IDE Bridge")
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