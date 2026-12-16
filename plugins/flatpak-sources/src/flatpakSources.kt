// SPDX-License-Identifier: GPL-3.0-or-later
package org.meshtastic.toolchain.flatpak

import org.jetbrains.amper.plugins.ExecutionAvoidance
import org.jetbrains.amper.plugins.TaskAction
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.nio.file.Path
import java.time.Duration
import kotlin.io.path.createDirectories
import kotlin.io.path.exists
import kotlin.io.path.name
import kotlin.io.path.readText
import kotlin.io.path.writeText

@TaskAction(executionAvoidance = ExecutionAvoidance.Disabled)
fun flatpakSources(settings: Settings, projectRootDir: String) {
    val root = Path.of(projectRootDir)
    val env = System.getenv()
    fun dir(name: String): Path {
        val value = env[name]?.takeIf { it.isNotBlank() } ?: error("$name is not set: point it at the empty directory the warm build ran with")
        return Path.of(value).also { check(it.exists()) { "$name=$value does not exist" } }
    }
    val shared = dir("KOTLIN_SHARED_CACHE_DIR")
    val bootstrap = dir("KOTLIN_CLI_BOOTSTRAP_CACHE_DIR")
    val wrapper = root.resolve("kotlin")
    check(wrapper.exists()) { "no ./kotlin wrapper in $root" }

    val result = generate(
        GeneratorInput(
            sharedDir = shared,
            bootstrapDir = bootstrap,
            wrapperText = wrapper.readText(),
            settings = GeneratorSettings(
                repositories = settings.repositories,
                destPrefix = settings.destPrefix.trim('/'),
                excludeSuffixes = settings.excludeSuffixes,
                javaHome = settings.javaHome,
                probe = settings.probe,
                concurrency = settings.concurrency,
                downloadUrls = settings.downloadUrls.associate { it.substringBefore('=') to it.substringAfter('=') },
                skipDownloads = settings.skipDownloads,
            ),
            remote = HttpRemote(),
            hostOs = System.getProperty("os.name"),
        ),
    )
    val out = root.resolve(settings.outputFile)
    out.parent.createDirectories()
    out.writeText(result.sources.toManifestJson())
    val snippet = out.resolveSibling(out.name.removeSuffix(".json") + ".env.sh")
    snippet.writeText(result.envSnippet)
    result.warnings.forEach { println("warning: $it") }
    println("flatpak-sources: ${result.sources.size} sources written to $out and the build snippet to $snippet")
}

private class HttpRemote : Remote {
    private val client = HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NORMAL).connectTimeout(Duration.ofSeconds(20)).build()

    private fun request(url: String, method: String) = HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(60))
        .method(method, HttpRequest.BodyPublishers.noBody()).build()

    override fun sha1(url: String): String? = runCatching {
        val response = client.send(HttpRequest.newBuilder(URI.create("$url.sha1")).timeout(Duration.ofSeconds(60)).GET().build(), HttpResponse.BodyHandlers.ofString())
        if (response.statusCode() == 200) response.body().trim().split(Regex("\\s+")).firstOrNull()?.takeIf { it.length == 40 } else null
    }.getOrNull()

    override fun exists(url: String): Boolean = runCatching {
        client.send(request(url, "HEAD"), HttpResponse.BodyHandlers.discarding()).statusCode() == 200
    }.getOrDefault(false)
}
