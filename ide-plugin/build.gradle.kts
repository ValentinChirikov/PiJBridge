import java.io.File
import org.jetbrains.intellij.platform.gradle.IntelliJPlatformType
import org.jetbrains.intellij.platform.gradle.TestFrameworkType

plugins {
    java
    id("org.jetbrains.kotlin.jvm") version "2.0.21"
    id("org.jetbrains.kotlin.plugin.serialization") version "2.0.21"
    id("org.jetbrains.intellij.platform") version "2.5.0"
}

group = "dev.pi.idebridge"
version = "0.2.3"

base {
    archivesName = "PiJBridge"
}

kotlin {
    jvmToolchain(21)
}

repositories {
    mavenCentral()
    intellijPlatform {
        defaultRepositories()
    }
}

// The IntelliJ platform provides its own (patched) kotlinx-coroutines. Bundling the
// plain Maven coroutines that Ktor pulls in causes a classloader conflict at runtime
// (ServiceConfigurationError: CoroutineExceptionHandlerImpl not a subtype). Use the
// platform's coroutines instead — they are on the compile/test classpath via the IDE.
// Exclude coroutines from the RUNTIME classpath only (what gets packaged into the
// plugin lib). Compile and test classpaths keep it; at runtime the IDE provides its own.
configurations.matching { it.name == "runtimeClasspath" }.configureEach {
    exclude(group = "org.jetbrains.kotlinx", module = "kotlinx-coroutines-core")
    exclude(group = "org.jetbrains.kotlinx", module = "kotlinx-coroutines-core-jvm")
}

dependencies {
    intellijPlatform {
        create(IntelliJPlatformType.IntellijIdeaCommunity, "2024.2.5")
        bundledPlugin("org.jetbrains.plugins.terminal")
        testFramework(TestFrameworkType.Platform)
        pluginVerifier()
    }

    implementation("io.ktor:ktor-server-cio:3.0.2")
    implementation("io.ktor:ktor-server-websockets:3.0.2")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.8.1")

    testImplementation("org.junit.jupiter:junit-jupiter:5.11.3")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
    testImplementation("io.ktor:ktor-client-cio:3.0.2")
    testImplementation("io.ktor:ktor-client-websockets:3.0.2")
}

intellijPlatform {
    pluginConfiguration {
        id = "dev.pi.idebridge"
        name = "PiJBridge"
        version = project.version.toString()
        // Keep in sync with the latest section of ../CHANGELOG.md (bundled below).
        changeNotes.set(
            """
            <b>0.2.3</b> &mdash; reliability release:
            <ul>
              <li>Every pi edit/write is reviewed: relative, @-prefixed, ~, Git-Bash-style and
                  fuzzy-matched edits (smart quotes, dashes, whitespace) all open the IDE diff.</li>
              <li>Multi-edit previews match pi's native semantics; consecutive same-file edits
                  review against the latest approved content.</li>
              <li>Auto-approve bypass applies only while the session is actively auto-approved;
                  ask mode always keeps IDE review.</li>
              <li>Installer protects manual/unmanaged installs (backup before overwrite), verifies
                  installed files, handles bundle file-set changes, and updates are locked and
                  rollback-safe; legacy migration conflicts are surfaced.</li>
              <li>Cancellation-safe diff lifecycle, per-client request scoping, request timeouts,
                  and proper JSON-RPC errors for invalid frames.</li>
              <li>Honest tool results: diagnostics flag incomplete analysis, reformat timeouts error,
                  open_files reports opened/failed paths.</li>
              <li>Settings no longer freeze during extension checks; the bind-all toggle rebinds
                  without disconnecting running pi sessions.</li>
              <li>Fixed an IDE error about synchronous refresh under a read lock.</li>
            </ul>
            Full history: CHANGELOG.md (View changelog in Settings &rsaquo; Tools &rsaquo; PiJBridge).
            """.trimIndent()
        )
        ideaVersion {
            sinceBuild = "242"
            untilBuild = provider { null }
        }
    }
    pluginVerification {
        ides {
            // Verify against the since-build floor; add the local IDE when configured.
            ide(IntelliJPlatformType.IntellijIdeaCommunity, "2024.2.5")
            val idePath = providers.gradleProperty("pijbridge.idePath")
                .orElse(providers.environmentVariable("PIJBRIDGE_IDE_PATH"))
            if (idePath.isPresent) local(File(idePath.get()))
        }
    }
}

intellijPlatformTesting {
    runIde {
        register("runLocalIde") {
            // Machine-specific path lives outside the repo (tofix #27): set pijbridge.idePath in
            // an ignored gradle.properties (or ~/.gradle/gradle.properties), or PIJBRIDGE_IDE_PATH.
            val idePath = providers.gradleProperty("pijbridge.idePath")
                .orElse(providers.environmentVariable("PIJBRIDGE_IDE_PATH"))
            localPath.set(project.layout.dir(idePath.map { File(it) }))
        }
    }
}

tasks {
    // Workaround: plugin 2.5.0 resolves an empty coroutines-debug agent jar for the
    // local 2025.3 IDE (build 253) -> ClassNotFoundException: AgentPremain at premain.
    // Drop the -javaagent entirely; it is only a coroutine-debugging aid.
    withType<org.jetbrains.intellij.platform.gradle.tasks.RunIdeTask>().configureEach {
        if (name == "runLocalIde") {
            doFirst {
                val idePath = providers.gradleProperty("pijbridge.idePath")
                    .orElse(providers.environmentVariable("PIJBRIDGE_IDE_PATH"))
                if (!idePath.isPresent) {
                    throw GradleException(
                        "runLocalIde needs a local IDE path: set -Ppijbridge.idePath=<dir> " +
                        "(or pijbridge.idePath in ~/.gradle/gradle.properties, or the PIJBRIDGE_IDE_PATH env var)."
                    )
                }
            }
        }
        coroutinesJavaAgentFile.set(null as java.io.File?)
        coroutinesJavaAgentFile.convention(null as org.gradle.api.file.RegularFile?)
    }
    // Bundle the zero-dep pi extension (single source of truth: ../pi-extension) into
    // plugin resources so the plugin can auto-install/update it on startup.
    val bundleExtension by registering(Copy::class) {
        from(project.file("../pi-extension"))
        include("src/**", "package.json")
        into(layout.buildDirectory.dir("bundled-extension"))
        doLast {
            val dir = layout.buildDirectory.dir("bundled-extension").get().asFile
            val rels = dir.walkTopDown().filter { it.isFile }
                .map { it.relativeTo(dir).invariantSeparatorsPath }.sorted()
            File(dir, "manifest.txt").writeText(rels.joinToString("\n"))
        }
    }
    processResources {
        from(bundleExtension) { into("bundled-extension") }
        // Bundle the repo changelog so the settings panel can show it offline.
        from(project.file("../CHANGELOG.md"))
    }
    test {
        useJUnitPlatform()
        testLogging {
            events("passed", "failed", "skipped")
            showStandardStreams = false
        }
        // The IntelliJ platform bundles an older Ktor (lib-client.jar) that otherwise
        // shadows our Ktor 3.0.2 on the test classpath (NoSuchMethodError in ByteChannel).
        // Prepend our resolved Ktor jars so the version we compile against wins at runtime.
        doFirst {
            val ktorJars = configurations.testRuntimeClasspath.get()
                .filter { it.name.startsWith("ktor-") }
            classpath = project.files(ktorJars) + classpath
        }
    }
}