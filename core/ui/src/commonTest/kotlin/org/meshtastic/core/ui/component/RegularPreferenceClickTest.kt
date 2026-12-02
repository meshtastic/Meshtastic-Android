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
package org.meshtastic.core.ui.component

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.v2.runComposeUiTest
import kotlin.test.Test
import kotlin.test.assertEquals

/** A preference with no click handler is read-only and must not be announced as a button. */
@OptIn(ExperimentalTestApi::class)
class RegularPreferenceClickTest {

    @Test
    fun `a read-only preference offers no click action`() = runComposeUiTest {
        setContent { RegularPreference(title = "Region", subtitle = "US", onClick = null) }

        onAllNodes(hasClickAction()).assertCountEquals(0)
    }

    @Test
    fun `a clickable preference reports its click`() = runComposeUiTest {
        var clicks = 0
        setContent { RegularPreference(title = "Region", subtitle = "US", onClick = { clicks++ }) }

        onNode(hasText("Region") and hasClickAction()).performSemanticsAction(SemanticsActions.OnClick)

        runOnIdle { assertEquals(1, clicks) }
    }
}
