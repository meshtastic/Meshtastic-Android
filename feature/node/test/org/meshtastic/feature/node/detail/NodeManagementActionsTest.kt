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

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.meshtastic.core.model.MAX_DISPLAY_NAME_BYTES
import org.meshtastic.core.model.Node
import org.meshtastic.core.repository.LocalNodeUnavailableException
import org.meshtastic.core.repository.NoopPlatformAnalytics
import org.meshtastic.core.repository.RadioController
import org.meshtastic.core.repository.RadioRequestRejectedException
import org.meshtastic.core.resources.Res
import org.meshtastic.core.resources.remove
import org.meshtastic.core.resources.remove_node_text
import org.meshtastic.core.testing.node.FakeNodeRepository
import org.meshtastic.core.testing.radio.FakeKeyVerifier
import org.meshtastic.core.testing.radio.FakeRadioController
import org.meshtastic.core.testing.radio.keyVerificationControllerFor
import org.meshtastic.core.ui.util.AlertManager
import org.meshtastic.proto.User
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class NodeManagementActionsTest {

    private val nodeRepository = FakeNodeRepository()
    private val radioController = FakeRadioController()
    private val alertManager = AlertManager()
    private val snackbarManager = RecordingSnackbarManager()
    private val testDispatcher = StandardTestDispatcher()
    private val testScope = TestScope(testDispatcher)
    private val resolveUiText = resolveNodeRequestFailureUiText
    private val analytics = NoopPlatformAnalytics()

    private val verifier = FakeKeyVerifier()
    private val actions = actionsWith(radioController, alertManager)

    @BeforeTest
    fun setUp() {
        nodeRepository.setNodes(emptyList())
        snackbarManager.messages.clear()
    }

    @Test
    fun `verifying a key without a radio says so`() = runTest {
        verifier.ready = false

        actions.requestVerifyKey(this, Node(num = 123))
        runCurrent()

        assertEquals(1, snackbarManager.messages.size)
    }

    private fun actionsWith(radio: RadioController, alerts: AlertManager) = NodeManagementActions(
        nodeRepository = nodeRepository,
        radioController = radio,
        alertManager = alerts,
        analytics = analytics,
        snackbarManager = snackbarManager,
        keyVerification = keyVerificationControllerFor(verifier),
        resolveUiText = resolveUiText,
    )

    @Test
    fun requestRemoveNode_shows_confirmation_alert() {
        val node = Node(num = 123, user = User.Builder().also { wb -> wb.long_name = "Test Node" }.build())

        actions.requestRemoveNode(testScope, node)

        val alert = alertManager.currentAlert.value
        assertEquals(Res.string.remove, alert?.titleRes)
        assertEquals(Res.string.remove_node_text, alert?.messageRes)
    }

    @Test
    fun requestRemoveNode_invokes_onAfterRemove_when_user_confirms() {
        val realAlertManager = AlertManager()
        val actionsWithRealAlert = actionsWith(radioController, realAlertManager)
        val node = Node(num = 123, user = User.Builder().also { wb -> wb.long_name = "Test Node" }.build())
        var afterRemoveCalled = false

        actionsWithRealAlert.requestRemoveNode(testScope, node) { afterRemoveCalled = true }
        realAlertManager.currentAlert.value?.onConfirm?.invoke()
        testScope.runCurrent()

        assertTrue(afterRemoveCalled)
    }

    @Test
    fun requestRemoveNodes_removes_every_node_after_one_confirmation() {
        val realAlertManager = AlertManager()
        val actionsWithRealAlert = actionsWith(radioController, realAlertManager)
        val nodes = listOf(1, 2, 3).map { Node(num = it) }
        nodeRepository.setNodes(nodes + Node(num = 4))

        actionsWithRealAlert.requestRemoveNodes(testScope, nodes)
        realAlertManager.currentAlert.value?.onConfirm?.invoke()
        testScope.runCurrent()

        assertEquals(setOf(4), nodeRepository.nodeDBbyNum.value.keys)
    }

    @Test
    fun requestRemoveNode_success_callback_failure_is_not_reported_as_radio_rejection() {
        val realAlertManager = AlertManager()
        val actionsWithRealAlert = actionsWith(radioController, realAlertManager)
        val node = Node(num = 123, user = User.Builder().also { wb -> wb.long_name = "Test Node" }.build())
        nodeRepository.setNodes(listOf(node))

        actionsWithRealAlert.requestRemoveNode(testScope, node) { throw RadioRequestRejectedException("callback") }
        realAlertManager.currentAlert.value?.onConfirm?.invoke()
        testScope.runCurrent()

        assertTrue(snackbarManager.messages.isEmpty())
    }

    @Test
    fun requestRemoveNode_rejection_keeps_success_callback_pending_and_surfaces_feedback() {
        val rejectedRadio =
            FakeRadioController().apply { removeByNodenumFailure = RadioRequestRejectedException("Remove node") }
        val realAlertManager = AlertManager()
        val rejectedActions = actionsWith(rejectedRadio, realAlertManager)
        val node = Node(num = 123, user = User.Builder().also { wb -> wb.long_name = "Test Node" }.build())
        var afterRemoveCalled = false
        nodeRepository.setNodes(listOf(node))

        rejectedActions.requestRemoveNode(testScope, node) { afterRemoveCalled = true }
        realAlertManager.currentAlert.value?.onConfirm?.invoke()
        testScope.runCurrent()

        assertFalse(afterRemoveCalled)
        assertEquals(listOf(123), rejectedRadio.removedNodeNums)
        assertEquals(node, nodeRepository.nodeDBbyNum.value[123])
        assertEquals(listOf(NODE_REQUEST_SEND_FAILED_TEXT), snackbarManager.messages)
    }

    @Test
    fun requestRemoveNode_local_node_loss_keeps_success_callback_pending_and_surfaces_feedback() {
        val unavailableRadio =
            FakeRadioController().apply { removeByNodenumFailure = LocalNodeUnavailableException("Remove node") }
        val realAlertManager = AlertManager()
        val unavailableActions = actionsWith(unavailableRadio, realAlertManager)
        val node = Node(num = 123, user = User.Builder().also { wb -> wb.long_name = "Test Node" }.build())
        var afterRemoveCalled = false
        nodeRepository.setNodes(listOf(node))

        unavailableActions.requestRemoveNode(testScope, node) { afterRemoveCalled = true }
        realAlertManager.currentAlert.value?.onConfirm?.invoke()
        testScope.runCurrent()

        assertFalse(afterRemoveCalled)
        assertEquals(listOf(123), unavailableRadio.removedNodeNums)
        assertEquals(node, nodeRepository.nodeDBbyNum.value[123])
        assertEquals(listOf(NODE_REQUEST_SEND_FAILED_TEXT), snackbarManager.messages)
    }

    @Test
    fun setNodeDisplayName_trims_and_stores_the_name() = runTest {
        nodeRepository.setNodes(listOf(Node(num = 123)))

        actions.setNodeDisplayName(123, "  Mine  ")

        assertEquals("Mine", nodeRepository.nodeDBbyNum.value[123]?.displayName)
    }

    @Test
    fun setNodeDisplayName_blank_input_clears_the_name() = runTest {
        nodeRepository.setNodes(listOf(Node(num = 123, displayName = "Mine")))

        actions.setNodeDisplayName(123, "   ")

        assertEquals("", nodeRepository.nodeDBbyNum.value[123]?.displayName)
    }

    @Test
    fun setNodeDisplayName_clamps_to_the_long_name_byte_cap() = runTest {
        nodeRepository.setNodes(listOf(Node(num = 123)))

        actions.setNodeDisplayName(123, "a".repeat(MAX_DISPLAY_NAME_BYTES + 10))

        val stored = nodeRepository.nodeDBbyNum.value[123]?.displayName.orEmpty()
        assertEquals(MAX_DISPLAY_NAME_BYTES, stored.encodeToByteArray().size)
    }

    @Test
    fun setNodeDisplayName_never_splits_a_multibyte_character_at_the_cap() = runTest {
        nodeRepository.setNodes(listOf(Node(num = 123)))

        actions.setNodeDisplayName(123, "é".repeat(MAX_DISPLAY_NAME_BYTES))

        val stored = nodeRepository.nodeDBbyNum.value[123]?.displayName.orEmpty()
        assertEquals("é".repeat(MAX_DISPLAY_NAME_BYTES / 2), stored)
    }

    @Test
    fun setNodeDisplayName_attempts_the_write_and_swallows_repository_failure() = runTest {
        val failing = FakeNodeRepository().apply { setNodeDisplayNameFailure = IllegalStateException("db closed") }
        val failingActions =
            NodeManagementActions(
                nodeRepository = failing,
                radioController = radioController,
                alertManager = alertManager,
                analytics = analytics,
                snackbarManager = snackbarManager,
                keyVerification = keyVerificationControllerFor(verifier),
                resolveUiText = resolveUiText,
            )

        failingActions.setNodeDisplayName(123, "Mine")

        assertEquals(listOf(123 to "Mine"), failing.displayNameSets)
    }
}
