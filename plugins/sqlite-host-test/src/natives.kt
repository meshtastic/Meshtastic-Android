package org.meshtastic.toolchain.sqlite

import java.nio.file.Path
import java.util.zip.ZipFile
import kotlin.io.path.createDirectories
import kotlin.io.path.div
import kotlin.io.path.name
import kotlin.io.path.outputStream
import org.jetbrains.amper.plugins.Classpath
import org.jetbrains.amper.plugins.Input
import org.jetbrains.amper.plugins.Output
import org.jetbrains.amper.plugins.TaskAction

private fun nativesPrefix(): String {
    val os = System.getProperty("os.name").lowercase()
    val arch = System.getProperty("os.arch").lowercase()
    val osName = if ("mac" in os) "osx" else if ("win" in os) "windows" else "linux"
    val archName = if ("aarch64" in arch || "arm64" in arch) "arm64" else "x64"
    return "natives/${osName}_$archName/"
}

/**
 * The JNI library of androidx.sqlite's bundled JVM artifact, for the host tests. sqlite-bundled-android precedes it on the
 * test classpath and loads sqliteJni through java.library.path, which the test task points here.
 */
@TaskAction
fun extractSqliteNatives(@Input sqliteJvm: Classpath, @Output outputDir: Path) {
    val prefix = nativesPrefix()
    outputDir.createDirectories()
    val jar = sqliteJvm.resolvedFiles.single { it.name.startsWith("sqlite-bundled-jvm") && it.name.endsWith(".jar") }
    ZipFile(jar.toFile()).use { zip ->
        zip.entries().asSequence().filter { !it.isDirectory && it.name.startsWith(prefix) }.forEach { entry ->
            val target = outputDir / entry.name.removePrefix(prefix)
            zip.getInputStream(entry).use { input -> target.outputStream().use { input.copyTo(it) } }
        }
    }
    check(outputDir.toFile().list().orEmpty().isNotEmpty()) { "no $prefix library in ${jar.name}" }
}
