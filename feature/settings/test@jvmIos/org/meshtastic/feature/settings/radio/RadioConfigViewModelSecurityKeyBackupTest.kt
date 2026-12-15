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
package org.meshtastic.feature.settings.radio

import kotlinx.coroutines.ExperimentalCoroutinesApi
import okio.ByteString.Companion.encodeUtf8
import org.meshtastic.core.model.Node
import org.meshtastic.core.repository.AdminController
import org.meshtastic.core.repository.StoredSecurityKeys
import org.meshtastic.proto.Config
import org.meshtastic.proto.User
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull

@OptIn(ExperimentalCoroutinesApi::class)
class RadioConfigViewModelSecurityKeyBackupTest : RadioConfigViewModelTestBase() {
    @Test
    fun `backupSecurityKeys refuses to persist empty keys`() = runTest {
        val node = Node(num = 123, user = User.Builder().also { wb -> wb.id = "!123" }.build())
        nodeRepository.setNodes(listOf(node))
        viewModel = createViewModel()

        // Empty SecurityConfig is the fallback before the device's config response arrives — backing it up and later
        // restoring it would wipe the device's real keys with blanks.
        val snackbar = snackbarShown()
        viewModel.backupSecurityKeys(Config.SecurityConfig.Builder().build())
        snackbar.await()

        assertEquals(emptyList(), securityKeyBackupStore.saves)
    }

    @Test
    fun `backupSecurityKeys persists real keys and the node's long name`() = runTest {
        val node =
            Node(
                num = 123,
                user =
                User.Builder()
                    .also { wb ->
                        wb.id = "!123"
                        wb.long_name = "Base Station"
                    }
                    .build(),
            )
        nodeRepository.setNodes(listOf(node))
        viewModel = createViewModel()

        val config =
            Config.SecurityConfig.Builder()
                .also { wb ->
                    wb.public_key = "pub".encodeUtf8()
                    wb.private_key = "priv".encodeUtf8()
                }
                .build()
        val snackbar = snackbarShown()
        viewModel.backupSecurityKeys(config)
        snackbar.await()

        // Pin the exact base64 so a public/private swap or encoding change is caught.
        val saved = securityKeyBackupStore.saves.single()
        assertEquals(123, saved.first)
        assertEquals("cHVi", saved.second.publicKeyBase64)
        assertEquals("cHJpdg==", saved.second.privateKeyBase64)
        assertEquals("Base Station", saved.second.longName)
    }

    @Test
    fun `restoreSecurityKeys is a no-op when no backup exists`() = runTest {
        val node = Node(num = 123, user = User.Builder().also { wb -> wb.id = "!123" }.build())
        nodeRepository.setNodes(listOf(node))
        viewModel = createViewModel()

        val snackbar = snackbarShown()
        viewModel.restoreSecurityKeys()
        snackbar.await()

        assertEquals(0, adminController.callsTo(AdminController::setConfig).size)
    }

    @Test
    fun `restoreSecurityKeys pushes decoded config to the device on success`() = runTest {
        val node = Node(num = 123, user = User.Builder().also { wb -> wb.id = "!123" }.build())
        nodeRepository.setNodes(listOf(node))
        viewModel = createViewModel()

        val stored = StoredSecurityKeys(publicKeyBase64 = "cHVi", privateKeyBase64 = "cHJpdg==", timestamp = 1L)
        val decoded =
            Config.SecurityConfig.Builder()
                .also { wb ->
                    wb.public_key = "pub".encodeUtf8()
                    wb.private_key = "priv".encodeUtf8()
                }
                .build()
        securityKeyBackupStore.put(123, stored)
        importSecurityConfigUseCase.answers[stored] = Result.success(decoded)

        val snackbar = snackbarShown()
        viewModel.restoreSecurityKeys()
        snackbar.await()

        assertContains(
            adminController.callsTo(AdminController::setConfig),
            listOf(123, Config.Builder().also { wb -> wb.security = decoded }.build()),
        )
    }

    @Test
    fun `restoreSecurityKeys from another node number pushes those keys to this node`() = runTest {
        val node = Node(num = 123, user = User.Builder().also { wb -> wb.id = "!123" }.build())
        nodeRepository.setNodes(listOf(node))
        viewModel = createViewModel()

        val stored = StoredSecurityKeys(publicKeyBase64 = "cHVi", privateKeyBase64 = "cHJpdg==", timestamp = 1L)
        val decoded = Config.SecurityConfig.Builder().also { wb -> wb.public_key = "pub".encodeUtf8() }.build()
        securityKeyBackupStore.put(456, stored)
        importSecurityConfigUseCase.answers[stored] = Result.success(decoded)

        val snackbar = snackbarShown()
        viewModel.restoreSecurityKeys(fromNodeNum = 456)
        snackbar.await()

        assertContains(
            adminController.callsTo(AdminController::setConfig),
            listOf(123, Config.Builder().also { wb -> wb.security = decoded }.build()),
        )
    }

    @Test
    fun `securityKeyBackups lists this node first then newest first with known names`() = runTest {
        val node = Node(num = 123, user = User.Builder().also { wb -> wb.id = "!123" }.build())
        val oldSelf =
            Node(
                num = 456,
                user =
                User.Builder()
                    .also { wb ->
                        wb.id = "!456"
                        wb.long_name = "Old Self"
                    }
                    .build(),
            )
        nodeRepository.setNodes(listOf(node, oldSelf))
        viewModel = createViewModel()
        mapOf(
            456 to StoredSecurityKeys("a", "b", timestamp = 3L),
            789 to StoredSecurityKeys("c", "d", timestamp = 5L, longName = "Saved Name"),
            321 to StoredSecurityKeys("g", "h", timestamp = 2L),
            123 to StoredSecurityKeys("e", "f", timestamp = 1L),
        )
            .forEach { (nodeNum, keys) -> securityKeyBackupStore.put(nodeNum, keys) }

        val backups = viewModel.securityKeyBackups()

        assertEquals(listOf(123, 789, 456, 321), backups.map { it.nodeNum })
        assertEquals(listOf(true, false, false, false), backups.map { it.isCurrentNode })
        assertEquals("Saved Name", backups[1].longName)
        assertEquals("Old Self", backups[2].longName)
        assertNull(backups[3].longName)
    }

    @Test
    fun `deleteSecurityKeyBackup removes the backup under the picked node number`() = runTest {
        val node = Node(num = 123, user = User.Builder().also { wb -> wb.id = "!123" }.build())
        nodeRepository.setNodes(listOf(node))
        viewModel = createViewModel()

        val snackbar = snackbarShown()
        viewModel.deleteSecurityKeyBackup(backupNodeNum = 456)
        snackbar.await()

        assertContains(securityKeyBackupStore.deletedNodeNums, 456)
        assertFalse(123 in securityKeyBackupStore.deletedNodeNums)
    }
}
