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

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AlertDialogDefaults
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ProvideTextStyle
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource
import org.meshtastic.core.resources.Res
import org.meshtastic.core.resources.a11y_dialog
import org.meshtastic.core.resources.cancel
import org.meshtastic.core.resources.okay
import org.meshtastic.core.ui.theme.link
import org.meshtastic.core.ui.util.LocalDialogHost
import org.meshtastic.core.ui.util.LocalTvMode
import org.meshtastic.core.ui.util.annotatedStringFromHtml
import org.meshtastic.core.ui.util.requestFocusAfterLayout

/** The confirm and dismiss buttons of a [MeshtasticDialog], for tests that cannot match their resolved labels. */
const val DIALOG_CONFIRM_BUTTON_TAG = "dialog_confirm_button"
const val DIALOG_DISMISS_BUTTON_TAG = "dialog_dismiss_button"

/**
 * A comprehensive and flexible dialog component for the Meshtastic application.
 *
 * @param modifier Modifier for the dialog.
 * @param title The title text of the dialog.
 * @param titleRes The title string resource of the dialog.
 * @param message Optional plain text message.
 * @param messageRes Optional string resource message.
 * @param messageColor Optional color for the plain text message; [Color.Unspecified] uses the default text color.
 * @param html Optional HTML formatted message.
 * @param icon Optional leading icon.
 * @param text Optional custom composable content for the body.
 * @param confirmText Text for the confirmation button.
 * @param confirmTextRes String resource for the confirmation button.
 * @param onConfirm Callback for the confirmation button.
 * @param dismissText Text for the dismiss button.
 * @param dismissTextRes String resource for the dismiss button.
 * @param onDismiss Callback for when the dialog is dismissed or the dismiss button is clicked.
 * @param choices If provided, displays a list of buttons instead of the standard confirm/dismiss actions.
 * @param dismissable Whether the dialog can be dismissed by clicking outside or pressing back.
 */
