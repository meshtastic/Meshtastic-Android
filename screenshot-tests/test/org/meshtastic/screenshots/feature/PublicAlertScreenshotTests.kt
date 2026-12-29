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
package org.meshtastic.screenshots.feature

import org.meshtastic.feature.map.alerts.AlertSendersPreview
import org.meshtastic.feature.map.alerts.PublicAlertDetailPreview
import org.meshtastic.feature.map.alerts.PublicAlertsListPreview
import org.meshtastic.screenshots.LightDark
import org.meshtastic.screenshots.capture
import kotlin.test.Test

class PublicAlertScreenshotTests {
    @Test
    fun screenshotPublicAlertsList() =
        capture("PublicAlertScreenshotTests/ScreenshotPublicAlertsList", LightDark) { PublicAlertsListPreview() }

    @Test
    fun screenshotPublicAlertDetail() =
        capture("PublicAlertScreenshotTests/ScreenshotPublicAlertDetail", LightDark) { PublicAlertDetailPreview() }

    @Test
    fun screenshotAlertSenders() =
        capture("PublicAlertScreenshotTests/ScreenshotAlertSenders", LightDark) { AlertSendersPreview() }
}
