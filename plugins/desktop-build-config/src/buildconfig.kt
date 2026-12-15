package org.meshtastic.toolchain.desktop

import java.nio.file.Path
import java.util.Properties
import java.util.concurrent.TimeUnit
import kotlin.io.path.createDirectories
import kotlin.io.path.div
import kotlin.io.path.inputStream
import kotlin.io.path.writeText
import org.jetbrains.amper.plugins.ExecutionAvoidance
import org.jetbrains.amper.plugins.Input
import org.jetbrains.amper.plugins.Output
import org.jetbrains.amper.plugins.TaskAction

private fun gitCommitCount(repoRoot: String): Int {
    val p = ProcessBuilder("git", "rev-list", "--count", "HEAD").directory(java.io.File(repoRoot)).start()
    check(p.waitFor(30, TimeUnit.SECONDS) && p.exitValue() == 0) { "git rev-list --count HEAD failed; a shallow clone has no versionCode" }
    return p.inputStream.bufferedReader().readText().trim().toInt()
}

private const val LABEL = "MESHTASTIC_BUILD_LABEL"
private const val CODE = "MESHTASTIC_BUILD_CODE"
private const val CHANNEL = "MESHTASTIC_BUILD_CHANNEL"

/** What the environment says this build is; null when none of the three variables is set (a local build). */
internal class BuildIdentity(val label: String, val code: Int, val channel: String) {
    val isDebug: Boolean get() = channel == "dev"
}

/** CI sets MESHTASTIC_BUILD_LABEL, _CODE and _CHANNEL (dev, snapshot or release) together; a partial set is an error. */
internal fun buildIdentity(env: Map<String, String>): BuildIdentity? {
    val set = listOf(LABEL, CODE, CHANNEL).filter { !env[it].isNullOrEmpty() }
    if (set.isEmpty()) return null
    check(set.size == 3) { "$LABEL, $CODE and $CHANNEL are set together; only ${set.joinToString()} is set" }
    val label = env.getValue(LABEL)
    val code = env.getValue(CODE)
    val channel = env.getValue(CHANNEL).lowercase()
    require(Regex("[0-9A-Za-z.+-]+").matches(label)) { "$LABEL is not a label: '$label'" }
    require(Regex("[1-9][0-9]*").matches(code)) { "$CODE is not a build code: '$code'" }
    require(channel in setOf("dev", "snapshot", "release")) { "$CHANNEL is not a channel: '$channel'" }
    return BuildIdentity(label, code.toInt(), channel)
}

// The identity comes from the environment and git, which are not task inputs. A local build is a debug build.
@TaskAction(executionAvoidance = ExecutionAvoidance.Disabled)
fun generateDesktopBuildConfig(settings: Settings, @Input configProperties: Path, repoRoot: String, @Output outputDir: Path) {
    val props = Properties().apply { configProperties.inputStream().use(::load) }
    val identity = buildIdentity(System.getenv())
    val versionCode = identity?.code
        ?: (gitCommitCount(repoRoot) + (props.getProperty("VERSION_CODE_OFFSET")?.toInt() ?: 0))
    val versionName = identity?.label ?: props.getProperty("VERSION_NAME_BASE") ?: "1.0.0"
    val isDebug = identity?.isDebug ?: true
    val dir = (outputDir / settings.packageName.replace('.', '/')).also { it.createDirectories() }
    (dir / "${settings.objectName}.kt").writeText(
        """
        |package ${settings.packageName}
        |
        |/**
        | * Auto-generated build configuration.
        | * Do not edit — values are derived from config.properties and git at build time.
        | */
        |object ${settings.objectName} {
        |    const val VERSION_CODE: Int = $versionCode
        |    const val VERSION_NAME: String = "$versionName"
        |    const val IS_DEBUG: Boolean = $isDebug
        |    const val APPLICATION_ID: String = "${settings.applicationId}"
        |    const val MIN_FW_VERSION: String = "${props.getProperty("MIN_FW_VERSION") ?: ""}"
        |    const val ABS_MIN_FW_VERSION: String = "${props.getProperty("ABS_MIN_FW_VERSION") ?: ""}"
        |}
        |
        """.trimMargin(),
    )
}