@Composable
@Suppress("LongMethod", "CyclomaticComplexMethod")
fun MeshtasticDialog(
    modifier: Modifier = Modifier,
    title: String? = null,
    titleRes: StringResource? = null,
    message: String? = null,
    messageRes: StringResource? = null,
    messageColor: Color = Color.Unspecified,
    html: String? = null,
    icon: ImageVector? = null,
    text: @Composable (() -> Unit)? = null,
    confirmText: String? = null,
    confirmTextRes: StringResource? = null,
    onConfirm: (() -> Unit)? = null,
    dismissText: String? = null,
    dismissTextRes: StringResource? = null,
    onDismiss: (() -> Unit)? = null,
    choices: Map<String, () -> Unit> = emptyMap(),
    dismissable: Boolean = true,
) {
    val titleText = title ?: titleRes?.let { stringResource(it) } ?: ""
    val messageText = message ?: messageRes?.let { stringResource(it) }
    val confirmButtonText = confirmText ?: confirmTextRes?.let { stringResource(it) }
    val dismissButtonText = dismissText ?: dismissTextRes?.let { stringResource(it) }

    val htmlAnnotated = html?.let {
        annotatedStringFromHtml(
            it,
            linkStyles =
            TextLinkStyles(
                style =
                SpanStyle(
                    textDecoration = TextDecoration.Underline,
                    fontStyle = FontStyle.Italic,
                    color = MaterialTheme.colorScheme.link,
                ),
            ),
        )
    }

    // A remote has no pointer: open on the safe button, so the first press can never land on a destructive confirm.
    val tvMode = LocalTvMode.current
    val initialFocus = remember { FocusRequester() }
    val showDismiss = choices.isEmpty() && onDismiss != null

    val iconSlot: @Composable () -> Unit = { icon?.let { Icon(it, contentDescription = null) } }
    val dismissSlot: @Composable () -> Unit = {
        if (showDismiss) {
            TextButton(
                onClick = onDismiss,
                modifier =
                Modifier.padding(horizontal = 16.dp)
                    .testTag(DIALOG_DISMISS_BUTTON_TAG)
                    .then(if (tvMode) Modifier.focusRequester(initialFocus) else Modifier),
                colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.onSurface),
            ) {
                Text(text = dismissButtonText ?: stringResource(Res.string.cancel))
            }
            if (tvMode) LaunchedEffect(Unit) { initialFocus.requestFocusAfterLayout() }
        }
    }
    val confirmSlot: @Composable () -> Unit = {
        if (choices.isEmpty() && onConfirm != null) {
            val focusConfirm = tvMode && !showDismiss
            TextButton(
                onClick = onConfirm,
                modifier =
                Modifier.padding(horizontal = 16.dp)
                    .testTag(DIALOG_CONFIRM_BUTTON_TAG)
                    .then(if (focusConfirm) Modifier.focusRequester(initialFocus) else Modifier),
                colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.onSurface),
            ) {
                Text(text = confirmButtonText ?: stringResource(Res.string.okay))
            }
            if (focusConfirm) LaunchedEffect(Unit) { initialFocus.requestFocusAfterLayout() }
        }
    }
    val titleSlot: @Composable () -> Unit = {
        Text(
            text = titleText,
            modifier = Modifier.fillMaxWidth(),
            textAlign = TextAlign.Center,
            style = MaterialTheme.typography.headlineSmallEmphasized,
        )
    }
    val textSlot: @Composable () -> Unit = {
        Column(modifier = if (choices.isNotEmpty()) Modifier.verticalScroll(rememberScrollState()) else Modifier) {
            if (text != null) {
                text()
            } else if (htmlAnnotated != null) {
                Text(text = htmlAnnotated)
            } else if (messageText != null) {
                Text(text = messageText, color = messageColor)
            }

            if (choices.isNotEmpty()) {
                Column(modifier = Modifier.padding(top = 16.dp)) {
                    choices.forEach { (choice, action) ->
                        Button(
                            modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                            onClick = {
                                action()
                                onDismiss?.invoke()
                            },
                        ) {
                            Text(text = choice)
                        }
                    }
                }
            }
        }
    }

    val onDismissRequest = { if (dismissable) onDismiss?.invoke() }
    val host = LocalDialogHost.current
    if (host == null) {
        AlertDialog(
            onDismissRequest = onDismissRequest,
            modifier = modifier,
            icon = iconSlot,
            dismissButton = dismissSlot,
            confirmButton = confirmSlot,
            title = titleSlot,
            text = textSlot,
        )
    } else {
        host(
            onDismissRequest,
            DialogProperties(dismissOnBackPress = dismissable, dismissOnClickOutside = dismissable),
        ) {
            AlertDialogSurface(
                modifier = if (titleText.isEmpty()) modifier else modifier.semantics { paneTitle = titleText },
                icon = iconSlot,
                title = titleSlot,
                text = textSlot,
                buttons = {
                    dismissSlot()
                    confirmSlot()
                },
            )
        }
    }
}

/** A [Dialog] whose window [LocalDialogHost] opens when the shell provides one. */
@Composable
fun MeshtasticDialogWindow(
    onDismissRequest: () -> Unit,
    properties: DialogProperties = DialogProperties(),
    content: @Composable () -> Unit,
) {
    val host = LocalDialogHost.current
    if (host == null) {
        Dialog(onDismissRequest = onDismissRequest, properties = properties, content = content)
    } else {
        host(onDismissRequest, properties, content)
    }
}

/** Material's [AlertDialog] with its own slots, in a window [LocalDialogHost] opens when the shell provides one. */
@Composable
fun MeshtasticAlertDialog(
    onDismissRequest: () -> Unit,
    confirmButton: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    dismissButton: (@Composable () -> Unit)? = null,
    icon: (@Composable () -> Unit)? = null,
    title: (@Composable () -> Unit)? = null,
    text: (@Composable () -> Unit)? = null,
    properties: DialogProperties = DialogProperties(),
) {
    val host = LocalDialogHost.current
    if (host == null) {
        AlertDialog(
            onDismissRequest = onDismissRequest,
            confirmButton = confirmButton,
            modifier = modifier,
            dismissButton = dismissButton,
            icon = icon,
            title = title,
            text = text,
            properties = properties,
        )
    } else {
        val dialogPaneTitle = stringResource(Res.string.a11y_dialog)
        host(onDismissRequest, properties) {
            AlertDialogSurface(
                modifier = modifier.semantics { paneTitle = dialogPaneTitle },
                icon = icon,
                title = title,
                text = text,
                buttons = {
                    dismissButton?.invoke()
                    confirmButton()
                },
            )
        }
    }
}

