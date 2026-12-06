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
package org.meshtastic.buildlogic

import org.gradle.api.DefaultTask
import org.gradle.api.GradleException
import org.gradle.api.Project
import org.gradle.api.artifacts.component.ModuleComponentIdentifier
import org.gradle.api.attributes.Attribute
import org.gradle.api.attributes.Usage
import org.gradle.api.configuration.BuildFeatures
import org.gradle.api.file.ArchiveOperations
import org.gradle.api.file.ConfigurableFileCollection
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.file.FileSystemOperations
import org.gradle.api.provider.Property
import org.gradle.api.provider.SetProperty
import org.gradle.api.services.BuildService
import org.gradle.api.services.BuildServiceParameters
import org.gradle.api.tasks.AbstractCopyTask
import org.gradle.api.tasks.Classpath
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.OutputDirectory
import org.gradle.api.tasks.TaskAction
import org.gradle.kotlin.dsl.configure
import org.gradle.kotlin.dsl.create
import org.gradle.kotlin.dsl.named
import org.gradle.kotlin.dsl.register
import org.gradle.kotlin.dsl.withType
import org.gradle.work.DisableCachingByDefault
import org.jetbrains.kotlin.gradle.ExperimentalJsTestDsl
import org.jetbrains.kotlin.gradle.ExperimentalKotlinGradlePluginApi
import org.jetbrains.kotlin.gradle.ExperimentalWasmDsl
import org.jetbrains.kotlin.gradle.dsl.KotlinMultiplatformExtension
import org.jetbrains.kotlin.gradle.plugin.KotlinCompilation
import org.jetbrains.kotlin.gradle.plugin.KotlinHierarchyTemplate
import org.jetbrains.kotlin.gradle.plugin.KotlinPlatformType
import org.jetbrains.kotlin.gradle.plugin.KotlinSourceSet
import org.jetbrains.kotlin.gradle.targets.js.ir.KotlinJsIrCompilation
import org.jetbrains.kotlin.gradle.targets.js.ir.KotlinJsIrLink
import org.jetbrains.kotlin.gradle.targets.js.npm.tasks.KotlinImportMapGenerateTask
import org.jetbrains.kotlin.gradle.targets.js.testing.KotlinJsTest
import org.jetbrains.kotlin.gradle.tasks.KotlinCompilationTask
import java.time.Duration
import javax.inject.Inject
import kotlin.time.Duration.Companion.minutes

/** The Gradle property that registers the wasmJs target and includes `:webApp`; `settings.gradle.kts` reads it too. */
const val WEB_TARGET_PROPERTY = "meshtastic.web"

private const val WASM_PARALLEL_LINKS = 2

private val BROWSER_TEST_TIMEOUT: Duration = Duration.ofMinutes(12)

// One budget for a module's whole browser run, not per test; Playwright's 30 s default cuts the larger modules short.
private const val BROWSER_TEST_RUN_BUDGET_MINUTES = 5
private const val PLAYWRIGHT_INSTALL_TASK = "kotlinInstallPlaywrightChromium"

// Every web module links core:model.
private const val SHARED_PLAYWRIGHT_INSTALL = ":core:model:$PLAYWRIGHT_INSTALL_TASK"
private val BROWSER_TEST_RUN_BUDGET = BROWSER_TEST_RUN_BUDGET_MINUTES.minutes

/** Whether this build registers the wasmJs target (`-Pmeshtastic.web=true`). */
val Project.webTargetEnabled: Boolean
    get() = providers.gradleProperty(WEB_TARGET_PROPERTY).map(String::toBoolean).getOrElse(false)

/**
 * KGP's wasm npm resolver applies plugins to the root project from every wasmJs project, which Isolated Projects
 * rejects, so a web build turns it off on the command line while every other build keeps it.
 */
internal fun Project.requireIsolatedProjectsOffForWeb(buildFeatures: BuildFeatures) {
    if (webTargetEnabled && buildFeatures.isolatedProjects.active.getOrElse(false)) {
        throw GradleException(
            "-P$WEB_TARGET_PROPERTY=true needs Isolated Projects off: add -Dorg.gradle.isolated-projects=false. " +
                "KGP's wasm npm resolver configures the root project from each wasmJs project.",
        )
    }
}

