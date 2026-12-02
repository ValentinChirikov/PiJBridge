package dev.pi.idebridge.settings

import com.intellij.openapi.options.SearchableConfigurable
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.fileEditor.FileEditorManager
import com.intellij.openapi.project.ProjectManager
import com.intellij.openapi.ui.DialogPanel
import com.intellij.openapi.ui.Messages
import com.intellij.testFramework.LightVirtualFile
import com.intellij.ui.JBColor
import com.intellij.ui.dsl.builder.bindItem
import com.intellij.ui.dsl.builder.bindSelected
import com.intellij.ui.dsl.builder.bindText
import com.intellij.ui.dsl.builder.panel
import dev.pi.idebridge.bridge.BridgeService
import dev.pi.idebridge.bridge.ExtensionInstaller
import dev.pi.idebridge.bridge.PermissionSystem
import dev.pi.idebridge.bridge.tools.SelectionTool
import org.jetbrains.plugins.terminal.TerminalToolWindowManager
import java.awt.Color
import java.io.File
import javax.swing.JComponent
import javax.swing.JLabel

/** Settings › Tools › PiJBridge. Exposes all State fields; pushes settings_changed on apply. */
class BridgeSettingsConfigurable : SearchableConfigurable {

    private var panel: DialogPanel? = null
    private var extensionLabel: JLabel? = null
    private var permissionLabel: JLabel? = null

    override fun getId(): String = "dev.pi.idebridge.settings"
    override fun getDisplayName(): String = "PiJBridge"

    override fun createComponent(): JComponent {
        val state = BridgeSettings.getInstance().state
        val p = panel {
            row("pi command:") {
                textField().bindText(state::piCommand)
                    .comment("Command used to launch pi in the terminal (e.g. 'pi' or an absolute path).")
            }
            group("Diff review") {
                row("Mode:") {
                    comboBox(listOf("intercept", "tool-only", "off"))
                        .bindItem(object : com.intellij.ui.dsl.builder.MutableProperty<String?> {
                            override fun get(): String = state.diffReviewMode
                            override fun set(value: String?) { state.diffReviewMode = value ?: "intercept" }
                        })
                        .comment("intercept: route pi edit/write through the IDE diff. tool-only: openDiff tool only. off: disabled.")
                }
                row {
                    checkBox("Skip IDE diff when pi-permission-system auto-approve is detected")
                        .bindSelected(state::skipDiffForAutoApprove)
                        .comment(
                            "Bypass the diff only while this session is actively auto-approved " +
                            "(--auto-approve flag or runtime auto-approve decisions). An installed auto-approve " +
                            "build alone keeps IDE review in ask mode. Only applies in intercept mode."
                        )
                }
                row("Permission system:") {
                    permissionLabel = label("").component
                    button("Install / update in terminal") { installPermissionSystem() }
                        .comment(
                            "pi-permission-system adjudicates pi tool permissions (auto-approve). " +
                            "Runs '${BridgeSettings.getInstance().state.piCommand} install ${PermissionSystem.INSTALL_ARG}' " +
                            "in a new terminal tab. Status refreshes when this panel is reopened."
                        )
                }
                row {
                    comment(
                        "Suggested packages are third-party projects: the author of PiJBridge is in no way " +
                        "affiliated with, related to, or endorsed by their authors (including @gotgenes/pi-permission-system). " +
                        "Suggestions are for convenience only — review any package before installing."
                    )
                }
            }
            row { checkBox("Share selection context").bindSelected(state::shareSelection) }
            row { checkBox("Share diagnostics").bindSelected(state::shareDiagnostics) }
            row { checkBox("Bind bridge server to all interfaces (0.0.0.0)").bindSelected(state::bindAllInterfaces) }
            row { checkBox("Hide toolbar button").bindSelected(state::hideToolbarButton) }
            row { checkBox("Auto-install/update the pi extension").bindSelected(state::autoInstallExtension)
                .comment("On project startup, check the bundled PiJBridge extension and ask before installing/updating.") }
            row("pi extension:") {
                extensionLabel = label("").component
                button("Update pi extension") { updateExtension() }
            }
            row("Changelog:") {
                button("View changelog") { showChangelog() }
            }
            group("Known IDE issue: terminal flicker") {
                row {
                    text(
                        "On the IDE's new (Reworked) terminal engine, pi's cursor block and path underlines may blink " +
                        "while pi is working (IDE rendering issue, not this plugin). " +
                        "Cursor: in pi disable Show hardware cursor (/settings, or \"showHardwareCursor\": false " +
                        "in ~/.pi/agent/settings.json). " +
                        "Blinking path links: Registry > terminal.generic.hyperlinks = false, " +
                        "or switch Settings > Tools > Terminal to the Classic engine."
                    ).component.foreground = JBColor(Color(0xB8860B), Color(0xD9A62E))
                }
            }
        }
        panel = p
        refreshExtensionRow()
        refreshPermissionRow()
        return p
    }

    private fun refreshPermissionRow() {
        val lbl = permissionLabel ?: return
        val green = JBColor(Color(0x2E7D32), Color(0x59A869))
        val amber = JBColor(Color(0xB8860B), Color(0xD9A62E))
        val v = PermissionSystem.installedVersion()
        if (v == null) {
            lbl.text = "not installed"
            lbl.foreground = amber
        } else {
            lbl.text = "installed $v"
            lbl.foreground = green
        }
    }

