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

/*
 * Copyright (c) $YEAR Meshtastic LLC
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

package org.meshtastic.screenshots.feature

import org.meshtastic.core.resources.Res
import org.meshtastic.core.resources.error
import org.meshtastic.core.resources.message_routing_error_max_retransmit
import org.meshtastic.core.resources.message_routing_error_max_retransmit_detail
import org.meshtastic.core.ui.theme.AppThemePreviewWrapper
import org.meshtastic.feature.messaging.DeliveryInfo
import org.meshtastic.feature.messaging.EditQuickChatDialogPreview
import org.meshtastic.feature.messaging.MessageInputPreview
import org.meshtastic.feature.messaging.QuickChatItemPreview
import org.meshtastic.feature.messaging.RetiredChannelNoticePreview
import org.meshtastic.feature.messaging.component.MessageActionsChannelKeyPreview
import org.meshtastic.feature.messaging.component.MessageActionsContentPreview
import org.meshtastic.feature.messaging.component.MessageItemChannelKeyPreview
import org.meshtastic.feature.messaging.component.MessageItemGroupedRunPreview
import org.meshtastic.feature.messaging.component.MessageItemMarkdownPreview
import org.meshtastic.feature.messaging.component.MessageItemSignedPreview
import org.meshtastic.feature.messaging.component.MessageItemStatusStatesPreview
import org.meshtastic.feature.messaging.component.MessageSearchBarPreview
import org.meshtastic.feature.messaging.component.ReactionItemPreview
import org.meshtastic.feature.messaging.ui.contact.ContactItemArchivedPreview
import org.meshtastic.screenshots.LightDark
import org.meshtastic.screenshots.Variant
import org.meshtastic.screenshots.capture
import kotlin.test.Test

class MessagingScreenshotTests {
    @Test
    fun screenshotQuickChatItem() =
        capture("MessagingScreenshotTests/ScreenshotQuickChatItem", LightDark) { QuickChatItemPreview() }

    @Test
    fun screenshotEditQuickChatDialog() =
        capture("MessagingScreenshotTests/ScreenshotEditQuickChatDialog", LightDark) { EditQuickChatDialogPreview() }

    @Test
    fun screenshotMessageInput() =
        capture("MessagingScreenshotTests/ScreenshotMessageInput", LightDark) { MessageInputPreview() }

    @Test
    fun screenshotMessageInputRtl() =
        capture("MessagingScreenshotTests/ScreenshotMessageInputRtl", listOf(Variant("Rtl", rtl = true))) {
            MessageInputPreview()
        }

    @Test
    fun screenshotRetiredChannelNotice() =
        capture("MessagingScreenshotTests/ScreenshotRetiredChannelNotice", LightDark) { RetiredChannelNoticePreview() }

    @Test
    fun screenshotContactItemArchived() =
        capture("MessagingScreenshotTests/ScreenshotContactItemArchived", LightDark) { ContactItemArchivedPreview() }

    @Test
    fun screenshotReactionItem() =
        capture("MessagingScreenshotTests/ScreenshotReactionItem", LightDark) { ReactionItemPreview() }

    @Test
    fun screenshotMessageSearchBar() =
        capture("MessagingScreenshotTests/ScreenshotMessageSearchBar", LightDark) { MessageSearchBarPreview() }

    @Test
    fun screenshotMessageItemSigned() =
        capture("MessagingScreenshotTests/ScreenshotMessageItemSigned", LightDark) { MessageItemSignedPreview() }

    @Test
    fun screenshotMessageItemChannelKey() =
        capture("MessagingScreenshotTests/ScreenshotMessageItemChannelKey", LightDark) {
            MessageItemChannelKeyPreview()
        }

    @Test
    fun screenshotMessageActionsChannelKey() =
        capture("MessagingScreenshotTests/ScreenshotMessageActionsChannelKey", LightDark) {
            MessageActionsChannelKeyPreview()
        }

    @Test
    fun screenshotMessageItemStatusStates() =
        capture("MessagingScreenshotTests/ScreenshotMessageItemStatusStates", LightDark) {
            MessageItemStatusStatesPreview()
        }

    @Test
    fun screenshotMessageStatusFailureDetails() = capture(
        "MessagingScreenshotTests/ScreenshotMessageStatusFailureDetails",
        LightDark,
        wrapper = AppThemePreviewWrapper(),
    ) {
        DeliveryInfo(
            title = Res.string.error,
            text = Res.string.message_routing_error_max_retransmit,
            detail = Res.string.message_routing_error_max_retransmit_detail,
            resendOption = true,
        )
    }

    @Test
    fun screenshotMessageItemMarkdown() =
        capture("MessagingScreenshotTests/ScreenshotMessageItemMarkdown", LightDark) { MessageItemMarkdownPreview() }

    @Test
    fun screenshotMessageItemGroupedRun() =
        capture("MessagingScreenshotTests/ScreenshotMessageItemGroupedRun", LightDark) {
            MessageItemGroupedRunPreview()
        }

    @Test
    fun screenshotMessageActionsNarrow() = capture(
        "MessagingScreenshotTests/ScreenshotMessageActionsNarrow",
        listOf(Variant("MessageActions - narrow sheet", widthDp = 320)),
    ) {
        MessageActionsContentPreview()
    }

    // Accessibility: largest Android font scale must not clip chips, reactions, or the composer.
    @Test
    fun screenshotMessageItemSignedLargeFont() = capture(
        "MessagingScreenshotTests/ScreenshotMessageItemSignedLargeFont",
        listOf(Variant("MessageItemSigned - font scale 2x", widthDp = 411, fontScale = 2.0f)),
    ) {
        MessageItemSignedPreview()
    }

    @Test
    fun screenshotMessageItemGroupedRunLargeFont() = capture(
        "MessagingScreenshotTests/ScreenshotMessageItemGroupedRunLargeFont",
        listOf(Variant("MessageItemGroupedRun - font scale 2x", widthDp = 411, fontScale = 2.0f)),
    ) {
        MessageItemGroupedRunPreview()
    }

    @Test
    fun screenshotReactionItemLargeFont() = capture(
        "MessagingScreenshotTests/ScreenshotReactionItemLargeFont",
        listOf(Variant("ReactionItem - font scale 2x", widthDp = 411, fontScale = 2.0f)),
    ) {
        ReactionItemPreview()
    }

    @Test
    fun screenshotMessageInputLargeFont() = capture(
        "MessagingScreenshotTests/ScreenshotMessageInputLargeFont",
        listOf(Variant("MessageInput - font scale 2x", widthDp = 411, fontScale = 2.0f)),
    ) {
        MessageInputPreview()
    }
}
