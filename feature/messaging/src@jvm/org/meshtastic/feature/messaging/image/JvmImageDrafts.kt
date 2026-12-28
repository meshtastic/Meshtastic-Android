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

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.SingleIn
import okio.FileSystem
import okio.Path.Companion.toPath
import org.meshtastic.core.common.util.desktopDataDir
import org.meshtastic.core.common.util.ioDispatcher

/** Drafts in the desktop app's data directory. */
@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class)
class JvmImageDrafts :
    ImageDraftStore by FileImageDrafts(
        desktopDataDir().toPath() / "image_drafts",
        FileSystem.SYSTEM,
        ioDispatcher,
    )