/** What a module with the web target tells `meshtastic.kmp.web`. */
abstract class MeshtasticWebExtension(private val kotlin: KotlinMultiplatformExtension) {
    /** Runs this module's wasmJs tests in headless Chrome. Off for a module whose tests cannot pass there yet. */
    abstract val browserTests: Property<Boolean>

    /**
     * Test filter patterns, matched against `Class.method` (`*ClassTest.*`, `*ClassTest.method*`), that
     * `wasmJsBrowserTest` skips: tests that fail in the browser, each listed with the reason in its module's build
     * script.
     */
    abstract val browserTestExclusions: SetProperty<String>

    /** Whether this build registers the wasmJs target. */
    abstract val enabled: Property<Boolean>

    /** Configures `wasmJsMain`, which exists only when the web target is registered. */
    fun wasmJsMain(action: KotlinSourceSet.() -> Unit) {
        if (enabled.get()) kotlin.sourceSets.getByName("wasmJsMain").action()
    }
}

private val KotlinCompilation<*>.isWeb: Boolean
    get() = platformType == KotlinPlatformType.wasm || platformType == KotlinPlatformType.js

private val KotlinCompilation<*>.isAndroid: Boolean
    get() = platformType == KotlinPlatformType.androidJvm

/**
 * Registers the wasmJs target when [webTargetEnabled], and always builds the `nonWeb` source sets beside it, so code
 * that has no browser equivalent lives in `nonWebMain` whether or not this build compiles for the web. `nonAndroidMain`
 * likewise holds `actual`s shared by every target but Android (jvm, native, and wasmJs when present).
 */
@OptIn(ExperimentalWasmDsl::class, ExperimentalKotlinGradlePluginApi::class)
internal fun Project.configureKmpWebTarget() {
    val kotlin = extensions.getByType(KotlinMultiplatformExtension::class.java)
    val web = extensions.create<MeshtasticWebExtension>("meshtasticWeb", kotlin)
    web.enabled.set(webTargetEnabled)
    web.enabled.disallowChanges()
    web.browserTests.convention(true)

    kotlin.apply {
        if (webTargetEnabled) {
            wasmJs {
                // browser() on every module :webApp reaches, or KGP's root npm resolver fails. Tests run in
                // Playwright's
                // Chromium (KT-87082): Node.js cannot run them, because nearly every module links
                // Compose through core:model, and skiko's wasm loader works only in a browser.
                browser {
                    @OptIn(ExperimentalJsTestDsl::class)
                    test {
                        chromium()
                        timeout.set(BROWSER_TEST_RUN_BUDGET)
                    }
                }
            }
        }

        // A compilation predicate, because withAndroidTarget()/withApple() drop androidMain under
        // com.android.kotlin.multiplatform.library (KT-80409). "native" is nested so iosMain itself, not only the iOS
        // leaf compilations, sees nonWebMain.
        applyHierarchyTemplate(KotlinHierarchyTemplate.default) {
            common {
                group("nonWeb") {
                    withCompilations { !it.isWeb }
                    group("native")
                }
                // Targets with no Android implementation: where an `actual` that is the same on each of them lives.
                group("nonAndroid") {
                    withCompilations { !it.isAndroid }
                    group("native")
                }
            }
        }

        // meshtastic.kmp.jvm.android's group comes from its own template, which cannot nest it under nonWeb.
        val nonWebMain = sourceSets.getByName("nonWebMain")
        val nonWebTest = sourceSets.getByName("nonWebTest")
        sourceSets.named { it == "jvmAndroidMain" }.configureEach { dependsOn(nonWebMain) }
        sourceSets.named { it == "jvmAndroidTest" }.configureEach { dependsOn(nonWebTest) }
    }

    if (webTargetEnabled) {
        configureWasmJsCompilations()

        val browserTests = web.browserTests
        val exclusions = web.browserTestExclusions
        tasks
            .withType<KotlinJsTest>()
            .named { it == "wasmJsBrowserTest" }
            .configureEach {
                enabled = browserTests.get()
                exclusions.get().forEach { filter.excludeTestsMatching(it) }
                // Playwright stops a module's run at BROWSER_TEST_RUN_BUDGET; this backstop fails a run that hangs
                // before the browser starts, before CI's job limit kills Gradle and keeps no build scan.
                timeout.set(BROWSER_TEST_TIMEOUT)
                dependsOn(SHARED_PLAYWRIGHT_INSTALL)
            }
        // Each module registers a Playwright install into one shared browser directory, and a test task fingerprinting
        // that directory while another module installs fails on the install's lock file, so one install serves them
        // all.
        tasks.named { it == PLAYWRIGHT_INSTALL_TASK }.configureEach { enabled = path == SHARED_PLAYWRIGHT_INSTALL }
        configureSkikoForWasmTests(kotlin)
        addImportMapPackagePrefixes()
        serveSqliteWorkerToBrowserTests()

        // Compose registers this on every wasmJs browser() library and fails it without binaries.executable().
        tasks.named { it == "checkComposeUiTestConfigurationForWasmJs" }.configureEach { enabled = false }
    }
}

