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
package org.meshtastic.feature.node.detail

import kotlinx.coroutines.CoroutineScope
import org.meshtastic.core.model.Node
import org.meshtastic.core.repository.NoopPlatformAnalytics
import org.meshtastic.core.testing.node.FakeNodeRepository
import org.meshtastic.core.testing.radio.FakeRadioController
import org.meshtastic.core.testing.radio.keyVerificationControllerFor
import org.meshtastic.core.ui.util.AlertManager
import org.meshtastic.core.ui.util.SnackbarManager

/** Records each node action instead of raising an alert or touching the radio. */
@Suppress("TooManyFunctions")
class FakeNodeManagementActions :
    NodeManagementActions(
        nodeRepository = FakeNodeRepository(),
        radioController = FakeRadioController(),
        alertManager = AlertManager(),
        analytics = NoopPlatformAnalytics(),
        snackbarManager = SnackbarManager(),
        keyVerification = keyVerificationControllerFor(),
    ) {
    data class RemoveRequest(val node: Node, val onAfterRemove: () -> Unit)

    val removeRequests = mutableListOf<RemoveRequest>()
    val removeNodesRequests = mutableListOf<List<Node>>()
    val removedNodeNums = mutableListOf<Int>()
    val ignoreRequests = mutableListOf<Node>()
    val ignored = mutableListOf<Pair<Int, Boolean>>()
    val muteRequests = mutableListOf<Node>()
    val mutedToggles = mutableListOf<Int>()
    val favoriteRequests = mutableListOf<Node>()
    val favorited = mutableListOf<Pair<Int, Boolean>>()
    val notes = mutableListOf<Pair<Int, String>>()
    val displayNames = mutableListOf<Pair<Int, String>>()

    override fun requestRemoveNode(scope: CoroutineScope, node: Node, onAfterRemove: () -> Unit) {
        removeRequests += RemoveRequest(node, onAfterRemove)
    }

    override fun requestRemoveNodes(scope: CoroutineScope, nodes: List<Node>) {
        removeNodesRequests += nodes
    }

    override suspend fun removeNode(nodeNum: Int) {
        removedNodeNums += nodeNum
    }

    override fun requestIgnoreNode(scope: CoroutineScope, node: Node) {
        ignoreRequests += node
    }

    override suspend fun setIgnored(nodeNum: Int, ignored: Boolean) {
        this.ignored += nodeNum to ignored
    }

    override fun requestMuteNode(scope: CoroutineScope, node: Node) {
        muteRequests += node
    }

    override suspend fun toggleMuted(nodeNum: Int) {
        mutedToggles += nodeNum
    }

    override fun requestFavoriteNode(scope: CoroutineScope, node: Node) {
        favoriteRequests += node
    }

    override suspend fun setFavorite(nodeNum: Int, favorite: Boolean) {
        favorited += nodeNum to favorite
    }

    override suspend fun setNodeNotes(nodeNum: Int, notes: String) {
        this.notes += nodeNum to notes
    }

    override suspend fun setNodeDisplayName(nodeNum: Int, displayName: String) {
        displayNames += nodeNum to displayName
    }
}
