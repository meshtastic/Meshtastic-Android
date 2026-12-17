// SPDX-License-Identifier: GPL-3.0-or-later
package org.meshtastic.toolchain.aboutlibraries

import org.jetbrains.amper.plugins.ExecutionAvoidance
import org.jetbrains.amper.plugins.TaskAction
import java.io.File
import java.nio.file.Path
import kotlin.io.path.createDirectories
import kotlin.io.path.exists
import kotlin.io.path.isDirectory
import kotlin.io.path.name
import kotlin.io.path.readText
import kotlin.io.path.writeText

@TaskAction(executionAvoidance = ExecutionAvoidance.Disabled)
fun writeAboutLibraries(settings: Settings, projectRootDir: String, moduleDir: String) {
    val (out, result) = generateFor(settings, Path.of(projectRootDir), Path.of(moduleDir))
    out.parent.createDirectories()
    out.writeText(result.json)
    println("aboutlibraries: wrote ${result.libraries.size} libraries to $out")
}

@TaskAction(executionAvoidance = ExecutionAvoidance.Disabled)
fun checkAboutLibraries(settings: Settings, projectRootDir: String, moduleDir: String) {
    val module = Path.of(moduleDir)
    val (out, result) = generateFor(settings, Path.of(projectRootDir), module)
    check(out.exists() && out.readText() == result.json) {
        "$out is out of date; run ./kotlin do aboutLibraries -m ${module.name} and commit the result"
    }
    println("aboutlibraries: $out is up to date (${result.libraries.size} libraries)")
}

private fun generateFor(settings: Settings, root: Path, module: Path): Pair<Path, Generated> {
    val tree = showDependencies(root, module.name, settings.platform)
    val coordinates = parseDependencyTree(tree)
    check(coordinates.isNotEmpty()) { "`./kotlin show dependencies -m ${module.name} -p ${settings.platform}` listed no dependency" }
    val remotes = listOfNotNull(System.getenv("KOTLIN_DEFAULT_MAVEN_CENTRAL_URL")?.takeIf { it.isNotBlank() }?.trimEnd('/')) +
        settings.repositories.map { it.trimEnd('/') }
    val config = settings.configDir?.let { dir ->
        root.resolve(dir).also { check(it.isDirectory()) { "configDir $dir is not a directory under $root" } }
    }
    val result = generate(coordinates, PomRepository(sharedCache().resolve(".m2.cache"), remotes), config)
    result.warnings.forEach { println("aboutlibraries: warning: $it") }
    check(result.errors.isEmpty()) { result.errors.joinToString("\n", prefix = "aboutlibraries:\n") }
    return module.resolve(settings.outputFile) to result
}

// The plugin API resolves no dependencies for a module's own platforms, so the task asks the CLI, as a user would.
private fun showDependencies(root: Path, module: String, platform: String): String {
    val windows = System.getProperty("os.name").startsWith("Windows")
    val wrapper = if (windows) listOf("cmd", "/c", "kotlin.bat") else listOf("./kotlin")
    val out = File.createTempFile("aboutlibraries-", ".txt")
    try {
        val args = listOf("show", "dependencies", "-m", module, "-p", platform, "--scope", "runtime", "--exclude-tests")
        val process = ProcessBuilder(wrapper + args)
            .directory(root.toFile())
            .redirectOutput(out)
            .redirectError(ProcessBuilder.Redirect.INHERIT)
            .start()
        val exit = process.waitFor()
        check(exit == 0) { "`${(wrapper + args).joinToString(" ")}` exited $exit" }
        return out.readText()
    } finally {
        out.delete()
    }
}

private fun sharedCache(): Path {
    System.getenv("KOTLIN_SHARED_CACHE_DIR")?.takeIf { it.isNotBlank() }?.let { return Path.of(it) }
    val home = Path.of(System.getProperty("user.home"))
    val os = System.getProperty("os.name")
    return when {
        os.startsWith("Mac") -> home.resolve("Library/Caches/JetBrains/Kotlin")
        os.startsWith("Windows") -> error("set KOTLIN_SHARED_CACHE_DIR to the Toolchain's shared cache")
        else -> Path.of(System.getenv("XDG_CACHE_HOME")?.takeIf { it.isNotBlank() } ?: "$home/.cache").resolve("JetBrains/Kotlin")
    }
}
