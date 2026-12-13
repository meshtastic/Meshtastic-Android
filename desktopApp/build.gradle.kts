/*
 * Copyright (c) 2026 Meshtastic LLC
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with this program.  If not, see <https://www.gnu.org/licenses/>.
 */

import dev.detekt.gradle.Detekt
import org.gradle.api.file.FileSystemOperations
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.Optional
import org.gradle.process.CommandLineArgumentProvider
import org.gradle.process.ExecOperations
import org.jetbrains.compose.desktop.application.dsl.TargetFormat
import org.jetbrains.compose.desktop.application.tasks.AbstractJPackageTask
import org.jetbrains.compose.desktop.application.tasks.AbstractProguardTask
import org.jetbrains.compose.desktop.tasks.AbstractJarsFlattenTask
import org.jetbrains.kotlin.gradle.dsl.JvmDefaultMode
import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import org.meshtastic.buildlogic.configureGraphTasks
import org.meshtastic.buildlogic.kotlinWarningsAsErrors
import org.meshtastic.buildlogic.maplibreDesktopRuntime
import org.meshtastic.buildlogic.resolveVersionInfo
import java.io.File
import java.nio.file.FileSystems
import java.nio.file.Files
import javax.inject.Inject

plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.compose.compiler)
    alias(libs.plugins.compose.multiplatform)
    // Adds `:desktopApp:hotRun` — the app relaunched with live recomposition on source edits.
    // Needs the JetBrains Runtime for enhanced class redefinition, which the jvmToolchain block
    // below already pins (vendor JETBRAINS; foojay lists no JBR 25, so CI installs it with setup-java).
    // Version-less because the Compose Multiplatform plugin already carries hot-reload on the
    // build classpath; requesting a version fails resolution ("already on the classpath with an
    // unknown version"), the same reason Mokkery is applied bare below.
    id("org.jetbrains.compose.hot-reload")
    alias(libs.plugins.meshtastic.detekt)
    alias(libs.plugins.meshtastic.spotless)
    alias(libs.plugins.meshtastic.metro)
    alias(libs.plugins.meshtastic.kover)
    alias(libs.plugins.meshtastic.aboutlibraries)
    // Version-less because Mokkery is embedded in the convention-plugin classpath.
    id("dev.mokkery")
}

configureGraphTasks()

// ── Version resolution (shared with app/build.gradle.kts via build-logic) ────
val versionInfo = resolveVersionInfo()
val resolvedIsDebug: Boolean = providers.gradleProperty("desktop.release").map { !it.toBoolean() }.getOrElse(true)

// ── Generate DesktopBuildConfig ──────────────────────────────────────────────
// Mirrors AGP's BuildConfig for Android so the desktop runtime has access to the
// same version metadata without hardcoding.
// Uses an abstract task with typed properties so the configuration cache can
// serialise it without capturing build-script object references.
@CacheableTask
abstract class GenerateBuildConfigTask : DefaultTask() {
    @get:Input abstract val content: Property<String>

    @get:OutputDirectory abstract val outputDir: DirectoryProperty

    @TaskAction
    fun generate() {
        val dir = outputDir.get().asFile
        dir.mkdirs()
        dir.resolve("DesktopBuildConfig.kt").writeText(content.get())
    }
}

val buildConfigOutputDir = layout.buildDirectory.dir("generated/buildconfig")

val generateBuildConfig =
    tasks.register<GenerateBuildConfigTask>("generateDesktopBuildConfig") {
        group = "build"
        description = "Generate Meshtastic Desktop build configuration."
        content.set(
            """
            |package org.meshtastic.desktop
            |
            |/**
            | * Auto-generated build configuration for Meshtastic Desktop.
            | * Do not edit — values are derived from config.properties and git at build time.
            | */
            |object DesktopBuildConfig {
            |    const val VERSION_CODE: Int = ${versionInfo.versionCode}
            |    const val VERSION_NAME: String = "${versionInfo.versionName}"
            |    const val IS_DEBUG: Boolean = $resolvedIsDebug
            |    const val APPLICATION_ID: String = "org.meshtastic.MeshtasticDesktop"
            |    const val MIN_FW_VERSION: String = "${versionInfo.minFwVersion}"
            |    const val ABS_MIN_FW_VERSION: String = "${versionInfo.absMinFwVersion}"
            |}
            """
                .trimMargin(),
        )
        outputDir.set(buildConfigOutputDir.map { it.dir("org/meshtastic/desktop") })
    }

