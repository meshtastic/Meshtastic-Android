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
package org.meshtastic.feature.xr.scene

import android.content.Context
import android.os.Handler
import android.os.Looper
import androidx.activity.OnBackPressedDispatcherOwner
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.activity.setViewTreeOnBackPressedDispatcherOwner
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionContext
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCompositionContext
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.lifecycle.setViewTreeViewModelStoreOwner
import androidx.lifecycle.viewmodel.compose.LocalViewModelStoreOwner
import androidx.navigationevent.NavigationEventDispatcherOwner
import androidx.navigationevent.compose.LocalNavigationEventDispatcherOwner
import androidx.navigationevent.setViewTreeNavigationEventDispatcherOwner
import androidx.savedstate.SavedStateRegistryOwner
import androidx.savedstate.compose.LocalSavedStateRegistryOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import androidx.xr.runtime.Session
import androidx.xr.scenecore.AlphaMode
import androidx.xr.scenecore.Entity
import androidx.xr.scenecore.GltfModel
import androidx.xr.scenecore.GltfModelEntity
import androidx.xr.scenecore.KhronosUnlitMaterial
import co.touchlab.kermit.Logger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.util.concurrent.Executor
import java.util.concurrent.atomic.AtomicInteger

private val loads = AtomicInteger()

/**
 * [glb] as a model of its own, or null, logged, when SceneCore refuses it. A cancel still cancels. SceneCore gives back
 * the model it still holds under a key instead of loading the new bytes, so each load gets a key no other has.
 */
internal suspend fun loadGltfOrNull(session: Session, glb: ByteArray, name: String): GltfModel? = runCatching {
    GltfModel.create(session, glb, "$name-${loads.incrementAndGet()}")
}
    .onFailure { refused(it, "Model $name") }
    .getOrNull()

/** An unlit material, or null, logged, when SceneCore refuses it. A cancel still cancels. */
internal suspend fun unlitMaterialOrNull(
    session: Session,
    alphaMode: AlphaMode = AlphaMode.OPAQUE,
): KhronosUnlitMaterial? = runCatching {
    KhronosUnlitMaterial.create(session, alphaMode)
}
    .onFailure { refused(it, "Unlit material") }
    .getOrNull()

/**
 * Logs a refused request. A refusal that reaches a canceled coroutine cancels too: a closing session fails its
 * requests, and the caller must not go on to entities that session has disposed.
 */
private suspend fun refused(e: Throwable, what: String) {
    if (e is CancellationException) throw e
    currentCoroutineContext().ensureActive()
    Logger.w(e) { "$what failed to load in space" }
}

/**
 * Loads [glb], shows it as the entity [place] makes and holds both until cancelled, releasing the entity before the
 * model it borrows: the native side aborts if the model goes first. [onShown] is told the entity and then null.
 */
internal suspend fun showGltfUntilCancelled(
    session: Session,
    glb: ByteArray,
    name: String,
    onShown: (GltfModelEntity?) -> Unit = {},
    place: (GltfModel) -> GltfModelEntity,
) {
    val model = loadGltfOrNull(session, glb, name) ?: return
    holdGltfUntilCancelled(model, onShown, place)
}

/** As [showGltfUntilCancelled] for a model already loaded; the model is closed on the way out either way. */
internal suspend fun holdGltfUntilCancelled(
    model: GltfModel,
    onShown: (GltfModelEntity?) -> Unit = {},
    place: (GltfModel) -> GltfModelEntity,
): Nothing {
    try {
        val entity = place(model)
        try {
            onShown(entity)
            awaitCancellation()
        } finally {
            onShown(null)
            releaseEntity(entity)
        }
    } finally {
        model.close()
    }
}

/**
 * Releases [entity] now. `parent = null` only detaches it until a garbage collection, and a mesh, material or model
 * closed after that would still be held, which aborts on the native side.
 */
internal fun releaseEntity(entity: Entity) {
    if (!entity.isDisposed) entity.dispose()
}

/** Posts to the main thread, where SceneCore input callbacks and per-frame steps share state. */
internal val mainExecutor: Executor by lazy {
    val handler = Handler(Looper.getMainLooper())
    Executor { handler.post(it) }
}

/**
 * Makes the [ComposeView]s that panels outside the activity's own view tree draw with. Such a view finds none of the
 * activity's view-tree owners by itself, and the app's screens read them through their own view: it gets the caller's
 * lifecycle, saved state, view model store and back and navigation-event dispatchers, and borrows the caller's
 * composition for its locals.
 */
internal class PanelViews(
    private val context: Context,
    private val lifecycle: LifecycleOwner,
    private val savedState: SavedStateRegistryOwner,
    private val viewModels: ViewModelStoreOwner?,
    private val back: OnBackPressedDispatcherOwner?,
    private val navigationEvents: NavigationEventDispatcherOwner?,
    private val composition: CompositionContext,
) {
    /** The context's density, for sizing panels in dp. */
    val density: Float
        get() = context.resources.displayMetrics.density

    /** A view drawing [content]. */
    fun create(content: @Composable () -> Unit): ComposeView = ComposeView(context).apply {
        setViewTreeLifecycleOwner(lifecycle)
        setViewTreeSavedStateRegistryOwner(savedState)
        viewModels?.let { setViewTreeViewModelStoreOwner(it) }
        back?.let { setViewTreeOnBackPressedDispatcherOwner(it) }
        navigationEvents?.let { setViewTreeNavigationEventDispatcherOwner(it) }
        setParentCompositionContext(composition)
        setContent(content)
    }
}

/** [PanelViews] for this point in the composition. */
@Composable
internal fun rememberPanelViews(): PanelViews {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current
    val savedState = LocalSavedStateRegistryOwner.current
    val viewModels = LocalViewModelStoreOwner.current
    val back = LocalOnBackPressedDispatcherOwner.current
    val navigationEvents = LocalNavigationEventDispatcherOwner.current
    val composition = rememberCompositionContext()
    return remember(context, lifecycle, savedState, viewModels, back, navigationEvents, composition) {
        PanelViews(context, lifecycle, savedState, viewModels, back, navigationEvents, composition)
    }
}
