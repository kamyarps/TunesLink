package com.kamyarps.tuneslink

import android.content.Intent
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import androidx.compose.ui.layout.Layout
import androidx.core.view.WindowCompat
import androidx.core.graphics.get
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlin.math.max


private const val DIALOG_DIM_AMOUNT = 0.32f

@Composable
internal fun TunesLinkModalHost(state: TunesLinkUiState, viewModel: TunesLinkViewModel) {
    val dismissRequested = state.modalPresentation?.dismissRequested == true
    when (val modal = state.modal) {
        null -> Unit
        TunesLinkModal.ManualAddress -> ManualAddressDialog(
            address = state.manualAddress,
            error = state.manualAddressError,
            busy = state.manualResolutionBusy,
            dismissRequested = dismissRequested,
            onDismiss = viewModel::closeModal,
            onDismissComplete = viewModel::completeModalDismiss,
            onAddressChange = viewModel::updateManualAddress,
            onConnect = viewModel::resolveManualAddress,
        )
        is TunesLinkModal.Pairing -> PairingDialog(
            pairing = state.pairing,
            bridge = modal.bridge,
            dismissRequested = dismissRequested,
            onDismiss = viewModel::closeModal,
            onDismissComplete = viewModel::completeModalDismiss,
            onCodeChange = viewModel::updatePairingCode,
            onPair = viewModel::pair,
        )
        TunesLinkModal.ConnectionDetails -> ConnectionDetailsDialog(
            computer = state.bridgeName,
            address = state.bridgeAddress,
            connection = state.connection,
            dismissRequested = dismissRequested,
            onDismiss = viewModel::closeModal,
            onDismissComplete = viewModel::completeModalDismiss,
            onPrivacy = viewModel::showPrivacy,
            onPairAgain = viewModel::pairAgain,
            onTryAgain = viewModel::tryAgain,
            onForgetRequest = viewModel::requestForget,
        )
        TunesLinkModal.Privacy -> PrivacyDialog(
            dismissRequested, viewModel::closeModal, viewModel::completeModalDismiss,
        )
        TunesLinkModal.PcSetup -> PcSetupDialog(
            dismissRequested, viewModel::closeModal, viewModel::completeModalDismiss,
        )
        TunesLinkModal.ForgetConfirmation -> ForgetDialog(
            computer = state.bridgeName,
            error = state.forgetError,
            busy = state.forgetBusy,
            dismissRequested = dismissRequested,
            onDismiss = viewModel::closeModal,
            onDismissComplete = viewModel::completeModalDismiss,
            onForget = viewModel::forget,
        )
    }
}

@Composable
internal fun ConnectionRecoveryDialog(
    availability: ConnectionAvailability,
    dismissRequested: Boolean,
    onDismiss: () -> Unit,
    onPrimary: () -> Unit,
    onChooseAnother: () -> Unit,
    onDismissComplete: () -> Unit,
) {
    TunesLinkAlertDialog(
        onDismiss = onDismiss,
        dismissRequested = dismissRequested,
        onDismissComplete = onDismissComplete,
        title = stringResource(availability.titleRes),
        detail = stringResource(
            availability.detailRes,
            *availability.detailArguments.toTypedArray(),
        ),
        titleIcon = TuneLinkIcons.ErrorOutline,
        titleIconTint = TunesLinkTheme.colors.danger,
        content = {
            TunesLinkTonalAction(
                label = stringResource(R.string.choose_another_computer),
                onClick = onChooseAnother,
                modifier = Modifier.fillMaxWidth(),
                icon = TuneLinkIcons.Computer,
            )
        },
        confirmLabel = availability.primaryLabelRes?.let { stringResource(it) }
            ?: stringResource(R.string.done),
        onConfirm = onPrimary,
        dismissLabel = stringResource(R.string.not_now),
    )
}

@Composable
private fun ManualAddressDialog(
    address: String,
    error: String?,
    busy: Boolean,
    dismissRequested: Boolean,
    onDismiss: () -> Unit,
    onDismissComplete: () -> Unit,
    onAddressChange: (String) -> Unit,
    onConnect: () -> Unit,
) {
    val requester = remember { FocusRequester() }
    LaunchedEffect(Unit) { requester.requestFocus() }
    TunesLinkAlertDialog(
        onDismiss = onDismiss,
        dismissRequested = dismissRequested,
        onDismissComplete = onDismissComplete,
        title = stringResource(R.string.manual_address_title),
        detail = stringResource(R.string.manual_address_detail),
        content = {
            OutlinedTextField(
                value = address,
                onValueChange = onAddressChange,
                label = { Text(stringResource(R.string.ipv4_address)) },
                placeholder = { Text("192.168.1.20") },
                supportingText = error?.let { { Text(it, color = TunesLinkTheme.colors.danger) } },
                isError = error != null,
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Go),
                keyboardActions = KeyboardActions(onGo = {
                    if (!busy) onConnect()
                }),
                colors = tunesLinkTextFieldColors(),
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier.fillMaxWidth().focusRequester(requester),
            )
        },
        confirmLabel = stringResource(
            if (busy) R.string.connecting else R.string.connect,
        ),
        onConfirm = onConnect,
        confirmEnabled = !busy,
        confirmLoading = busy,
        dismissLabel = stringResource(R.string.cancel),
    )
}