sourceSets.main { kotlin.srcDir(generateBuildConfig.map { buildConfigOutputDir }) }

// ── ProGuard configuration ───────────────────────────────────────────────────
// compose-jb's standalone ProGuard task does NOT auto-include
// `META-INF/proguard/*.pro` consumer rules from dependency jars (only R8 on
// Android does). We therefore inline every keep rule we need into the two
// static .pro files referenced below.

kotlin {
    jvmToolchain {
        languageVersion.set(JavaLanguageVersion.of(25))
        vendor.set(JvmVendorSpec.JETBRAINS)
    }
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_25)
        jvmDefault.set(JvmDefaultMode.NO_COMPATIBILITY)
        allWarningsAsErrors.set(kotlinWarningsAsErrors)
    }
}

// Exclude generated Compose resource files from detekt analysis
tasks.withType<Detekt>().configureEach { exclude("**/generated/**") }

// The MCP server reads only the `meshtastic.mcp.port` system property; developer run tasks translate
// MESHTASTIC_MCP_PORT into it so a packaged app never reads the environment.
class McpPortArgumentProvider(@get:Input @get:Optional val port: String?) : CommandLineArgumentProvider {
    override fun asArguments(): Iterable<String> = listOfNotNull(port?.let { "-Dmeshtastic.mcp.port=$it" })
}

tasks.withType<JavaExec>().configureEach {
    jvmArgumentProviders.add(McpPortArgumentProvider(providers.environmentVariable("MESHTASTIC_MCP_PORT").orNull))
}

// Tests that build the app graph open its stores; keep them out of the developer's own ~/.meshtastic, and start each
// run empty. Relative to the test JVM's working dir (this module), so the path is no cache key.
tasks.withType<Test>().configureEach {
    val testData = layout.buildDirectory.dir("test-data").get().asFile
    environment("MESHTASTIC_DATA_DIR", "build/test-data")
    doFirst { testData.deleteRecursively() }
}

// Signed dependency jars (BouncyCastle) keep their META-INF signature files after ProGuard rewrites their classes or
// the uber jar merges them, and the JVM then rejects the jar. Homebrew, Flatpak and the release installers ship these.
object JarSignatures {
    private val signatureFile = Regex(""".*\.(SF|RSA|DSA|EC)""", RegexOption.IGNORE_CASE)

    fun strip(jar: File) = FileSystems.newFileSystem(jar.toPath()).use { fs ->
        val metaInf = fs.getPath("META-INF")
        if (Files.isDirectory(metaInf)) {
            Files.list(metaInf).use { entries ->
                entries.filter { signatureFile.matches(it.fileName.toString()) }.toList().forEach(Files::delete)
            }
        }
    }
}

tasks.withType<AbstractJarsFlattenTask>().configureEach { doLast { JarSignatures.strip(flattenedJar.get().asFile) } }

tasks.withType<AbstractProguardTask>().configureEach {
    doLast { destinationDir.get().asFile.listFiles { f -> f.extension == "jar" }?.forEach(JarSignatures::strip) }
}

