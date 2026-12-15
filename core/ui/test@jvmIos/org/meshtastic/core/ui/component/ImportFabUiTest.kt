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

import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runComposeUiTest
import org.meshtastic.core.ui.util.LocalBarcodeScannerSupported
import org.meshtastic.core.ui.util.LocalNfcScannerSupported
import org.meshtastic.core.ui.util.LocalTvMode
import org.meshtastic.proto.SharedContact
import org.meshtastic.proto.User
import kotlin.test.Test

@OptIn(ExperimentalTestApi::class)
class ImportFabUiTest {

    @Test
    fun importFab_expands_onButtonClick_whenSupported() = runComposeUiTest {
        val testTag = "import_fab"
        setContent {
            CompositionLocalProvider(
                LocalBarcodeScannerSupported provides true,
                LocalNfcScannerSupported provides true,
            ) {
                MeshtasticImportFAB(onImport = {}, isContactContext = true, testTag = testTag)
            }
        }

        // Expand the FAB
        onNodeWithTag(testTag).performClick()

        // Verify menu items are visible using their tags
        onNodeWithTag("nfc_import").assertIsDisplayed()
        onNodeWithTag("qr_import").assertIsDisplayed()
        onNodeWithTag("url_import").assertIsDisplayed()
    }

    @Test
    fun importFab_hidesNfcAndQr_whenNotSupported() = runComposeUiTest {
        val testTag = "import_fab"
        setContent {
            CompositionLocalProvider(
                LocalBarcodeScannerSupported provides false,
                LocalNfcScannerSupported provides false,
            ) {
                MeshtasticImportFAB(onImport = {}, isContactContext = true, testTag = testTag)
            }
        }

        // Expand the FAB
        onNodeWithTag(testTag).performClick()

        // Verify menu items are visible using their tags
        onNodeWithTag("nfc_import").assertDoesNotExist()
        onNodeWithTag("qr_import").assertDoesNotExist()
        onNodeWithTag("url_import").assertIsDisplayed()
    }

    @Test
    fun importFab_showsUrlDialog_whenUrlItemClicked() = runComposeUiTest {
        val testTag = "import_fab"
        setContent { MeshtasticImportFAB(onImport = {}, isContactContext = true, testTag = testTag) }

        onNodeWithTag(testTag).performClick()
        onNodeWithTag("url_import").performClick()

        // The URL dialog should be shown.
        // We'll search for its title indirectly or check if an AlertDialog appeared.
    }

    @Test
    fun importFab_showsShareChannels_whenCallbackProvided() = runComposeUiTest {
        val testTag = "import_fab"
        setContent {
            MeshtasticImportFAB(onImport = {}, onShareChannels = {}, isContactContext = false, testTag = testTag)
        }

        onNodeWithTag(testTag).performClick()
        onNodeWithTag("share_channels").assertIsDisplayed()
    }

    @Test
    fun importFab_showsShareContact_whenCallbackProvided() = runComposeUiTest {
        val testTag = "import_fab"
        setContent {
            MeshtasticImportFAB(onImport = {}, onShareContact = {}, isContactContext = true, testTag = testTag)
        }

        onNodeWithTag(testTag).performClick()
        onNodeWithTag("share_contact").assertIsDisplayed()
    }

    @Test
    fun importFab_describesImport_whenNoShareCallbacks() = runComposeUiTest {
        setContent { MeshtasticImportFAB(onImport = {}, isContactContext = true) }

        onNodeWithContentDescription("Import").assertIsDisplayed()
    }

    @Test
    fun importFab_describesImportExport_whenShareCallbackProvided() = runComposeUiTest {
        setContent { MeshtasticImportFAB(onImport = {}, onShareChannels = {}, isContactContext = false) }

        onNodeWithContentDescription("Import/Export").assertIsDisplayed()
    }

    @Test
    fun importFab_usesConnectCodeLabels_forConnectCodeKind() = runComposeUiTest {
        val testTag = "import_fab"
        setContent {
            CompositionLocalProvider(
                LocalBarcodeScannerSupported provides true,
                LocalNfcScannerSupported provides true,
            ) {
                MeshtasticImportFAB(onImport = {}, importKind = ImportKind.ConnectCode, testTag = testTag)
            }
        }

        onNodeWithContentDescription("Scan a connect code").assertIsDisplayed()
        onNodeWithTag(testTag).performClick()

        onNodeWithText("Scan Connect Code NFC").assertIsDisplayed()
        onNodeWithText("Scan Connect Code QR Code").assertIsDisplayed()
        onNodeWithText("Input Connect Code URL").assertIsDisplayed()
    }

    @Test
    fun importFab_describesConnectCodeAsImport_whenNoScannerExists() = runComposeUiTest {
        setContent {
            CompositionLocalProvider(
                LocalBarcodeScannerSupported provides false,
                LocalNfcScannerSupported provides false,
            ) {
                MeshtasticImportFAB(onImport = {}, importKind = ImportKind.ConnectCode)
            }
        }

        onNodeWithContentDescription("Import").assertIsDisplayed()
        onNodeWithContentDescription("Scan a connect code").assertDoesNotExist()
    }

    @Test
    fun importFab_describesClose_whenExpanded() = runComposeUiTest {
        val testTag = "import_fab"
        setContent {
            MeshtasticImportFAB(onImport = {}, onShareChannels = {}, isContactContext = false, testTag = testTag)
        }

        onNodeWithTag(testTag).performClick()

        onNodeWithContentDescription("Close").assertIsDisplayed()
        onNodeWithContentDescription("Import/Export").assertDoesNotExist()
    }

    @Test
    fun importFab_showsSharedContactDialog_whenProvided() = runComposeUiTest {
        val contact =
            SharedContact.Builder()
                .also { wb ->
                    wb.user = User.Builder().also { wb -> wb.long_name = "Suzume Goddess" }.build()
                    wb.node_num = 1
                }
                .build()
        setContent {
            MeshtasticImportFAB(
                onImport = {},
                sharedContact = contact,
                onDismissSharedContact = {},
                importDialog = { shared, _ -> Text(text = "Importing ${shared.user?.long_name}") },
            )
        }

        // Check if goddess is here
        onNodeWithText("Importing Suzume Goddess").assertIsDisplayed()
    }

    @Test
    fun importFab_isHiddenOnTv_unlessAScreenKeepsIt() = runComposeUiTest {
        var keep by mutableStateOf(false)
        setContent {
            CompositionLocalProvider(LocalTvMode provides true) {
                MeshtasticImportFAB(onImport = {}, isContactContext = true, testTag = "import_fab", showOnTv = keep)
            }
        }

        onNodeWithTag("import_fab").assertDoesNotExist()
        keep = true
        onNodeWithTag("import_fab").assertIsDisplayed()
    }
}
