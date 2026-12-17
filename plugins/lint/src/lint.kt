// SPDX-License-Identifier: GPL-3.0-or-later
package org.meshtastic.toolchain.lint

import org.jetbrains.amper.plugins.Classpath
import org.jetbrains.amper.plugins.ExecutionAvoidance
import org.jetbrains.amper.plugins.Input
import org.jetbrains.amper.plugins.Output
import org.jetbrains.amper.plugins.TaskAction
import java.io.File
import java.nio.file.Path
import java.time.Year
import kotlin.io.path.copyTo
import kotlin.io.path.createParentDirectories
import kotlin.io.path.deleteRecursively
import kotlin.io.path.isDirectory
import kotlin.io.path.isRegularFile
import kotlin.io.path.listDirectoryEntries
import kotlin.io.path.name
import kotlin.io.path.readText
import kotlin.io.path.relativeTo
import kotlin.io.path.walk
import kotlin.io.path.writeText

// ktlint over every Kotlin source file, reading the repo's .editorconfig, optionally after ktfmt, a check that each
// file opens with the license header, and a check that test names compile on Kotlin/Native.
@TaskAction(executionAvoidance = ExecutionAvoidance.Disabled)
fun lint(
    @Input settings: Settings,
    moduleDirPath: String,
    @Input ktlintClasspath: Classpath,
    @Input ktfmtClasspath: Classpath,
    @Output workDir: Path,
    format: Boolean,
    @Output report: Path,
) {
    val moduleDir = Path.of(moduleDirPath)
    val ktfmtStyle = settings.ktfmt?.let { style ->
        requireNotNull(KTFMT_STYLES[style]) { "lint: ktfmt is `$style`, expected one of ${KTFMT_STYLES.keys}" }
    }
    val files = moduleDir.listDirectoryEntries()
        .filter { it.isDirectory() && sourceSetOf(it.name) != null }
        .flatMap { dir -> dir.walk().filter { it.isRegularFile() && it.name.endsWith(".kt") }.toList() }
        .filter { it.name !in settings.excludes }
        .sorted()
    report.createParentDirectories()
    if (files.isEmpty()) {
        report.writeText("")
        return
    }

    val moduleYaml = moduleDir.resolve("module.yaml").takeIf { it.isRegularFile() }?.readText()
    val headerProblems = settings.licenseHeader?.let { checkHeaders(it, files, moduleDir, format) }.orEmpty() +
        if (moduleYaml == null || declaresNative(moduleYaml)) checkTestNames(files, moduleDir) else emptyList()

    val unsettled = ktfmtStyle?.let { settleKtfmt(ktlintClasspath, ktfmtClasspath, it, files, moduleDir, workDir) }.orEmpty()
    if (format) unsettled.forEach { (file, text) -> file.writeText(text) }
    val ktfmtProblems = headerProblems + if (format) emptyList() else unsettled.keys.map {
        "${it.relativeTo(moduleDir)}: not formatted as ktfmt then ktlint leave it"
    }

    val (exit, output) = runKtlint(ktlintClasspath, moduleDir, files, format)
    report.writeText(output + ktfmtProblems.joinToString("\n"))
    if (output.isNotBlank()) print(output)
    ktfmtProblems.forEach(::println)
    // A pattern that matches nothing is only a warning to ktlint, and would pass with nothing checked.
    check("No files matched" !in output) { "ktlint matched none of the ${files.size} files it was given" }
    check(exit == 0 && ktfmtProblems.isEmpty()) {
        "lint found problems in ${moduleDir.name}" + if (format) "" else ": run `./kotlin do lintFormat` to fix what can be fixed"
    }
}

private fun runKtlint(classpath: Classpath, dir: Path, files: List<Path>, format: Boolean): Pair<Int, String> {
    val command = buildList {
        add(ProcessHandle.current().info().command().orElse("java"))
        add("-cp")
        add(classpath.resolvedFiles.joinToString(File.pathSeparator))
        add("com.pinterest.ktlint.Main")
        add("--relative")
        if (format) add("--format")
        // On stdin rather than argv, which Windows caps near 32k characters.
        add("--patterns-from-stdin")
    }
    val process = ProcessBuilder(command).directory(dir.toFile()).redirectErrorStream(true).start()
    process.outputStream.bufferedWriter().use { stdin ->
        files.forEach { stdin.write(it.relativeTo(dir).toString().replace('\\', '/') + "\u0000") }
    }
    // ktlint's embedded compiler warns about sun.misc.Unsafe on newer JREs; that says nothing about the code.
    val output = process.inputStream.bufferedReader().readLines()
        .filterNot { it.startsWith("WARNING: ") && ("Unsafe" in it || "terminally deprecated" in it) }
        .joinToString("") { "$it\n" }
    return process.waitFor() to output
}

