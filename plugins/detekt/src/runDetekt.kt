/*
 * Copyright 2000-2025 JetBrains s.r.o. and contributors. Use of this source code is governed by the Apache 2.0 license,
 * in LICENSE in this directory.
 * Modified for meshtastic/kmp-toolchain: scans every src and test directory, optional formatting rules.
 */
package org.meshtastic.toolchain.detekt

import org.jetbrains.amper.plugins.Classpath
import org.jetbrains.amper.plugins.ExecutionAvoidance
import org.jetbrains.amper.plugins.Input
import org.jetbrains.amper.plugins.Output
import org.jetbrains.amper.plugins.TaskAction
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Path
import kotlin.concurrent.thread
import java.nio.file.Files
import java.util.zip.ZipFile
import kotlin.io.path.createParentDirectories
import kotlin.io.path.deleteIfExists
import kotlin.io.path.isDirectory
import kotlin.io.path.isRegularFile
import kotlin.io.path.listDirectoryEntries
import kotlin.io.path.name
import kotlin.io.path.pathString
import kotlin.io.path.readText
import kotlin.io.path.writeText

private enum class Mode { Check, Baseline, Format }

// Paths inside the module dir are plain strings: the Toolchain refuses nested task input and output paths.
@TaskAction(executionAvoidance = ExecutionAvoidance.Disabled)
fun runDetectForOutput(
    @Input settings: Settings,
    moduleDir: String,
    @Input detektClasspath: Classpath,
    @Output outputXmlReport: Path,
) = runDetekt(settings, Path.of(moduleDir), detektClasspath, outputXmlReport, Mode.Check)

@TaskAction(executionAvoidance = ExecutionAvoidance.Disabled)
fun runDetectForBaseline(@Input settings: Settings, moduleDir: String, @Input detektClasspath: Classpath) =
    runDetekt(settings, Path.of(moduleDir), detektClasspath, null, Mode.Baseline)

/** Rewrites the sources with the formatting rules' fixes; what it cannot fix it prints. */
@TaskAction(executionAvoidance = ExecutionAvoidance.Disabled)
fun runDetectForFormat(
    @Input settings: Settings,
    moduleDir: String,
    @Input detektClasspath: Classpath,
    @Output outputXmlReport: Path,
) {
    check(settings.formatting) { "detektFormat applies detekt's formatting rules: set formatting: true first" }
    runDetekt(settings, Path.of(moduleDir), detektClasspath, outputXmlReport, Mode.Format)
}

private val MAVEN_LIKE = Regex("""^layout:\s*["']?maven-like["']?\s*(#.*)?$""", RegexOption.MULTILINE)

private fun sourceDirs(moduleDir: Path, includeTests: Boolean, sourceSets: List<String>): List<Path> {
    val mavenLike = moduleDir.resolve("module.yaml").takeIf { it.isRegularFile() }?.readText()
        ?.let { MAVEN_LIKE.containsMatchIn(it) } == true
    return moduleDir.listDirectoryEntries()
        .filter { dir ->
            dir.isDirectory() && listOfNotNull("src", "test".takeIf { includeTests })
                .any { dir.name == it || dir.name.startsWith("$it@") }
        }
        .filter { sourceSets.isEmpty() || it.name in sourceSets }
        .flatMap { dir -> if (mavenLike && dir.name == "src") mavenLikeSourceSets(dir, includeTests) else listOf(dir) }
        .sorted()
}

// `layout: maven-like` keeps every source set under src/: src/main, and tests as src/test or src/testFixtures.
private fun mavenLikeSourceSets(src: Path, includeTests: Boolean): List<Path> = src.listDirectoryEntries()
    .filter { it.isDirectory() && (includeTests || !it.name.startsWith("test")) }

