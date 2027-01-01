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
package org.meshtastic.feature.map.navigation

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.navigation3.runtime.NavBackStack
import androidx.navigation3.runtime.NavKey
import androidx.navigation3.runtime.entryProvider
import org.meshtastic.core.navigation.MapRoute
import org.meshtastic.core.navigation.NodesRoute
import org.meshtastic.core.ui.component.MeshtasticNavDisplay
import org.meshtastic.core.ui.util.LocalMapMainScreenProvider
import kotlin.test.Test
import kotlin.test.assertEquals

@OptIn(ExperimentalTestApi::class)
class MapGraphNavigationTest {

    @Test
    fun mapRouteForwardsWaypointAndSitePlannerNode() = runComposeUiTest {
        val route = MapRoute.Map(waypointId = 42, sitePlannerNodeNum = 8675309)
        var receivedWaypointId: Int? = null
        var receivedSitePlannerNodeNum: Int? = null

        setContent {
            val backStack = remember { NavBackStack<NavKey>(route) }
            CompositionLocalProvider(
                LocalMapMainScreenProvider provides
                    { _, _, waypointId, sitePlannerNodeNum, _, _ ->
                        SideEffect {
                            receivedWaypointId = waypointId
                            receivedSitePlannerNodeNum = sitePlannerNodeNum
                        }
                    },
            ) {
                MeshtasticNavDisplay(
                    backStack = backStack,
                    entryProvider = entryProvider<NavKey> { mapGraph(backStack) },
                )
            }
        }

        waitForIdle()
        runOnIdle {
            assertEquals(route.waypointId, receivedWaypointId)
            assertEquals(route.sitePlannerNodeNum, receivedSitePlannerNodeNum)
        }
    }

    @Test
    fun mapRouteEffectRestartsWhenEntryReturnsFromBackStack() = runComposeUiTest {
        val route = MapRoute.Map(sitePlannerNodeNum = 8675309)
        lateinit var backStack: NavBackStack<NavKey>
        var effectStarts = 0
        var disposals = 0

        setContent {
            backStack = remember { NavBackStack<NavKey>(route) }
            CompositionLocalProvider(
                LocalMapMainScreenProvider provides
                    { _, _, _, sitePlannerNodeNum, _, _ ->
                        LaunchedEffect(sitePlannerNodeNum) { effectStarts += 1 }
                        DisposableEffect(Unit) { onDispose { disposals += 1 } }
                    },
            ) {
                MeshtasticNavDisplay(
                    backStack = backStack,
                    entryProvider =
                    entryProvider<NavKey> {
                        mapGraph(backStack)
                        // MapRoute has no list-pane metadata, so the adaptive strategy cannot pair it with the
                        // detail.
                        entry<NodesRoute.NodeDetail> {}
                    },
                )
            }
        }

        waitForIdle()
        runOnIdle {
            assertEquals(1, effectStarts)
            assertEquals(0, disposals)
            backStack.add(NodesRoute.NodeDetail(destNum = 11))
        }

        waitForIdle()
        runOnIdle {
            assertEquals(1, disposals)
            backStack.removeLastOrNull()
        }

        waitForIdle()
        runOnIdle {
            assertEquals(2, effectStarts)
            assertEquals(1, disposals)
        }
    }
}