private val KTFMT_STYLES = mapOf("kotlinlang" to "--kotlinlang-style", "google" to "--google-style", "meta" to "--meta-style")

// ktfmt reads max_line_length and indents from the .editorconfig above each file. Its arguments go in an @argfile, as
// argv on Windows is capped near 32k characters; ktfmt takes one only as its sole argument.
private fun runKtfmt(classpath: Classpath, styleFlag: String, files: List<Path>, workDir: Path) {
    val argFile = workDir.resolve("ktfmt.args").createParentDirectories()
    argFile.writeText((listOf(styleFlag, "--enable-editorconfig", "--quiet") + files.map { it.toString() }).joinToString("") { "$it\n" })
    val command = listOf(
        ProcessHandle.current().info().command().orElse("java"), "-cp", classpath.resolvedFiles.joinToString(File.pathSeparator),
        "com.facebook.ktfmt.cli.Main", "@$argFile",
    )
    val process = ProcessBuilder(command).redirectErrorStream(true).start()
    val output = process.inputStream.bufferedReader().readText()
    check(process.waitFor() == 0) { "ktfmt failed:\n$output" }
}

// ktlint can undo some of ktfmt's choices (import order, chained calls), so the pair may never settle in one pass.
// As Spotless's PaddedCell does, it runs on copies under the task's directory until each file converges or repeats;
// a cycle settles on its shortest state. Returns each file whose settled text differs from it.
@OptIn(kotlin.io.path.ExperimentalPathApi::class)
private fun settleKtfmt(
    ktlintClasspath: Classpath,
    ktfmtClasspath: Classpath,
    styleFlag: String,
    files: List<Path>,
    moduleDir: Path,
    workDir: Path,
): Map<Path, String> {
    workDir.deleteRecursively()
    val mirror = EditorconfigMirror(moduleDir, workDir.resolve("copies"))
    val copyRoot = mirror.of(moduleDir)
    val copies = files.associateWith { file -> mirror.copy(file) }
    val steps = files.associateWith { mutableListOf<String>() }
    val settled = mutableMapOf<Path, String>()
    var pending = files
    repeat(MAX_SETTLE_STEPS) {
        if (pending.isEmpty()) return settled.filter { (file, text) -> text != file.readText() }
        val batch = pending.map { copies.getValue(it) }
        runKtfmt(ktfmtClasspath, styleFlag, batch, workDir)
        val (_, output) = runKtlint(ktlintClasspath, copyRoot, batch, format = true)
        check("No files matched" !in output) { "ktlint matched none of the ${batch.size} copies it was given" }
        pending = pending.filter { file ->
            val next = copies.getValue(file).readText()
            val seen = steps.getValue(file)
            val cycleStart = seen.indexOf(next)
            when {
                seen.isEmpty() && next == file.readText() -> false
                cycleStart >= 0 -> {
                    settled[file] = seen.subList(cycleStart, seen.size)
                        .minWith(compareBy<String> { it.length }.thenBy { it })
                    false
                }
                else -> { seen += next; true }
            }
        }
    }
    check(pending.isEmpty()) {
        "ktfmt and ktlint never settle on ${pending.joinToString { it.relativeTo(moduleDir).toString() }}"
    }
    return settled.filter { (file, text) -> text != file.readText() }
}

private const val MAX_SETTLE_STEPS = 10

// Copies each file to the same path under copiesDir, relative to the deepest directory above both the module and
// copiesDir, along with every .editorconfig from that directory down to the file. A copy then reads the same
// .editorconfig settings as its original, including a module's own file and sections anchored to a module path.
private class EditorconfigMirror(moduleDir: Path, private val copiesDir: Path) {
    private val base: Path = moduleDir.toAbsolutePath().normalize().let { module ->
        val copies = copiesDir.toAbsolutePath().normalize()
        generateSequence(module) { it.parent }.firstOrNull { copies.startsWith(it) } ?: module.parent ?: module
    }
    private val mirrored = mutableSetOf<Path>()

