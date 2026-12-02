---
name: navigation-and-di
description: Metro dependency injection and JetBrains Navigation 3 in Meshtastic-Android, including the anti-patterns that compile cleanly and then fail at runtime. Use this whenever you add a screen, a route, a ViewModel or a DI binding, or when navigation or injection behaves unexpectedly.
---

# Skill: DI and Navigation 3 Architecture

## Description
This skill covers dependency injection (Metro 1.6) and Navigation 3 1.2 (the JetBrains `navigation3-ui` mirror over AndroidX `navigation3-runtime`) architecture, constraints, and anti-patterns within the Meshtastic-Android KMP codebase.

## Dependency Injection (Metro)

### Guidelines
1. **Contribute, Don't Include:** Annotate each class where it lives: `@SingleIn(AppScope::class) @ContributesBinding(AppScope::class)` for an interface implementation, `@SingleIn(AppScope::class) @Inject` for a concrete class, `@ContributesTo(AppScope::class) @BindingContainer object` with `@Provides` functions for hand-built values, and `@ViewModelKey @ContributesIntoMap(AppScope::class, binding<ViewModel>())` for a ViewModel. There are no per-module DI classes and no includes lists; the module only has to be on the host's classpath.
2. **One Graph Per Entry Point:** `AndroidAppGraph` (`androidApp`), `DesktopAppGraph` (`desktopApp`) and `WebAppGraph` (`webApp`) are the only `@DependencyGraph(AppScope::class)` declarations, each in a platform source set because the contributions come from common code. Each extends `ViewModelGraph`.
3. **No Platform Bleed:** Don't put Android framework dependencies (`Context`, `Activity`, `Application`) into shared `commonMain` business logic. Inject interfaces instead. Platform implementations are contributed from the source set where the class lives; there is no `expect`/`actual` binding.
4. **ViewModels:** Resolve with `metroViewModel<VM>()`, either inside a navigation `entry<Route> { }` lambda or as a composable's default parameter (`viewModel: VM = metroViewModel()`). compose-rules treats `metroViewModel` as a ViewModel factory, so a call in a composable's body fails `ViewModelInjection`, and passing a ViewModel parameter on to another composable fails `ViewModelForwarding`: give the child its own `metroViewModel()` default instead, which resolves the same instance from the same owner. Put the parameter before a trailing lambda, never last, or trailing-lambda callers bind to it. A ViewModel that takes only a `SavedStateHandle` uses `@AssistedInject` with a nested `@ViewModelAssistedFactoryKey` factory and `assistedMetroViewModel<VM>()`; one that takes runtime parameters uses a `@ManualViewModelAssistedFactoryKey` factory and `assistedMetroViewModel<VM, VM.Factory>(...) { create(x) }`.
5. **Accessors:** Composables get their dependencies through ViewModels, never the graph; app-wide values a leaf needs arrive as a CompositionLocal provided in `MeshtasticAppShell` from `UIViewModel` (for example `LocalMeasurementSystem`). `graphAccessor<T>()` from `core:common` is for Android framework classes (`Service`, `BroadcastReceiver`, Glance widget, `Activity`, `Application`, workers) and composition-root glue (graph creation, service lifecycle, platform bridges such as `FileExporter`). `T` is an `@ContributesTo(AppScope::class)` interface in the same module and source set as the call site whose properties are named after the decapitalised type. Use `by lazy { graphAccessor<T>().nodeRepository }` in framework classes; a composition root resolves the accessor once and passes it down as a parameter.
6. **Composition Roots:** Wrap content in `MeshtasticDiRoot { }` (`core:ui`), which provides `LocalMetroViewModelFactory`; `metroViewModel` throws without it.
7. **Workers:** A `ListenableWorker` is an `@AssistedInject` class with a nested `@WorkerKey(W::class) @ContributesIntoMap` `@AssistedFactory` extending `MetroWorkerFactory.WorkerInstanceFactory<W>`; `MetroWorkerFactory` (`core:service`) is exposed by `AndroidAppGraph` and handed to WorkManager.

### Anti-Patterns
- **`internal` On A Contributed Class:** Metro respects visibility, so an `internal` class with a `@Contributes*` or `@Inject` annotation is unusable from the host graph module. Leave DI-annotated classes public.
- **Duplicate Bindings:** Two contributions for one key are a compile error, not last-wins. Resolve with `replaces`, `priority` or the graph's `excludes`. A flavor override (for example the F-Droid no-op translators) uses `replaces`.
- **Bare `@ContributesBinding` On Multiple Supertypes:** A class with more than one project supertype must name each bound type with `binding = binding<T>()`, repeated per type; a bare annotation fails to infer.
- **Missing `binding<ViewModel>()`:** `@ContributesIntoMap` on a ViewModel needs `binding<ViewModel>()` or the entry lands in the wrong map.
- **Default Parameters:** A default value on an injected constructor parameter makes that binding optional, so a missing binding is silently skipped. Don't rely on a default to mean "injected".
- **Scoping A Constant Provider:** `@SingleIn` on a `@Provides` that returns a constant draws a Metro warning, which `-PwarningsAsErrors` makes an error. Leave such providers unscoped.
- **Accessor In The Wrong Source Set:** An accessor interface declared in `commonMain` that names a type bound only in `androidMain` fails every other platform's graph. Declare it in the source set that owns the binding.