compose.desktop {
    application {
        mainClass = "org.meshtastic.desktop.MainKt"

        // CMP resolves javaHome from the JVM running Gradle, not the Kotlin toolchain. On CI
        // that's Temurin 25, which ships without jmods (JEP 493): jlink still works, but the
        // ProGuard task derives -libraryjars from $javaHome/jmods and fails with ~857k
        // unresolved java.* references. Pin packaging to the JBR SDK toolchain (jmods
        // included) so ProGuard sees the platform classes and the bundled runtime is
        // deterministically JBR 25 on every machine.
        //
        // This assignment must stay EAGER here on the extension. Deferring it to lazy
        // `tasks.withType<AbstractProguardTask>().configureEach { javaHome.set(provider) }` (PR #6401)
        // does not reach `proguardReleaseJars` — the extension value still wins, ProGuard relaunches
        // under the Gradle JVM, and every Build Desktop leg goes red with the jmods-less signature.
        javaHome =
            javaToolchains
                .launcherFor {
                    languageVersion.set(JavaLanguageVersion.of(25))
                    vendor.set(JvmVendorSpec.JETBRAINS)
                }
                .get()
                .metadata
                .installationPath
                .asFile
                .absolutePath

        // No -Xmx: the JVM's default max heap is a quarter of the machine's RAM. A fixed cap above
        // physical RAM lets the heap outgrow a small board and the kernel kills the app.
        val desktopJvmArgs =
            listOf(
                // maplibre-compose's desktop renderer reaches native code through the FFM API,
                // which refuses to load without this. Omitting it fails at first map composition,
                // not at startup, so the map tab would simply be blank.
                "--enable-native-access=ALL-UNNAMED",
                // Let the macOS title bar follow the system light/dark theme (ignored on other OSes).
                "-Dapple.awt.application.appearance=system",
                "-Dapple.awt.application.name=Meshtastic Desktop",
                "-Dcom.apple.mrj.application.apple.menu.about.name=Meshtastic Desktop",
                "-Dcom.apple.bundle.identifier=org.meshtastic.MeshtasticDesktop",
            )
        jvmArgs(*desktopJvmArgs.toTypedArray())

        buildTypes.release.proguard {
            // CMP's default ProGuard (7.7.0) can't parse Java 25 class files in the JBR 25 jmods
            version.set("7.9.1")
            isEnabled.set(true)
            obfuscate.set(false) // Open-source project — obfuscation adds no value
            optimize.set(true)
            // One jar keeps the Linux jpackage launcher's data under PIPE_BUF: JDK 25/26 launchers read it from a pipe
            // with one unchecked read() and crash on a short read (JDK-8380085, fixed in JDK 27 only).
            joinOutputJars.set(true)
            configurationFiles.from(
                // Isolated Projects forbids reaching into the root project via rootProject.file().
                isolated.rootProject.projectDirectory.file("config/proguard/shared-rules.pro").asFile,
                project.file("proguard-rules.pro"),
            )
        }

        nativeDistributions {
            packageName = "Meshtastic Desktop"

            // Ensure critical JVM modules are included in the custom JRE bundled with the app.
            // jdeps might miss some of these if they are loaded via reflection or JNI.
            modules(
                "java.net.http", // Ktor Java client
                "jdk.accessibility", // Java Access Bridge for screen readers (JAWS, NVDA, VoiceOver)
                "jdk.crypto.ec", // Required for SSL/TLS HTTPS requests
                "jdk.unsupported", // sun.misc.Unsafe used by Coroutines & Okio
                "java.sql", // Sometimes required by SQLite JNI
                "java.naming", // Required by Ktor for DNS resolution
                // dbus-java's SASL EXTERNAL handshake resolves the caller's uid through
                // com.sun.security.auth.module.UnixSystem on every connect (SASL.java: `new
                // UnixSystem().getUid()`), and that class lives here. Without it the jlink image has no
                // such class, the handshake throws, and the Linux tray silently never appears in a
                // packaged build while working fine in dev. Found in review of #7569 by @jamesarich.
                "jdk.security.auth", // dbus-java SASL uid lookup for the Linux tray
            )

            // Default JVM arguments for the packaged application
            jvmArgs(*desktopJvmArgs.toTypedArray())

            // App Icon & OS Specific Configurations
            macOS {
                iconFile.set(project.file("src/main/resources/icon.icns"))
                minimumSystemVersion = "12.0"
                bundleID = "org.meshtastic.MeshtasticDesktop"
                appCategory = "public.app-category.utilities"
                entitlementsFile.set(project.file("entitlements.plist"))
                infoPlist {
                    extraKeysRawXml =
                        """
                        <key>NSBluetoothAlwaysUsageDescription</key>
                        <string>Meshtastic uses Bluetooth to communicate with your Meshtastic radio device.</string>
                        <key>NSLocalNetworkUsageDescription</key>
                        <string>Meshtastic uses your local network to discover Meshtastic devices connected via WiFi.</string>
                        <key>NSUserNotificationAlertStyle</key>
                        <string>alert</string>
                        <key>CFBundleURLTypes</key>
                        <array>
                          <dict>
                            <key>CFBundleURLName</key>
                            <string>Meshtastic deep link</string>
                            <key>CFBundleURLSchemes</key>
                            <array>
                              <string>meshtastic</string>
                            </array>
                          </dict>
                        </array>
                        """
                            .trimIndent()
                }
                // macOS code signing and notarization.
                // Required CI secrets:
                //   APPLE_SIGNING_IDENTITY      – e.g. "Developer ID Application: Meshtastic LLC (TEAMID)"
                //   APPLE_ID                    – Apple ID email used for notarization
                //   APPLE_APP_SPECIFIC_PASSWORD – App-specific password from appleid.apple.com
                //   APPLE_TEAM_ID               – 10-character Apple Developer Team ID
                val signMacOs = providers.environmentVariable("SIGN_MACOS").map { it.toBoolean() }.getOrElse(false)
                if (signMacOs) {
                    signing {
                        sign.set(true)
                        identity.set(providers.environmentVariable("APPLE_SIGNING_IDENTITY"))
                    }
                    notarization {
                        appleID.set(providers.environmentVariable("APPLE_ID"))
                        password.set(providers.environmentVariable("APPLE_APP_SPECIFIC_PASSWORD"))
                        teamID.set(providers.environmentVariable("APPLE_TEAM_ID"))
                    }
                }
            }
            windows {
                iconFile.set(project.file("src/main/resources/icon.ico"))
                menuGroup = "Meshtastic"
                shortcut = true
                menu = true
                dirChooser = true
                // Stable UUID ensures MSI upgrades replace the previous installation
                // rather than installing side-by-side. NEVER change this value.
                upgradeUuid = "4974EA87-98AA-470E-B590-0BD5CF9FAE8E"
            }
            linux {
                iconFile.set(project.file("src/main/resources/icon.png"))
                menuGroup = "Network"
                debMaintainer = "developers@meshtastic.org"
                appCategory = "Network"
                rpmLicenseType = "GPL-3.0-or-later"
            }

            // Define target formats based on the current host OS to avoid configuration errors
            // (e.g., trying to configure Linux AppImage notarization on macOS).
            val currentOs = providers.systemProperty("os.name").get().lowercase()
            when {
                currentOs.contains("mac") -> targetFormats(TargetFormat.Dmg)
                currentOs.contains("win") -> targetFormats(TargetFormat.Msi, TargetFormat.Exe)
                else -> targetFormats(TargetFormat.Deb, TargetFormat.Rpm, TargetFormat.AppImage)
            }

            // Reuse the resolved version from the top of this script (mirrors app/build.gradle.kts).
            // Native installers require strict numeric semantic versions (X.Y.Z) without suffixes.
            val sanitizedVersion = Regex("^\\d+\\.\\d+\\.\\d+").find(versionInfo.versionName)?.value ?: "1.0.0"
            packageVersion = sanitizedVersion

            description = "Meshtastic Desktop Application"
            vendor = "Meshtastic LLC"
        }
    }
}