@Composable
private fun PairingDialog(
    pairing: PairingUiState,
    bridge: BridgeClient.BridgeInfo,
    dismissRequested: Boolean,
    onDismiss: () -> Unit,
    onDismissComplete: () -> Unit,
    onCodeChange: (String) -> Unit,
    onPair: () -> Unit,
) {
    val focusManager = LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current
    val requester = remember { FocusRequester() }
    LaunchedEffect(Unit) { requester.requestFocus() }
    val submitPairing = {
        focusManager.clearFocus(force = true)
        keyboardController?.hide()
        if (pairing.canSubmit) onPair()
    }
    TunesLinkAlertDialog(
        onDismiss = onDismiss,
        dismissRequested = dismissRequested,
        onDismissComplete = onDismissComplete,
        title = stringResource(R.string.pair_with, bridge.name),
        detail = stringResource(R.string.pair_detail),
        dialogMaxWidth = 440.dp,
        content = {
            Column {
                OutlinedTextField(
                    value = pairing.code,
                    onValueChange = onCodeChange,
                    label = { Text(stringResource(R.string.six_digit_code)) },
                    placeholder = { Text("000000") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword, imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { submitPairing() }),
                    singleLine = true,
                    isError = pairing.codeError != null,
                    enabled = pairing.phase == PairingPhase.Editing,
                    supportingText = if (pairing.retryAfterSeconds > 0) {
                        { Text(pluralStringResource(R.plurals.pairing_cooldown,
                            pairing.retryAfterSeconds, pairing.retryAfterSeconds)) }
                    } else pairing.codeError?.let { error -> { Text(error, color = TunesLinkTheme.colors.danger) } },
                    colors = tunesLinkTextFieldColors(),
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier.fillMaxWidth().focusRequester(requester),
                )
                // Failures that are not about the code itself, such as pairing not being open
                // on the computer, are shown apart from the field so the code isn't marked wrong.
                pairing.message?.let { message ->
                    Spacer(Modifier.height(8.dp))
                    Text(
                        message,
                        style = MaterialTheme.typography.bodyMedium,
                        color = TunesLinkTheme.colors.danger,
                        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                    )
                }
            }
        },
        confirmLabel = when (pairing.phase) {
            PairingPhase.Editing -> stringResource(R.string.pair_securely)
            PairingPhase.Submitting -> stringResource(R.string.pairing)
            PairingPhase.Success -> stringResource(R.string.connected)
        },
        confirmIcon = if (pairing.phase == PairingPhase.Success) TuneLinkIcons.CheckCircle else null,
        onConfirm = submitPairing,
        confirmEnabled = pairing.canSubmit,
        confirmLoading = pairing.phase == PairingPhase.Submitting,
        dismissLabel = stringResource(R.string.cancel),
    )
}

@Composable
private fun ConnectionDetailsDialog(
    computer: String,
    address: String,
    connection: ConnectionState,
    dismissRequested: Boolean,
    onDismiss: () -> Unit,
    onDismissComplete: () -> Unit,
    onPrivacy: () -> Unit,
    onPairAgain: () -> Unit,
    onTryAgain: () -> Unit,
    onForgetRequest: () -> Unit,
) {
    val availability = ConnectionAvailability.from(connection)
    val pairingRequired = connection is ConnectionState.Unauthorized ||
        connection is ConnectionState.IdentityChanged
    TunesLinkAlertDialog(
        onDismiss = onDismiss,
        dismissRequested = dismissRequested,
        onDismissComplete = onDismissComplete,
        title = computer.ifBlank { stringResource(R.string.connection_default) },
        detail = if (connection is ConnectionState.Connected) {
            stringResource(R.string.connection_detail)
        } else {
            stringResource(
                availability.detailRes,
                *availability.detailArguments.toTypedArray(),
            )
        },
        content = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                DetailRow(stringResource(R.string.address), address)
                HorizontalDivider(color = TunesLinkTheme.colors.separator)
                TunesLinkTonalAction(stringResource(R.string.privacy), onPrivacy, Modifier.fillMaxWidth(), TuneLinkIcons.Lock)
                if (connection !is ConnectionState.Connected) {
                    TunesLinkTonalAction(
                        stringResource(if (pairingRequired) R.string.pair_again else R.string.reconnect),
                        if (pairingRequired) onPairAgain else onTryAgain,
                        Modifier.fillMaxWidth(),
                    )
                }
                HorizontalDivider(color = TunesLinkTheme.colors.separator)
                TunesLinkTonalAction(
                    stringResource(R.string.forget_computer),
                    onForgetRequest,
                    Modifier.fillMaxWidth(),
                    color = TunesLinkTheme.colors.danger,
                )
            }
        },
        confirmLabel = stringResource(R.string.done),
        onConfirm = onDismiss,
    )
}