    private fun installPermissionSystem() {
        val cmd = "${BridgeSettings.getInstance().state.piCommand} install ${PermissionSystem.INSTALL_ARG}"
        val project = ProjectManager.getInstance().openProjects.firstOrNull { !it.isDisposed }
        if (project == null) {
            Messages.showInfoMessage("No project open. Run in a terminal:\n$cmd", "PiJBridge")
            return
        }
        ApplicationManager.getApplication().invokeLater {
            val basePath = project.basePath ?: return@invokeLater
            val manager = TerminalToolWindowManager.getInstance(project)
            val widget = manager.createShellWidget(basePath, "pi install", true, true)
            widget.sendCommandToExecute(cmd)
            manager.toolWindow.activate(null)
        }
    }

    private fun refreshExtensionRow() {
        val lbl = extensionLabel ?: return
        val bundled = ExtensionInstaller.fromClasspath()
        if (bundled == null) { lbl.text = "bundle unavailable"; lbl.foreground = JBColor.RED; return }
        reportMigration(ExtensionInstaller.migrateLegacyInstall(File(System.getProperty("user.home")), System.getenv()))
        val target = ExtensionInstaller.targetDir(File(System.getProperty("user.home")), System.getenv())
        val st = ExtensionInstaller.status(target, bundled)
        val green = JBColor(Color(0x2E7D32), Color(0x59A869))
        val amber = JBColor(Color(0xB8860B), Color(0xD9A62E))
        lbl.foreground = if (st.upToDate) green else amber
        lbl.text = when {
            !st.installed -> "not installed (plugin bundles ${st.bundledVersion})"
            st.unmanaged -> "unmanaged installation (plugin bundles ${st.bundledVersion})"
            st.upToDate -> "${st.installedVersion} — up to date"
            st.incomplete -> "${st.installedVersion} — incomplete installation, update available"
            st.hasLocalEdits -> "${st.installedVersion} — local edits, update available"
            else -> "${st.installedVersion} — update available (${st.bundledVersion})"
        }
    }

    private fun reportMigration(result: dev.pi.idebridge.bridge.MigrationResult) {
        when (result) {
            dev.pi.idebridge.bridge.MigrationResult.BOTH_EXIST -> Messages.showMessageDialog(
                "Both 'pi-ide' and 'pijbridge' extension dirs exist; pi may load both.\n" +
                "Review and remove or disable the legacy 'pi-ide' dir manually — it was left untouched.", "PiJBridge", Messages.getWarningIcon())
            dev.pi.idebridge.bridge.MigrationResult.RENAME_FAILED -> Messages.showMessageDialog(
                "Could not rename the legacy 'pi-ide' extension dir to 'pijbridge'. Migrate it manually.", "PiJBridge", Messages.getWarningIcon())
            else -> {}
        }
    }

    private fun showChangelog() {
        val text = Changelog.load()
        if (text == null) {
            Messages.showInfoMessage("Bundled changelog is unavailable.", "PiJBridge")
            return
        }
        val project = ProjectManager.getInstance().openProjects.firstOrNull { !it.isDisposed }
        if (project != null) {
            val file = LightVirtualFile("PiJBridge CHANGELOG.md", text)
            file.isWritable = false
            FileEditorManager.getInstance(project).openFile(file, true)
        } else {
            Messages.showInfoMessage(text, "PiJBridge — Changelog")
        }
    }

    private fun updateExtension() {
        val bundled = ExtensionInstaller.fromClasspath() ?: return
        reportMigration(ExtensionInstaller.migrateLegacyInstall(File(System.getProperty("user.home")), System.getenv()))
        val target = ExtensionInstaller.targetDir(File(System.getProperty("user.home")), System.getenv())
        val st = ExtensionInstaller.status(target, bundled)
        if (st.upToDate) {
            Messages.showInfoMessage("PiJBridge extension is up to date (${st.bundledVersion}).", "PiJBridge")
            return
        }
        if (st.unmanaged) {
            val ok = Messages.showYesNoDialog(
                "An unmanaged installation exists at ${target.path} (no version stamp).\n" +
                "Overwrite with bundled ${st.bundledVersion}? A backup is kept next to it.",
                "PiJBridge", Messages.getWarningIcon(),
            ) == Messages.YES
            if (!ok) return
            ExtensionInstaller.installOrUpdate(target, bundled, force = true)
            refreshExtensionRow()
            Messages.showInfoMessage("PiJBridge extension installed (previous files backed up). Run /reload in pi to apply.", "PiJBridge")
            return
        }
        if (st.hasLocalEdits) {
            val ok = Messages.showYesNoDialog(
                "Local edits detected in ${target.path}.\nOverwrite with bundled ${st.bundledVersion}?",
                "PiJBridge", Messages.getWarningIcon(),
            ) == Messages.YES
            if (!ok) return
            ExtensionInstaller.installOrUpdate(target, bundled, force = true)
        } else {
            ExtensionInstaller.installOrUpdate(target, bundled)
        }
        refreshExtensionRow()
        Messages.showInfoMessage("PiJBridge extension updated to ${st.bundledVersion}. Run /reload in pi to apply.", "PiJBridge")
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