/**
 * Puts skiko's wasm runtime beside each test binary. Nearly every module links Compose through core:model, so its test
 * binary imports `skiko.mjs`, which the Compose plugin copies only into modules that apply it.
 */
private fun Project.configureSkikoForWasmTests(kotlin: KotlinMultiplatformExtension) {
    val testRuntime = configurations.named("wasmJsTestRuntimeClasspath")
    val skikoRuntimeUsage = objects.named<Usage>("skiko-runtime")
    // Skiko publishes its runtime as a `skiko-runtime` variant of the module the test binary already links, so
    // reselecting that variant keeps the runtime at the linked version.
    val skikoRuntimeFiles = testRuntime.map { classpath ->
        classpath.incoming
            .artifactView {
                withVariantReselection()
                componentFilter { it is ModuleComponentIdentifier && it.group == "org.jetbrains.skiko" }
                attributes {
                    classpath.attributes.keySet().forEach { key ->
                        @Suppress("UNCHECKED_CAST")
                        attribute(key as Attribute<Any>, classpath.attributes.getAttribute(key)!!)
                    }
                    attribute(Usage.USAGE_ATTRIBUTE, skikoRuntimeUsage)
                }
            }
            .files
    }
    val unpack =
        tasks.register<UnpackSkikoWasmRuntime>("unpackSkikoWasmRuntimeForTests") {
            runtimeJars.from(skikoRuntimeFiles)
            // The Compose plugin syncs the same files into the modules it is applied to.
            composeSyncsIt.set(provider { pluginManager.hasPlugin("org.jetbrains.compose") })
            outputDir.set(layout.buildDirectory.dir("meshtastic/skiko-wasm-test-runtime"))
        }
    kotlin.targets
        .named { it == "wasmJs" }
        .configureEach {
            compilations
                .named { it == "test" }
                .configureEach {
                    (this as KotlinJsIrCompilation).binaries.configureEach {
                        linkSyncTask.configure { from.from(unpack.flatMap { it.outputDir }) }
                    }
                }
        }
}

/** Unpacks skiko's `skiko.mjs` and `skiko.wasm` from its runtime jar, or leaves the directory empty. */
@DisableCachingByDefault(because = "Unpacking one small jar is cheaper than a cache lookup")
abstract class UnpackSkikoWasmRuntime : DefaultTask() {
    @get:Classpath abstract val runtimeJars: ConfigurableFileCollection

    @get:Input abstract val composeSyncsIt: Property<Boolean>

    @get:OutputDirectory abstract val outputDir: DirectoryProperty

    @get:Inject abstract val archives: ArchiveOperations

    @get:Inject abstract val files: FileSystemOperations

    @TaskAction
    fun unpack() {
        val jars = if (composeSyncsIt.get()) emptySet() else runtimeJars.files
        files.sync {
            jars.forEach { jar -> from(archives.zipTree(jar)) { include("*.mjs", "*.wasm") } }
            into(outputDir)
        }
    }
}