@Composable
private fun DetailRow(label: String, value: String) {
    Column(Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
        Text(label.uppercase(), style = MaterialTheme.typography.labelMedium, color = TunesLinkTheme.colors.secondaryText)
        Text(value, style = MaterialTheme.typography.bodyLarge, color = TunesLinkTheme.colors.primaryText)
    }
}

@Composable
private fun PrivacyDialog(
    dismissRequested: Boolean,
    onDismiss: () -> Unit,
    onDismissComplete: () -> Unit,
) {
    TunesLinkAlertDialog(
        onDismiss = onDismiss,
        dismissRequested = dismissRequested,
        onDismissComplete = onDismissComplete,
        title = stringResource(R.string.privacy),
        detail = stringResource(R.string.privacy_detail),
        content = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(
                    stringResource(R.string.privacy_body),
                    style = MaterialTheme.typography.bodyLarge,
                    color = TunesLinkTheme.colors.secondaryText,
                )
                PrivacyPolicyLink()
            }
        },
        confirmLabel = stringResource(R.string.done),
        onConfirm = onDismiss,
    )
}

@Composable
private fun PcSetupDialog(
    dismissRequested: Boolean,
    onDismiss: () -> Unit,
    onDismissComplete: () -> Unit,
) {
    val context = LocalContext.current
    val shareTitle = stringResource(R.string.pc_setup_share_title)
    val shareText = stringResource(
        R.string.pc_setup_share_text,
        stringResource(R.string.bridge_download_url),
        stringResource(R.string.bridge_help_url),
    )
    TunesLinkAlertDialog(
        onDismiss = onDismiss,
        dismissRequested = dismissRequested,
        onDismissComplete = onDismissComplete,
        title = stringResource(R.string.pc_setup_title),
        detail = stringResource(R.string.pc_setup_detail),
        titleIcon = TuneLinkIcons.Computer,
        content = {
            Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                PcSetupStep(1, stringResource(R.string.pc_setup_step_download, stringResource(R.string.bridge_home_address)))
                PcSetupStep(2, stringResource(R.string.pc_setup_step_open))
                PcSetupStep(3, stringResource(R.string.pc_setup_step_pair))
            }
        },
        confirmLabel = stringResource(R.string.pc_setup_send_link),
        onConfirm = {
            // The phone can't run the Windows app, so hand the link to whatever reaches the PC.
            val send = Intent(Intent.ACTION_SEND)
                .setType("text/plain")
                .putExtra(Intent.EXTRA_SUBJECT, shareTitle)
                .putExtra(Intent.EXTRA_TEXT, shareText)
            val _ = runCatching { context.startActivity(Intent.createChooser(send, shareTitle)) }
        },
        dismissLabel = stringResource(R.string.done),
    )
}

@Composable
private fun PcSetupStep(number: Int, text: String) {
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Box(
            Modifier
                .size(26.dp)
                .clip(CircleShape)
                .background(TunesLinkTheme.colors.accentText.copy(alpha = 0.14f)),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                number.toString(),
                style = MaterialTheme.typography.labelLarge,
                color = TunesLinkTheme.colors.accentText,
            )
        }
        Text(
            text,
            style = MaterialTheme.typography.bodyLarge,
            color = TunesLinkTheme.colors.primaryText,
            modifier = Modifier.weight(1f),
        )
    }
}

