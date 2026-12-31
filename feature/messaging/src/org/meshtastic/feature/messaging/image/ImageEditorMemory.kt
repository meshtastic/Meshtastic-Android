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

import dev.zacsweers.metro.Inject
import org.meshtastic.core.repository.UiPrefs
import org.meshtastic.core.resources.Res
import org.meshtastic.core.resources.StringResolver
import org.meshtastic.core.resources.image_compose_discard
import org.meshtastic.core.resources.image_compose_draft_saved
import org.meshtastic.core.ui.util.SnackbarManager

/** What an editor leaves behind: its brush, and the notice that its draft was kept. */
@Inject
class ImageEditorMemory(
    val uiPrefs: UiPrefs,
    private val snackbarManager: SnackbarManager,
    private val strings: StringResolver,
) {
    /** Says that a draft was saved, on whichever screen follows the editor. */
    suspend fun offerDiscard(discard: () -> Unit) = snackbarManager.showSnackbar(
        message = strings.resolve(Res.string.image_compose_draft_saved),
        actionLabel = strings.resolve(Res.string.image_compose_discard),
        onAction = discard,
    )
}