/** Shared by every wasmJs link: linking several test binaries at once runs the Kotlin daemon out of heap. */
internal abstract class WasmLinkLimit : BuildService<BuildServiceParameters.None>

/** What every wasmJs project shares: the interop opt-in and the tooling downloads `settings.gradle.kts` declares. */
internal fun Project.configureWasmJsCompilations() {
    configureWasmToolingDownloads()
    val linkLimit =
        gradle.sharedServices.registerIfAbsent("meshtasticWasmLinkLimit", WasmLinkLimit::class.java) {
            maxParallelUsages.set(WASM_PARALLEL_LINKS)
        }
    tasks.withType<KotlinJsIrLink>().configureEach {
        usesService(linkLimit)
        // A relink over a warm build/klib/cache mixes callable-reference classes between modules and emits wasm Chrome
        // refuses to compile, which the test page reports only as a failed load. Every development link starts cold.
        incrementalWasm = false
    }
    extensions.configure<KotlinMultiplatformExtension> {
        sourceSets
            .named { it.startsWith("wasmJs") }
            .configureEach { languageSettings.optIn("kotlin.js.ExperimentalWasmJsInterop") }
    }
}

/** `:webApp`: a wasmJs-only executable, configured as the KMP conventions configure a library. */
@OptIn(ExperimentalWasmDsl::class)
internal fun Project.configureWebApplication() {
    extensions.configure<KotlinMultiplatformExtension> {
        wasmJs {
            outputModuleName.set("webApp")
            browser { commonWebpackConfig { outputFileName = "webApp.js" } }
            binaries.executable()
        }
    }
    configureWasmJsCompilations()
    preloadWasmInDistribution()

    val warningsAsErrors = kotlinWarningsAsErrors
    tasks.withType<KotlinCompilationTask<*>>().configureEach {
        compilerOptions.allWarningsAsErrors.set(warningsAsErrors)
    }
}

private const val WASM_PRELOAD_MARKER = "<!-- wasm-preload -->"
private val HASHED_WASM = Regex("""[0-9a-f]{20}\.wasm""")

/**
 * Each distribution's `index.html` preloads the wasm modules `webApp.js` names, so they download beside the script
 * rather than after it. `as="fetch"` with `crossorigin`, so the loader's own `fetch()` takes the preloaded response and
 * nothing downloads twice.
 */
private fun Project.preloadWasmInDistribution() {
    tasks
        .withType<AbstractCopyTask>()
        .named { it == "wasmJsBrowserDistribution" || it == "wasmJsBrowserDevelopmentExecutableDistribution" }
        .configureEach {
            val loader = source.filter { it.name == "webApp.js" }
            filesMatching("index.html") {
                filter { line -> if (WASM_PRELOAD_MARKER in line) wasmPreloadLinks(loader.files) else line }
            }
        }
}

internal fun wasmPreloadLinks(loaders: Set<java.io.File>): String = loaders
    .flatMap { HASHED_WASM.findAll(it.readText()).map { match -> match.value } }
    .distinct()
    .joinToString("\n") { """    <link rel="preload" as="fetch" type="application/wasm" crossorigin href="$it">""" }

/** CommonJS-only npm packages the browser tests import by bare name, mapped to their bundle entry under the package. */
private val COMMONJS_PACKAGES = mapOf("jsqr" to "dist/jsQR.js")

/**
 * Adds a `"<package>/"` prefix entry for every installed npm package to KGP's test import map, which lists only each
 * package's main entry, so a subpath import such as `maplibre-compose/maplibre-gl/index.mjs` resolves. The browser has
 * no bundler, so each [COMMONJS_PACKAGES] entry is repointed at an ESM wrapper around its CommonJS bundle.
 */