/** Material's alert dialog layout, for a window [LocalDialogHost] opens in place of [AlertDialog]'s own. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AlertDialogSurface(
    icon: (@Composable () -> Unit)?,
    title: (@Composable () -> Unit)?,
    text: (@Composable () -> Unit)?,
    modifier: Modifier = Modifier,
    buttons: @Composable () -> Unit,
) {
    Surface(
        modifier = modifier.widthIn(min = DialogMinWidth, max = DialogMaxWidth),
        shape = AlertDialogDefaults.shape,
        color = AlertDialogDefaults.containerColor,
        tonalElevation = AlertDialogDefaults.TonalElevation,
    ) {
        Column(modifier = Modifier.padding(24.dp)) {
            icon?.let {
                CompositionLocalProvider(LocalContentColor provides AlertDialogDefaults.iconContentColor) {
                    Box(Modifier.padding(bottom = 16.dp).align(Alignment.CenterHorizontally)) { it() }
                }
            }
            title?.let {
                val alignment = if (icon == null) Alignment.Start else Alignment.CenterHorizontally
                CompositionLocalProvider(LocalContentColor provides AlertDialogDefaults.titleContentColor) {
                    ProvideTextStyle(MaterialTheme.typography.headlineSmall) {
                        Box(Modifier.padding(bottom = 16.dp).align(alignment)) { it() }
                    }
                }
            }
            text?.let {
                CompositionLocalProvider(LocalContentColor provides AlertDialogDefaults.textContentColor) {
                    ProvideTextStyle(MaterialTheme.typography.bodyMedium) {
                        Box(Modifier.weight(1f, fill = false).padding(bottom = 24.dp)) { it() }
                    }
                }
            }
            FlowRow(
                modifier = Modifier.align(Alignment.End),
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                CompositionLocalProvider(LocalContentColor provides MaterialTheme.colorScheme.primary) {
                    ProvideTextStyle(MaterialTheme.typography.labelLarge) { buttons() }
                }
            }
        }
    }
}

private val DialogMinWidth = 280.dp
private val DialogMaxWidth = 560.dp

/** A simplified [MeshtasticDialog] using only string resources. */
@Composable
fun MeshtasticResourceDialog(
    modifier: Modifier = Modifier,
    titleRes: StringResource,
    messageRes: StringResource,
    confirmTextRes: StringResource? = null,
    dismissTextRes: StringResource? = null,
    onConfirm: (() -> Unit)? = null,
    onDismiss: (() -> Unit)? = null,
    dismissable: Boolean = true,
) {
    MeshtasticDialog(
        modifier = modifier,
        titleRes = titleRes,
        messageRes = messageRes,
        confirmTextRes = confirmTextRes,
        dismissTextRes = dismissTextRes,
        onConfirm = onConfirm,
        onDismiss = onDismiss,
        dismissable = dismissable,
    )
}

/** A simplified [MeshtasticDialog] using a title resource and a plain text message. */
@Composable
fun MeshtasticTextDialog(
    modifier: Modifier = Modifier,
    titleRes: StringResource,
    message: String,
    confirmTextRes: StringResource? = null,
    dismissTextRes: StringResource? = null,
    onConfirm: (() -> Unit)? = null,
    onDismiss: (() -> Unit)? = null,
    dismissable: Boolean = true,
) {
    MeshtasticDialog(
        modifier = modifier,
        titleRes = titleRes,
        message = message,
        confirmTextRes = confirmTextRes,
        dismissTextRes = dismissTextRes,
        onConfirm = onConfirm,
        onDismiss = onDismiss,
        dismissable = dismissable,
    )
}