// ── .deb dependency names ────────────────────────────────────────────────────
// jpackage names each dependency by running `dpkg -S` on the build host, so a deb built on
// Ubuntu 24.04 requires `libasound2t64` and `libpng16-16t64`, which Debian 12 Bookworm and
// Raspberry Pi OS do not have — the package is uninstallable there. Stripping the suffix
// resolves on both: Bookworm ships the plain names, and the t64 packages Provide them.
//
// Rewriting the built archive is the only lever. jpackage's --linux-package-deps maps to
// `additionalDependencies` (add-only, it cannot drop a detected name), and the Compose plugin
// owns --resource-dir and clears it inside the task, so a custom control template cannot be
// injected. This runs as the deb task's own final action rather than a separate task, which
// would have to declare jpackage's output directory as its input and mutate it in place.
abstract class RewriteDebDependencyNames : Action<Task> {
    @get:Inject abstract val execOps: ExecOperations

    @get:Inject abstract val fileOps: FileSystemOperations

    // Held here, not at script scope: a task action that referenced a script property would
    // capture the build script itself and the configuration cache would reject it.
    private val dependencyLine = Regex("^(?:Depends|Pre-Depends|Recommends):.*$", RegexOption.MULTILINE)
    private val t64Suffix = Regex("(lib[a-z0-9.+-]*)t64(?=[,( ]|$)")
    private val t64Survivor = Regex("\\blib[a-z0-9.+-]*t64\\b")
    private val dependsLine = Regex("^Depends:.*$", RegexOption.MULTILINE)
    private val recommendsLine = Regex("^Recommends:.*$", RegexOption.MULTILINE)
    private val emojiFont = "fonts-noto-color-emoji"