private fun Project.addImportMapPackagePrefixes() {
    val nodeModules = isolated.rootProject.projectDirectory.dir("build/wasm/node_modules").asFile
    tasks.withType<KotlinImportMapGenerateTask>().configureEach {
        doLast {
            val entries =
                (nodeModules.listFiles() ?: error("No npm packages at $nodeModules"))
                    .filter { !it.name.startsWith(".") }
                    .flatMap { entry ->
                        if (entry.name.startsWith("@")) {
                            entry.listFiles().orEmpty().map { "${entry.name}/${it.name}" }
                        } else {
                            listOf(entry.name)
                        }
                    }
                    .also { check(it.isNotEmpty()) { "No npm packages at $nodeModules" } }
                    .joinToString("") { "\n        \"$it/\": \"/build/wasm/node_modules/$it/\"," }
            val wrapped = COMMONJS_PACKAGES.mapValues { (name, entry) -> wrapCommonJsAsEsm(nodeModules, name, entry) }
            outputs.files.asFileTree
                .filter { it.name == "importmap.json" || it.name == "importmap-loader.js" }
                .forEach { file ->
                    var text = file.readText()
                    check("\"imports\": {" in text) { "No imports block in $file" }
                    text = text.replaceFirst("\"imports\": {", "\"imports\": {$entries")
                    wrapped.forEach { (name, path) ->
                        val entry = Regex("\"${Regex.escape(name)}\": \"[^\"]*\"")
                        check(entry.containsMatchIn(text)) { "No \"$name\" import in $file" }
                        text = text.replace(entry, "\"$name\": \"$path\"")
                    }
                    file.writeText(text)
                }
        }
    }
}

/** Writes `<entry>.mjs` beside a CommonJS bundle, exporting its `module.exports` as the default; returns its URL. */
private fun wrapCommonJsAsEsm(nodeModules: java.io.File, name: String, entry: String): String {
    val source = nodeModules.resolve("$name/$entry")
    check(source.isFile) { "Missing CommonJS bundle $source" }
    val wrapper = source.resolveSibling(source.nameWithoutExtension + ".mjs")
    val prologue = "const module = { exports: {} };\nconst exports = module.exports;\n"
    wrapper.writeText(prologue + source.readText() + "\nexport default module.exports;\n")
    return "/build/wasm/node_modules/$name/${entry.removeSuffix(".js")}.mjs"
}

/**
 * Puts the sqlite worker where the test glue's `new Worker(new URL("sqlite-wasm-worker/worker.js", import.meta.url))`
 * looks for it. That worker is a classic script, which only webpack's bundling lets import, and a worker does not see
 * the page's import map; so a classic shim holds messages until it has imported a copy whose bare import is an absolute
 * path.
 */
private fun Project.serveSqliteWorkerToBrowserTests() {
    val workerSource =
        isolated.rootProject.projectDirectory.file("build/wasm/node_modules/sqlite-wasm-worker/worker.js").asFile
    val target = layout.buildDirectory.dir("kotlin/wasmJsTestBundleAsEsm/kotlin/sqlite-wasm-worker")
    tasks
        .named { it == "wasmJsTestBundleAsEsm" }
        .configureEach {
            doLast {
                check(workerSource.isFile) { "Missing sqlite worker $workerSource" }
                val dir = target.get().asFile.apply { mkdirs() }
                val original = workerSource.readText()
                val rewritten =
                    original.replace(
                        "from \"@sqlite.org/sqlite-wasm\"",
                        "from \"/build/wasm/node_modules/@sqlite.org/sqlite-wasm/dist/index.mjs\"",
                    )
                check(rewritten != original) { "No sqlite-wasm import to rewrite in $workerSource" }
                dir.resolve("worker.mjs").writeText(rewritten)
                dir.resolve("worker.js").writeText(SQLITE_WORKER_SHIM)
            }
        }
}

private val SQLITE_WORKER_SHIM =
    """
    const held = [];
    const hold = (e) => { e.stopImmediatePropagation(); held.push(e); };
    self.addEventListener("message", hold);
    import("./worker.mjs").then(() => {
        self.removeEventListener("message", hold);
        for (const e of held) self.dispatchEvent(new MessageEvent("message", { data: e.data, ports: e.ports }));
    }).catch((e) => { console.error("sqlite worker import failed", e); throw e; });
    """
        .trimIndent()