### Graph Startup Pattern
```kotlin
// MeshUtilApplication.onCreate(), on the supported-device path
AppGraphHolder.graph = createGraphFactory<AndroidAppGraph.Factory>().create(this)
WorkManager.initialize(this, workManagerConfiguration)
```
- The graph is stored in `AppGraphHolder` (`core:common`) so `graphAccessor<T>()` can find it from anywhere; it throws a clear error when the graph is null or does not implement `T`.
- The Metro Gradle plugin is applied by the `meshtastic.metro` convention plugin (`dev.zacsweers.metro`), which every module with DI annotations applies; `meshtastic.kmp.feature` applies it for feature modules.
- Desktop and web create their graph in `Main.kt` and null `AppGraphHolder.graph` on shutdown.
- Tests that need DI set `AppGraphHolder.graph` to a fake implementing the accessor interface, or call `createGraph<T>()`, and null it in teardown. `AndroidAppGraphTest` and `DesktopAppGraphTest` instantiate every ViewModel provider.

## Navigation 3

### Guidelines
1. **Types:** Use Navigation 3 types consistently (`NavKey`, `NavBackStack`, `EntryProviderScope`).
2. **Typed Routes:** Keep route definitions in `core:navigation/src/commonMain/.../Routes.kt` as `@Serializable sealed interface` hierarchies. Don't use ad-hoc strings.
3. **Graph Assembly:** Define feature navigation graphs as extension functions on `EntryProviderScope<NavKey>` in `commonMain` (e.g., `fun EntryProviderScope<NavKey>.settingsGraph(backStack)`).
4. **Host Integration:** Use `MeshtasticNavDisplay` (from `core:ui/commonMain`) as the Navigation 3 host. It owns the entry decorators; do not create them in app hosts or feature modules.
5. **Scenes:** `MeshtasticNavDisplay` renders `ListDetailSceneStrategy` scenes (`listPane()`, `detailPane()`, `extraPane()` entry metadata) and falls back to a single pane. It registers no dialog or supporting-pane strategy, so that metadata has no effect.
6. **Back Handlers:** Use `NavigationBackHandler` (`androidx.navigationevent.compose`, catalog alias `jetbrains-navigationevent-compose`) for back gestures in multiplatform code. Do not use Android's `BackHandler`.
7. **Deep Links:** Use `DeepLinkRouter.route()` in `core:navigation` to synthesize typed backstacks from RESTful paths.
8. **Tab Lifetime:** A hidden tab's entry ViewModels and saved state live until that entry is popped from its own stack; switching tabs does not clear them.

### Anti-Patterns
- **Single Backstack for Multiple Tabs:** Do **not** use a single `NavBackStack` list for multiple tabs. Use `MultiBackstack` (from `core:navigation`).
- **Decorator Reuse Across Tabs:** Do **not** decorate several back stacks with one `NavEntryDecorator` set. Navigation 3 pops every entry missing from the stack it is given, so a shared saveable-state or ViewModel-store decorator clears the tab you just left. The `MultiBackstack` overload of `MeshtasticNavDisplay` gives every tab's stack its own saveable-state and ViewModel-store decorators through `rememberDecoratedNavEntries`, following the per-stack decorators of the Navigation 3 multiple back stacks recipe, and passes only the active tab's entries to `NavDisplay`. Its `entryProvider` must therefore resolve every tab's keys, not only the active tab's.
- **Custom Backstack Mutation:** Do **not** mutate back navigation with custom stacks disconnected from the app backstack. Mutate `NavBackStack<NavKey>` directly with `add(...)` and `removeLastOrNull()`.
- **Inline Entries in Nav Tests:** Do **not** write a test's entries inline in a composable host. `entryProvider` and `entry<K>` are `inline`, so inline entries become remembered lambdas the compiler updates in place and a stale back-stack capture passes unseen. Declare them in a plain `EntryProviderScope<NavKey>` extension, as feature graphs do.

## Reference Anchors
- **App Startup / Graph Creation:** `androidApp/src/main/kotlin/org/meshtastic/app/MeshUtilApplication.kt`
- **DI Graph:** `androidApp/src/main/kotlin/org/meshtastic/app/di/AndroidAppGraph.kt`
- **Graph Holder And Accessor:** `core/common/src/commonMain/kotlin/org/meshtastic/core/common/di/AppGraphHolder.kt`
- **Composition Root:** `core/ui/src/commonMain/kotlin/org/meshtastic/core/ui/di/MeshtasticDiRoot.kt`
- **Shared Routes:** `core/navigation/src/commonMain/kotlin/org/meshtastic/core/navigation/Routes.kt`
- **Desktop Nav Shell:** `desktopApp/src/main/kotlin/org/meshtastic/desktop/ui/DesktopMainScreen.kt`