    override fun execute(task: Task) {
        val debs = (task as AbstractJPackageTask).destinationDir.get().asFile.listFiles { f -> f.extension == "deb" }
        debs?.forEach { deb -> rewrite(task, deb) }
    }

    private fun rewrite(task: Task, deb: File) {
        val work = File.createTempFile("deb-", "").apply { delete() }
        try {
            execOps.exec { commandLine("dpkg-deb", "-R", deb.absolutePath, work.absolutePath) }
            val control = work.resolve("DEBIAN/control")
            val rewritten =
                dependencyLine.replace(control.readText()) { line ->
                    t64Suffix.replace(line.value) { it.groupValues[1] }
                }
            val survivor = dependencyLine.findAll(rewritten).firstOrNull { t64Survivor.containsMatchIn(it.value) }
            check(survivor == null) { "t64 dependency name survived the rewrite in ${deb.name}: ${survivor?.value}" }
            control.writeText(withEmojiFont(rewritten))
            execOps.exec { commandLine("dpkg-deb", "-b", "--root-owner-group", work.absolutePath, deb.absolutePath) }
            task.logger.lifecycle("Rewrote t64 dependency names and recommended $emojiFont in ${deb.name}")
        } finally {
            fileOps.delete { delete(work) }
        }
    }

    // Emoji are drawn from the system's fonts, and a minimal desktop such as Raspberry Pi OS has no
    // color emoji font, so every emoji renders as a box. Recommends, so installing without it still works.
    private fun withEmojiFont(control: String): String = when {
        emojiFont in control -> control
        recommendsLine.containsMatchIn(control) -> recommendsLine.replace(control) { "${it.value}, $emojiFont" }
        else -> dependsLine.replace(control) { "${it.value}\nRecommends: $emojiFont" }
    }
}

tasks.withType<AbstractJPackageTask>().configureEach {
    if (targetFormat == TargetFormat.Deb || targetFormat == TargetFormat.Rpm) {
        // The CMP plugin reads the same variant's app image without declaring it, which Gradle 9.9 rejects.
        dependsOn(if (name.contains("Release")) "packageReleaseAppImage" else "packageAppImage")
    }
    if (targetFormat == TargetFormat.Deb) {
        doLast(objects.newInstance<RewriteDebDependencyNames>())
    }
}

