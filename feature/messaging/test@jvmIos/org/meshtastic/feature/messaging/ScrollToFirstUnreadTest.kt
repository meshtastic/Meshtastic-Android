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
package org.meshtastic.feature.messaging

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlin.test.Test
import kotlin.test.assertEquals

@OptIn(ExperimentalTestApi::class)
class ScrollToFirstUnreadTest {
    @Test
    fun theFirstUnreadMessageOpensAtTheTopWhenTheRestDoNotFit() = runComposeUiTest {
        val state = openAt(index = 5)

        val top = state.layoutInfo.visibleItemsInfo.maxBy { it.index }
        assertEquals(5, top.index)
        assertEquals(state.layoutInfo.viewportEndOffset, top.offset + top.size)
    }

    @Test
    fun theNewestMessageStaysAtTheBottomWhenAllUnreadOnesFit() = runComposeUiTest {
        val state = openAt(index = 2)

        assertEquals(0, state.firstVisibleItemIndex)
        assertEquals(0, state.firstVisibleItemScrollOffset)
    }

    /** Four and a bit messages fit the list. */
    private fun ComposeUiTest.openAt(index: Int): LazyListState {
        val state = LazyListState()
        lateinit var scope: CoroutineScope
        setContent {
            scope = rememberCoroutineScope()
            LazyColumn(Modifier.height(450.dp), state, PaddingValues(bottom = 24.dp), reverseLayout = true) {
                items(20) { Box(Modifier.fillMaxWidth().height(100.dp)) }
            }
        }
        runOnIdle { scope.launch { state.scrollToFirstUnread(index) } }
        waitForIdle()
        return state
    }
}