@Composable
private fun ForgetDialog(
    computer: String,
    error: String?,
    busy: Boolean,
    dismissRequested: Boolean,
    onDismiss: () -> Unit,
    onDismissComplete: () -> Unit,
    onForget: () -> Unit,
) {
    TunesLinkAlertDialog(
        onDismiss = onDismiss,
        dismissRequested = dismissRequested,
        onDismissComplete = onDismissComplete,
        title = stringResource(R.string.forget_computer_title),
        detail = stringResource(
            R.string.forget_computer_detail,
            computer.ifBlank { stringResource(R.string.this_computer) },
        ),
        content = {
            error?.let { message ->
                Text(
                    message,
                    style = MaterialTheme.typography.bodyMedium,
                    color = TunesLinkTheme.colors.danger,
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Assertive },
                )
            }
        },
        confirmLabel = stringResource(
            if (busy) R.string.removing else R.string.forget_computer_confirm,
        ),
        onConfirm = onForget,
        confirmEnabled = !busy,
        dismissLabel = stringResource(R.string.cancel),
        destructive = true,
    )
}

@Composable
private fun TunesLinkAlertDialog(
    onDismiss: () -> Unit,
    dismissRequested: Boolean,
    onDismissComplete: () -> Unit,
    title: String,
    detail: String,
    dialogMaxWidth: Dp = 520.dp,
    titleIcon: androidx.compose.ui.graphics.vector.ImageVector? = null,
    titleIconTint: Color? = null,
    content: @Composable () -> Unit,
    confirmLabel: String,
    confirmIcon: androidx.compose.ui.graphics.vector.ImageVector? = null,
    onConfirm: () -> Unit,
    confirmEnabled: Boolean = true,
    confirmLoading: Boolean = false,
    dismissLabel: String? = null,
    destructive: Boolean = false,
) {
    val motion = TunesLinkTheme.motion
    val opacity = remember { Animatable(0f) }
    val scale = remember { Animatable(if (motion.spatialEnabled) 0.97f else 1f) }
    LaunchedEffect(dismissRequested, motion.spatialEnabled) {
        val targetOpacity = if (dismissRequested) 0f else 1f
        val targetScale = if (!motion.spatialEnabled || !dismissRequested) 1f else 0.97f
        val duration = if (dismissRequested) TunesLinkMotion.ModalExit else TunesLinkMotion.ModalEnter
        coroutineScope {
            launch {
                opacity.animateTo(
                    targetOpacity,
                    androidx.compose.animation.core.tween(duration, easing = TunesLinkMotion.EaseOut),
                )
            }
            launch {
                scale.animateTo(
                    targetScale,
                    androidx.compose.animation.core.tween(duration, easing = TunesLinkMotion.EaseOut),
                )
            }
        }
        if (dismissRequested) onDismissComplete()
    }
    // Edge-to-edge dialog window: the scrim below is drawn under the status and navigation bars
    // too, and content is kept clear of them with safeDrawing padding.
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        val dialogView = LocalView.current
        val dialogWindow = (dialogView.parent as? DialogWindowProvider)?.window
        val lightBars = !TunesLinkTheme.colors.isDark
        DisposableEffect(dialogWindow, lightBars) {
            dialogWindow?.setDimAmount(0f)
            // While focused, the dialog window owns the system-bar icon appearance; match the
            // theme so status icons are not white-on-white over the light scrim.
            dialogWindow?.let { window ->
                WindowCompat.getInsetsController(window, dialogView).apply {
                    isAppearanceLightStatusBars = lightBars
                    isAppearanceLightNavigationBars = lightBars
                }
            }
            onDispose { dialogWindow?.setDimAmount(0f) }
        }
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = DIALOG_DIM_AMOUNT * opacity.value))
                .windowInsetsPadding(WindowInsets.safeDrawing)
                .imePadding()
                .padding(24.dp),
            contentAlignment = Alignment.Center,
        ) {
            Surface(
                modifier = Modifier
                    .widthIn(max = dialogMaxWidth)
                    .fillMaxWidth()
                    .graphicsLayer {
                        alpha = opacity.value
                        scaleX = scale.value
                        scaleY = scale.value
                    },
                shape = RoundedCornerShape(22.dp),
                color = TunesLinkTheme.colors.surface.copy(alpha = 0.97f),
                contentColor = TunesLinkTheme.colors.primaryText,
                tonalElevation = 8.dp,
            ) {
                Column(
                    modifier = Modifier.padding(24.dp),
                    verticalArrangement = Arrangement.spacedBy(20.dp),
                ) {
                    Column(
                        modifier = Modifier
                            .weight(1f, fill = false)
                            .verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(16.dp),
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            if (titleIcon != null) {
                                Icon(
                                    titleIcon,
                                    contentDescription = null,
                                    tint = titleIconTint ?: TunesLinkTheme.colors.primaryText,
                                    modifier = Modifier.size(24.dp),
                                )
                                Spacer(Modifier.width(12.dp))
                            }
                            Text(
                                title,
                                style = MaterialTheme.typography.titleLarge,
                                modifier = Modifier.semantics { heading() },
                            )
                        }
                        Text(
                            detail,
                            style = MaterialTheme.typography.bodyMedium,
                            color = TunesLinkTheme.colors.secondaryText,
                        )
                        content()
                    }
                    DialogActions(
                        dismiss = dismissLabel?.let { label ->
                            { modifier: Modifier -> TunesLinkSecondaryButton(label, onDismiss, modifier) }
                        },
                        confirm = { modifier: Modifier ->
                            if (destructive) {
                                TunesLinkSecondaryButton(
                                    confirmLabel,
                                    onConfirm,
                                    modifier,
                                    color = TunesLinkTheme.colors.danger,
                                    enabled = confirmEnabled,
                                )
                            } else {
                                TunesLinkPrimaryButton(
                                    confirmLabel,
                                    onConfirm,
                                    modifier,
                                    enabled = confirmEnabled,
                                    icon = confirmIcon,
                                    loading = confirmLoading,
                                )
                            }
                        },
                    )
                }
            }
        }
    }
}