    fun of(path: Path): Path = copiesDir.resolve(path.toAbsolutePath().normalize().relativeTo(base).toString())

    fun copy(file: Path): Path {
        generateSequence(file.toAbsolutePath().normalize().parent) { it.parent }
            .takeWhile { it.startsWith(base) }
            .filter { mirrored.add(it) }
            .map { it.resolve(".editorconfig") }
            .filter { it.isRegularFile() }
            .forEach { it.copyTo(of(it).createParentDirectories()) }
        return of(file).also { file.copyTo(it.createParentDirectories()) }
    }
}

private fun checkHeaders(headerFile: Path, files: List<Path>, moduleDir: Path, format: Boolean): List<String> {
    val template = headerFile.readText().trimEnd()
    val pattern = Regex(
        template.split("\$YEAR").joinToString("""\d{4}(?:-\d{4})?""") { Regex.escape(it) },
    ).toPattern()
    val stamped = template.replace("\$YEAR", Year.now().toString())
    return files.mapNotNull { file ->
        val text = file.readText()
        when {
            pattern.matcher(text).lookingAt() -> null
            format -> {
                file.writeText(stamped + "\n\n" + text.trimStart())
                null
            }
            else -> "${file.relativeTo(moduleDir)}: does not open with the license header"
        }
    }
}

/** `src`, `src@jvm`, `test@ios`: the directory's kind and platform qualifier ("" for common), or null for neither. */
private fun sourceSetOf(dirName: String): Pair<String, String>? = listOf("src", "test").firstNotNullOfOrNull { kind ->
    when {
        dirName == kind -> kind to ""
        dirName.startsWith("$kind@") -> kind to dirName.removePrefix("$kind@")
        else -> null
    }
}

private val nonNativePlatforms = setOf("jvm", "android", "js", "wasm", "wasmJs", "wasmWasi", "web")

/**
 * Whether the module's `product` may build a native target: false for a `jvm/`, `android/` or web product, or a
 * `platforms` list naming only non-native platforms. Anything it cannot read counts as native, so the check runs.
 */
internal fun declaresNative(moduleYaml: String): Boolean {
    val product = Regex("""(?m)^product:(.*(?:\n[ \t]+.*|\n[ \t]*#.*)*)""").find(moduleYaml)?.groupValues?.get(1) ?: return true
    val type = Regex("""^\s*(?:type:\s*)?([a-z-]+)/""", RegexOption.MULTILINE).find(product)?.groupValues?.get(1)
    if (type != null && type != "kmp") return false
    val platforms = Regex("""platforms:\s*\[([^\]]*)]""").find(product)?.groupValues?.get(1)?.split(',')
        ?: Regex("""platforms:\s*((?:\n\s*-\s*\S+)+)""").find(product)?.groupValues?.get(1)?.lines()?.map { it.trim().removePrefix("-") }
        ?: return true
    return platforms.map { it.trim() }.filter { it.isNotEmpty() }.any { it !in nonNativePlatforms }
}

private val nativeUnsafeTestName = Regex("fun `([^`]*[,()][^`]*)`")

// Kotlin/Native rejects commas and parentheses in backticked names, and only a native test compile shows it. Common
// tests and any qualifier that is not a known non-native platform may compile for native.
private fun checkTestNames(files: List<Path>, moduleDir: Path): List<String> = files
    .filter { file ->
        val (kind, platform) = sourceSetOf(file.relativeTo(moduleDir).first().name) ?: return@filter false
        kind == "test" && platform !in nonNativePlatforms
    }
    .flatMap { file ->
        file.readText().lineSequence().withIndex().mapNotNull { (index, line) ->
            nativeUnsafeTestName.find(line)?.takeUnless { line.trimStart().startsWith("//") || line.trimStart().startsWith("*") }?.let {
                "${file.relativeTo(moduleDir)}:${index + 1}: test name `${it.groupValues[1]}` has a comma or parenthesis, " +
                    "which Kotlin/Native rejects"
            }
        }.toList()
    }