private fun runDetekt(
    settings: Settings,
    moduleDir: Path,
    detektClasspath: Classpath,
    outputXmlReport: Path?,
    mode: Mode,
) {
    val dirs = sourceDirs(moduleDir, settings.includeTests, settings.sourceSets)
    if (dirs.isEmpty()) return
    outputXmlReport?.createParentDirectories()
    val baselineFile = moduleDir.resolve(settings.baselineFile)
    // Without a config of its own, detekt runs on its defaults, which need the same patch.
    val defaults = if (settings.configFile == null || settings.buildUponDefaultConfig) defaultConfigWithTestDirs(detektClasspath) else null

    val args = buildList {
        add(DETEKT_MAIN_CLASS)
        add("--input")
        add(dirs.joinToString(File.pathSeparator)) // detekt 2 splits --input and --config on the path separator
        // detekt reads several configs with the last one winning, so the user's config layers on the defaults.
        val configs = listOfNotNull(defaults?.pathString, settings.configFile?.pathString)
        if (configs.isNotEmpty()) { add("--config"); add(configs.joinToString(File.pathSeparator)) }
        // The patched copy holds only the core defaults; the formatting rule set's defaults still come from detekt.
        if (defaults != null) add("--build-upon-default-config")
        if (mode == Mode.Baseline) {
            baselineFile.createParentDirectories()
            add("--create-baseline"); add("--baseline"); add(baselineFile.pathString)
        } else if (baselineFile.isRegularFile()) {
            add("--baseline"); add(baselineFile.pathString)
        }
        if (mode == Mode.Format) add("--auto-correct")
        if (outputXmlReport != null) { add("--report"); add("checkstyle:$outputXmlReport") }
    }

    // A rule-set jar enables its rules just by being on the classpath, so each is left off unless asked for.
    val classpath = detektClasspath.resolvedFiles
        .filter { settings.formatting || !it.fileName.toString().startsWith("detekt-rules-ktlint-wrapper") }
        .filter { settings.composeRules || "/io/nlopez/compose/rules/" !in it.pathString.replace('\\', '/') }
    val commandLine = buildList {
        add(ProcessHandle.current().info().command().orElse("java"))
        add("-cp")
        add(classpath.joinToString(File.pathSeparator))
        addAll(args)
    }
    // Baseline mode keeps detekt's output, which names a bad config, for when it fails.
    val quiet = mode == Mode.Baseline
    val process = ProcessBuilder(commandLine).start()
    val stdout = ByteArrayOutputStream()
    // detekt prints deprecated-JVM-feature warnings on this JRE, so stderr is shown only when detekt itself fails.
    val stderr = ByteArrayOutputStream()
    val errCapture = thread { process.errorStream.copyTo(stderr) }
    val capture = thread { process.inputStream.copyTo(if (quiet) stdout else System.out) }
    val exitCode = process.waitFor()
    capture.join()
    errCapture.join()
    defaults?.deleteIfExists()

    // Exit code 2 means findings, already printed; anything else nonzero is detekt failing to run.
    if (exitCode != 0 && exitCode != 2) {
        System.out.write(stdout.toByteArray())
        System.err.write(stderr.toByteArray())
    }
    if (mode == Mode.Check) {
        check(exitCode == 0) { "Detekt terminated with code = $exitCode. See the log above for details." }
    } else {
        check(exitCode == 0 || exitCode == 2) { "Detekt terminated with code = $exitCode." }
    }
}

/**
 * detekt's default config exempts test sources from some rules by globs over `test` directories, which miss the
 * Toolchain's `test@jvm`-style directories, so this copy of it, taken from the detekt-core jar in use, adds them.
 */
private fun defaultConfigWithTestDirs(detektClasspath: Classpath): Path {
    val core = detektClasspath.resolvedFiles.single { it.fileName.toString().startsWith("detekt-core-") }
    val text = ZipFile(core.toFile()).use { zip ->
        zip.getInputStream(zip.getEntry("default-detekt-config.yml")).bufferedReader().readText()
    }
    val patched = text.replace("'**/test/**'", "'**/test/**', '**/test@*/**'")
    check(patched != text) { "detekt's default config no longer exempts **/test/**; update the plugin" }
    return Files.createTempFile("detekt-defaults", ".yml").also { it.writeText(patched) }
}

private const val DETEKT_MAIN_CLASS = "dev.detekt.cli.Main"
