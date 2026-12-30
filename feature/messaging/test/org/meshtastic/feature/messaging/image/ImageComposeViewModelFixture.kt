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

package org.meshtastic.feature.messaging.image

import androidx.compose.material3.SnackbarDuration
import androidx.compose.ui.geometry.Offset
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.meshtastic.core.testing.platform.FakeApplicationCoroutineScope
import org.meshtastic.core.testing.platform.FakeFileService
import org.meshtastic.core.testing.platform.FakeStringResolver
import org.meshtastic.core.testing.prefs.FakeRadioPrefs
import org.meshtastic.core.testing.prefs.FakeUiPrefs
import org.meshtastic.core.ui.util.SnackbarManager
import org.meshtastic.kim4.Im4Encoder
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.time.Duration.Companion.seconds

private const val DIRECT = "0!abcd1234"
private const val BLACK = 0xFF000000.toInt()

/** The editor's view model with a test dispatcher and a radio that records what it is given. */
@OptIn(ExperimentalCoroutinesApi::class)
abstract class ImageComposeViewModelFixture {
    internal val dispatcher = StandardTestDispatcher()
    internal val sent = mutableListOf<ByteArray>()
    internal var sendFails = false

    private val sender =
        object : PacketMediaSender {
            override val isAvailable = true

            override suspend fun sendIm4(im4: ByteArray, contactKey: String, replyId: Int?) {
                check(!sendFails) { "The radio refused" }
                sent += im4
            }
        }

    @BeforeTest
    fun setUp() {
        Dispatchers.setMain(dispatcher)
    }

    @AfterTest
    fun tearDown() {
        Dispatchers.resetMain()
    }

    internal val radioPrefs = FakeRadioPrefs().apply { setDevAddr("x01") }

    internal val uiPrefs = FakeUiPrefs()

    /** What each snackbar with an action would do. */
    internal val snackbarActions = mutableListOf<() -> Unit>()

    private val snackbarManager =
        object : SnackbarManager() {
            override fun showSnackbar(
                message: String,
                actionLabel: String?,
                withDismissAction: Boolean,
                duration: SnackbarDuration,
                onAction: (() -> Unit)?,
            ) {
                onAction?.let { snackbarActions += it }
            }
        }

    internal var draftStore: ImageDraftStore = NoImageDrafts()

    internal fun viewModel(
        contactKey: String = DIRECT,
        replyId: Int? = null,
        encoder: SketchEncoder = SketchEncoder(Im4Encoder::start),
    ) = ImageComposeViewModel(
        contactKey = contactKey,
        replyId = replyId,
        fileService = FakeFileService(),
        sender = sender,
        encoder = encoder,
        dispatcher = dispatcher,
        radioPrefs = radioPrefs,
        appScope = FakeApplicationCoroutineScope(dispatcher),
        memory = ImageEditorMemory(uiPrefs, snackbarManager, FakeStringResolver()),
        draftStore = draftStore,
    )

    internal fun run(body: suspend TestScope.() -> Unit) = runTest(dispatcher, timeout = 30.seconds, testBody = body)

    internal fun dot(x: Float) = SketchItem.Stroke(listOf(Offset(x, x)), BLACK, WIDTH_MEDIUM, fill = false)

    internal fun ImageComposeViewModel.add(item: SketchItem) = onAction(ImageAction.Add(item))
}