/**
 * Dialog buttons sit side by side (Cancel leading, confirm trailing) with equal widths when both
 * labels fit; otherwise they stack full width with the confirming action on top and Cancel last.
 */
@Composable
private fun DialogActions(
    dismiss: (@Composable (Modifier) -> Unit)?,
    confirm: @Composable (Modifier) -> Unit,
) {
    val spacing = 8.dp
    Layout(
        content = {
            dismiss?.invoke(Modifier)
            confirm(Modifier)
        },
        modifier = Modifier.fillMaxWidth(),
    ) { measurables, constraints ->
        val gap = spacing.roundToPx()
        val width = constraints.maxWidth
        val half = (width - gap) / 2
        val sideBySide = measurables.size == 2 &&
            measurables.all { it.maxIntrinsicWidth(constraints.maxHeight) <= half }
        if (sideBySide) {
            val placeables = measurables.map {
                it.measure(constraints.copy(minWidth = half, maxWidth = half))
            }
            val height = placeables.maxOf { it.height }
            layout(width, height) {
                placeables.forEachIndexed { index, placeable ->
                    placeable.placeRelative(
                        x = index * (half + gap),
                        y = (height - placeable.height) / 2,
                    )
                }
            }
        } else {
            val full = constraints.copy(minWidth = width, maxWidth = width)
            // Stacked: confirm first, Cancel last.
            val placeables = measurables.reversed().map { it.measure(full) }
            val height = placeables.sumOf { it.height } + gap * (placeables.size - 1)
            layout(width, height) {
                var y = 0
                placeables.forEach { placeable ->
                    placeable.placeRelative(0, y)
                    y += placeable.height + gap
                }
            }
        }
    }
}

@Composable
internal fun tunesLinkTextFieldColors() = OutlinedTextFieldDefaults.colors(
    focusedTextColor = TunesLinkTheme.colors.primaryText,
    unfocusedTextColor = TunesLinkTheme.colors.primaryText,
    focusedContainerColor = TunesLinkTheme.colors.surface,
    unfocusedContainerColor = TunesLinkTheme.colors.surface,
    focusedBorderColor = TunesLinkTheme.colors.accentText,
    unfocusedBorderColor = TunesLinkTheme.colors.separator,
    cursorColor = TunesLinkTheme.colors.accentText,
    focusedLabelColor = TunesLinkTheme.colors.accentText,
    unfocusedLabelColor = TunesLinkTheme.colors.secondaryText,
    focusedLeadingIconColor = TunesLinkTheme.colors.secondaryText,
    unfocusedLeadingIconColor = TunesLinkTheme.colors.secondaryText,
    focusedTrailingIconColor = TunesLinkTheme.colors.secondaryText,
    unfocusedTrailingIconColor = TunesLinkTheme.colors.secondaryText,
)

@Composable
internal fun tunesLinkSliderColors(lowEmphasis: Boolean = false) = SliderDefaults.colors(
    thumbColor = if (lowEmphasis) TunesLinkTheme.colors.secondaryText else TunesLinkTheme.colors.primaryText,
    activeTrackColor = if (lowEmphasis) TunesLinkTheme.colors.secondaryText else TunesLinkTheme.colors.primaryText,
    inactiveTrackColor = TunesLinkTheme.colors.separator,
)
