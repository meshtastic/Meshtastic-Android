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
package org.meshtastic.feature.node.component

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.v2.runComposeUiTest
import org.meshtastic.core.common.util.nowMillis
import kotlin.test.Test

@OptIn(ExperimentalTestApi::class)
class CooldownButtonAccessibilityTest {

    @Test
    fun aButtonCoolingDownKeepsItsNameAndStaysOneStop() = runComposeUiTest {
        setContent {
            MaterialTheme {
                CooldownOutlinedIconButton(onClick = {}, label = "Request position", cooldownTimestamp = nowMillis) {
                    Text("ready")
                }
            }
        }

        onNode(hasClickAction() and hasContentDescription("Request position", substring = true)).assertIsNotEnabled()
        // A tooltip anchor outside the button would be a second, unnamed control.
        onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsActions.OnLongClick)).assertCountEquals(0)
    }
}
