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

import org.meshtastic.feature.docs.ui.ChirpyAssistantContentPreview
import org.meshtastic.feature.docs.ui.ChirpyAssistantLoadingPreview
import org.meshtastic.feature.docs.ui.DocsBrowserScreenEmptyPreview
import org.meshtastic.feature.docs.ui.DocsBrowserScreenPreview
import org.meshtastic.feature.docs.ui.DocsPageContentPreview
import org.meshtastic.feature.docs.ui.DocsPageNotFoundPreview
import org.meshtastic.feature.docs.ui.DocsSearchBarEmptyPreview
import org.meshtastic.feature.docs.ui.DocsSearchBarWithQueryPreview
import org.meshtastic.screenshots.LightDark
import org.meshtastic.screenshots.capture
import kotlin.test.Test

class DocsScreenshotTests {
    @Test
    fun screenshotDocsBrowser() =
        capture("DocsScreenshotTests/ScreenshotDocsBrowser", LightDark) { DocsBrowserScreenPreview() }

    @Test
    fun screenshotDocsBrowserEmpty() =
        capture("DocsScreenshotTests/ScreenshotDocsBrowserEmpty", LightDark) { DocsBrowserScreenEmptyPreview() }

    @Test
    fun screenshotDocsPageContent() =
        capture("DocsScreenshotTests/ScreenshotDocsPageContent", LightDark, readyText = "First Launch") {
            DocsPageContentPreview()
        }

    @Test
    fun screenshotDocsPageNotFound() =
        capture("DocsScreenshotTests/ScreenshotDocsPageNotFound", LightDark) { DocsPageNotFoundPreview() }

    @Test
    fun screenshotChirpyAssistant() =
        capture("DocsScreenshotTests/ScreenshotChirpyAssistant", LightDark) { ChirpyAssistantContentPreview() }

    @Test
    fun screenshotChirpyAssistantLoading() =
        capture("DocsScreenshotTests/ScreenshotChirpyAssistantLoading", LightDark) { ChirpyAssistantLoadingPreview() }

    @Test
    fun screenshotDocsSearchBarEmpty() =
        capture("DocsScreenshotTests/ScreenshotDocsSearchBarEmpty", LightDark) { DocsSearchBarEmptyPreview() }

    @Test
    fun screenshotDocsSearchBarWithQuery() =
        capture("DocsScreenshotTests/ScreenshotDocsSearchBarWithQuery", LightDark) { DocsSearchBarWithQueryPreview() }
}
