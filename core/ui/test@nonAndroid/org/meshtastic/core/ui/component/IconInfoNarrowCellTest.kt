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

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.dp
import org.meshtastic.core.ui.icon.ChannelUtilization
import org.meshtastic.core.ui.icon.Humidity
import org.meshtastic.core.ui.icon.MeshtasticIcons
import org.meshtastic.core.ui.icon.SoilMoisture
import org.meshtastic.core.ui.theme.AppTheme
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class IconInfoNarrowCellTest {

    @Test
    fun aLongLabelIsCutShortBeforeItsValue() = assertLabelGivesWay {
        IconInfo(
            icon = MeshtasticIcons.ChannelUtilization,
            contentDescription = "",
            label = LONG_LABEL,
            text = VALUE,
        )
    }

    @Test
    fun aLongLabelBesideAnOverlaidIconIsCutShortBeforeItsValue() = assertLabelGivesWay {
        OverlayIconInfo(
            icon = MeshtasticIcons.SoilMoisture,
            overlayIcon = MeshtasticIcons.Humidity,
            contentDescription = "",
            label = LONG_LABEL,
            text = VALUE,
        )
    }

    private fun assertLabelGivesWay(content: @Composable () -> Unit) = runComposeUiTest {
        setContent { AppTheme { Box(Modifier.width(100.dp)) { content() } } }

        fun ellipsized(text: String): Boolean {
            val layouts = mutableListOf<TextLayoutResult>()
            onNodeWithText(text).performSemanticsAction(SemanticsActions.GetTextLayoutResult) { check(it(layouts)) }
            return layouts.single().isLineEllipsized(0)
        }
        assertFalse(ellipsized(VALUE), "the value must be whole")
        assertTrue(ellipsized(LONG_LABEL), "the label must give way")
    }

    private companion object {
        const val LONG_LABEL = "Kanalauslastung der Station"
        const val VALUE = "12.3%"
    }
}
