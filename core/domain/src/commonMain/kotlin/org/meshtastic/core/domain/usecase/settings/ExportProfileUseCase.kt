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
package org.meshtastic.core.domain.usecase.settings

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import okio.BufferedSink
import org.meshtastic.proto.DeviceProfile

/** Use case for exporting a device profile to an output stream. */
@SingleIn(AppScope::class)
@Inject
open class ExportProfileUseCase {
    /**
     * Exports the provided [DeviceProfile] to the given [BufferedSink].
     *
     * @param sink The sink to write the profile to.
     * @param profile The device profile to export.
     * @return A [Result] indicating success or failure.
     */
    open operator fun invoke(sink: BufferedSink, profile: DeviceProfile): Result<Unit> = runCatching {
        sink.write(profile.encode())
        sink.flush()
    }
}