dependencies {
    implementation(libs.aboutlibraries.core)
    implementation(libs.aboutlibraries.compose.m3)

    // Coil image loading (network + SVG decoding for device hardware images)
    implementation(libs.coil)
    implementation(libs.coil.network.ktor3)
    implementation(libs.coil.svg)

    // Core KMP modules (JVM variants)
    implementation(projects.core.common)
    implementation(projects.core.di)
    implementation(projects.core.model)
    implementation(projects.core.navigation)
    implementation(libs.jetbrains.lifecycle.viewmodel.navigation3)
    implementation(projects.core.repository)
    implementation(projects.core.domain)
    implementation(projects.core.data)
    implementation(projects.core.database)
    implementation(projects.core.datastore)
    implementation(projects.core.prefs)
    implementation(projects.core.network)
    implementation(projects.core.takserver)
    implementation(projects.core.resources)
    implementation(projects.core.service)
    implementation(projects.core.ui)
    implementation(libs.meshtastic.protobufs)
    implementation(projects.core.ble)

    // Feature modules (JVM variants for real composable wiring)
    implementation(projects.appShell)
    implementation(projects.feature.settings)
    implementation(projects.feature.docs)
    implementation(projects.feature.node)
    implementation(projects.feature.messaging)
    implementation(projects.feature.connections)
    implementation(projects.feature.map)
    implementation(projects.feature.coverage)
    implementation(projects.feature.discovery)
    implementation(projects.feature.firmware)
    implementation(projects.feature.wifiProvision)
    implementation(projects.feature.intro)

    // Compose Desktop
    implementation(compose.desktop.currentOs)

    // The MapLibre map surfaces, shared with the F-Droid Android flavor.
    implementation(projects.feature.mapMaplibre)

    // Exactly one native runtime, the one matching this build host (see maplibreDesktopRuntime()).
    maplibreDesktopRuntime()
    implementation(libs.compose.multiplatform.animation)
    implementation(libs.compose.multiplatform.material3)
    implementation(libs.compose.multiplatform.runtime)
    implementation(libs.compose.multiplatform.foundation)
    implementation(libs.compose.multiplatform.resources)

    // JetBrains Material 3 Adaptive (multiplatform ListDetailPaneScaffold)
    implementation(libs.jetbrains.compose.material3.adaptive)
    implementation(libs.jetbrains.compose.material3.adaptive.layout)
    implementation(libs.jetbrains.compose.material3.adaptive.navigation)

    // Navigation 3 (JetBrains fork — multiplatform)
    implementation(libs.jetbrains.navigation3.ui)
    implementation(libs.jetbrains.lifecycle.viewmodel.navigation3)
    implementation(libs.jetbrains.lifecycle.viewmodel.compose)
    implementation(libs.jetbrains.lifecycle.runtime.compose)

    // Metro DI
    implementation(libs.metrox.viewmodel.compose)

    implementation(libs.kotlinx.coroutines.core)
    implementation(libs.kotlinx.coroutines.swing)
    implementation(libs.kotlinx.serialization.core)
    implementation(libs.kermit)
    implementation(libs.okio)

    // Ktor HttpClient (Java engine for JVM/Desktop)
    implementation(libs.ktor.client.java)
    implementation(libs.ktor.client.content.negotiation)
    implementation(libs.ktor.client.logging)
    implementation(libs.ktor.serialization.kotlinx.json)

    // Debug-only agent MCP server (mcp/DesktopMcpServer.kt); the SDK ships no Ktor engine. The BOM lifts the
    // server modules the SDK pins to an older Ktor onto the repo's Ktor.
    implementation(platform(libs.ktor.bom))
    implementation(libs.mcp.kotlin.sdk.server)
    implementation(libs.ktor.server.cio)

    implementation(libs.androidx.paging.common)
    implementation(libs.androidx.datastore.preferences)
    implementation(libs.androidx.datastore)
    implementation(libs.androidx.room.runtime)
    implementation(libs.androidx.sqlite.bundled)

    implementation(libs.jna)

    // The Linux system tray talks StatusNotifierItem over D-Bus; AWT's tray is XEmbed, which GNOME and
    // Plasma only surface through a proxy that drops clicks. See tray/SniTray.kt.
    implementation(libs.dbus.java.core)
    runtimeOnly(libs.dbus.java.transport.native.unixsocket)

    testRuntimeOnly(libs.junit.vintage.engine)
    testImplementation(projects.core.testing)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(kotlin("test"))
}
