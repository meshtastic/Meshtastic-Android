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
package org.meshtastic.app.di

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import dev.zacsweers.metro.createGraphFactory
import org.junit.runner.RunWith
import org.meshtastic.feature.docs.di.FeatureDocsCommonAccessors
import org.meshtastic.feature.docs.translation.NoOpDocTranslator
import org.meshtastic.feature.messaging.translation.NoOpMessageTranslator
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.test.Test
import kotlin.test.assertIs

/**
 * Metro rejects a duplicate binding at compile time, so a core-level default can no longer silently take over a flavor
 * binding. This pins which implementation the fdroid flavor contributes. Only the Fdroid no-ops are asserted: the
 * Google flavor's MlKitMessageTranslator builds a RemoteModelManager in a field initializer.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34])
class FdroidBindingWinnerTest {

    @Test
    fun `flavor bindings are the fdroid no-ops`() {
        val graph = createGraphFactory<AndroidAppGraph.Factory>().create(ApplicationProvider.getApplicationContext())

        assertIs<NoOpMessageTranslator>((graph as AndroidAppFdroidAccessors).messageTranslationService)
        assertIs<NoOpDocTranslator>((graph as FeatureDocsCommonAccessors).docTranslationService)
    }
}
