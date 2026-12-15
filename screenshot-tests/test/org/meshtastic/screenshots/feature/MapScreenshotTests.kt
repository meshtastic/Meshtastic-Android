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

/*
 * Copyright (c) $YEAR Meshtastic LLC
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

package org.meshtastic.screenshots.feature

import org.meshtastic.feature.map.component.MapControlsOverlayPreview
import org.meshtastic.feature.map.component.MapEngineUnavailablePreview
import org.meshtastic.feature.map.component.MapZoomControlsPreview
import org.meshtastic.screenshots.LightDark
import org.meshtastic.screenshots.capture
import kotlin.test.Test

class MapScreenshotTests {
    @Test
    fun screenshotMapControlsOverlay() =
        capture("MapScreenshotTests/ScreenshotMapControlsOverlay", LightDark) { MapControlsOverlayPreview() }

    @Test
    fun screenshotMapZoomControls() =
        capture("MapScreenshotTests/ScreenshotMapZoomControls", LightDark) { MapZoomControlsPreview() }

    @Test
    fun screenshotMapEngineUnavailable() =
        capture("MapScreenshotTests/ScreenshotMapEngineUnavailable", LightDark) { MapEngineUnavailablePreview() }
}
