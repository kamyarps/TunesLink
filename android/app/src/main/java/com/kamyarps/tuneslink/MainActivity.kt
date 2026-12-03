package com.kamyarps.tuneslink

import android.animation.ValueAnimator
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.HorizontalDivider
import androidx.compose.runtime.derivedStateOf
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.Dp
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.core.graphics.get
import androidx.core.view.WindowCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigationevent.NavigationEvent
import androidx.navigationevent.NavigationEventInfo
import androidx.navigationevent.NavigationEventTransitionState
import androidx.navigationevent.compose.NavigationBackHandler
import androidx.navigationevent.compose.rememberNavigationEventState
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.max

private const val ACCESS_LOCAL_NETWORK_PERMISSION = "android.permission.ACCESS_LOCAL_NETWORK"

internal enum class RecoveryDialogAction { Dismiss, Primary, ChooseAnother }

class MainActivity : ComponentActivity() {
    private val viewModel: TunesLinkViewModel by viewModels { TunesLinkViewModel.Factory }
    private var animationsEnabled by mutableStateOf(true)
    private var highContrastEnabled by mutableStateOf(false)
    private val localNetworkPermission = registerForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        // API 37 preview builds can deliver the activity-result boolean before
        // PackageManager's final local-network grant has propagated. Treat the
        // authoritative permission state as granted when either source agrees.
        val allowed = granted || hasLocalNetworkAccess()
        // Without a rationale after a denial the system will not prompt again; only the app's
        // Settings page can grant access, so the UI offers that instead of a dead Continue.
        viewModel.localNetworkPermissionResult(
            granted = allowed,
            blocked = !allowed && !shouldShowRequestPermissionRationale(ACCESS_LOCAL_NETWORK_PERMISSION),
        )
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        animationsEnabled = areSystemAnimationsEnabled()
        highContrastEnabled = isHighContrastEnabled()
        // Android 15+ enforces edge-to-edge for our target SDK. Older versions still need
        // layout opt-in; bar backgrounds and contrast are supplied by versioned themes.
        // Activity.enableEdgeToEdge also calls deprecated Window bar-color setters on API 35+.
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.VANILLA_ICE_CREAM) {
            WindowCompat.setDecorFitsSystemWindows(window, false)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                window.attributes = window.attributes.apply {
                    layoutInDisplayCutoutMode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                        WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
                    } else {
                        WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
                    }
                }
            }
        }
        val darkSystemBars = resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK ==
            Configuration.UI_MODE_NIGHT_YES
        WindowCompat.getInsetsController(window, window.decorView).apply {
            isAppearanceLightStatusBars = !darkSystemBars
            isAppearanceLightNavigationBars = !darkSystemBars
        }
        setContent {
            TunesLinkDesignTheme(
                highContrastEnabled = highContrastEnabled,
                animationsEnabled = animationsEnabled,
            ) {
                TunesLinkApp(
                    viewModel = viewModel,
                    hasLocalNetworkAccess = ::hasLocalNetworkAccess,
                    openAppSettings = ::openAppSettings,
                    requestLocalNetworkPermission = {
                        if (LocalNetworkAccessPolicy.isRuntimePermissionRequired(
                                Build.VERSION.SDK_INT,
                                applicationInfo.targetSdkVersion,
                            )
                        ) {
                            localNetworkPermission.launch(ACCESS_LOCAL_NETWORK_PERMISSION)
                        } else {
                            viewModel.localNetworkPermissionResult(true)
                        }
                    },
                )
            }
        }
    }

    override fun onStart() {
        super.onStart()
        viewModel.onForeground(::hasLocalNetworkAccess)
    }

    override fun onResume() {
        super.onResume()
        animationsEnabled = areSystemAnimationsEnabled()
        highContrastEnabled = isHighContrastEnabled()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) highContrastEnabled = isHighContrastEnabled()
    }

    override fun onStop() {
        if (!isChangingConfigurations) viewModel.onBackground()
        super.onStop()
    }

    private fun hasLocalNetworkAccess(): Boolean = LocalNetworkAccessPolicy.hasAccess(
        Build.VERSION.SDK_INT,
        applicationInfo.targetSdkVersion,
        ContextCompat.checkSelfPermission(this, ACCESS_LOCAL_NETWORK_PERMISSION) ==
            PackageManager.PERMISSION_GRANTED,
    )

    private fun openAppSettings() {
        val intent = Intent(
            Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
            Uri.fromParts("package", packageName, null),
        )
        try {
            startActivity(intent)
        } catch (_: ActivityNotFoundException) {
            startActivity(Intent(Settings.ACTION_SETTINGS))
        }
    }

    private fun isHighContrastEnabled(): Boolean = Settings.Secure.getInt(
        contentResolver,
        "high_text_contrast_enabled",
        0,
    ) == 1

    private fun areSystemAnimationsEnabled(): Boolean =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            ValueAnimator.areAnimatorsEnabled()
        } else {
            Settings.Global.getFloat(contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) != 0f &&
                !getSystemService(PowerManager::class.java).isPowerSaveMode
        }
}

@Composable
private fun TunesLinkApp(
    viewModel: TunesLinkViewModel,
    hasLocalNetworkAccess: () -> Boolean,
    openAppSettings: () -> Unit,
    requestLocalNetworkPermission: () -> Unit,
) {
    // The playback clock is sampled every ~750 ms. Only the progress controls read it (through
    // rememberPlaybackPosition), so the root collects state without it and does not recompose
    // on every sample.
    val rootState = remember(viewModel) {
        viewModel.state.map(TunesLinkUiState::withoutPlaybackClock).distinctUntilChanged()
    }
    val initialState = remember(viewModel) { viewModel.state.value.withoutPlaybackClock() }
    val state by rootState.collectAsStateWithLifecycle(initialState)
    val density = LocalDensity.current
    val windowWidth = with(density) {
        LocalWindowInfo.current.containerSize.width.toDp()
    }
    val layoutMode = appLayoutMode(windowWidth.value, density.fontScale)
    val useTabletWorkspace = layoutMode == AppLayoutMode.TabletWorkspace
    val useNavigationRail = layoutMode == AppLayoutMode.NavigationRail
    val haptic = LocalHapticFeedback.current
    val imeInsets = WindowInsets.ime
    // Read the insets inside derivedStateOf: every IME animation frame changes the inset, but the
    // root only needs to know when the keyboard appears or disappears.
    val imeVisible by remember(imeInsets, density) {
        derivedStateOf { imeInsets.getBottom(density) > 0 }
    }
    val appFocusRequester = remember { FocusRequester() }
    val availability = ConnectionAvailability.from(state.connection)
    // Saved so "Not now" survives rotation and other configuration changes.
    var dismissedRecoveryKind by rememberSaveable { mutableStateOf<ConnectionAvailabilityKind?>(null) }
    var recoveryAction by remember(availability.kind) {
        mutableStateOf<RecoveryDialogAction?>(null)
    }
    LaunchedEffect(availability.kind) {
        if (!availability.visible || dismissedRecoveryKind != availability.kind) {
            dismissedRecoveryKind = null
        }
    }
    val showRecoveryDialog = shouldPresentConnectionRecoveryDialog(
        availability = availability,
        dismissedKind = dismissedRecoveryKind,
        hasModal = state.modal != null,
        connectedRoute = state.route is TunesLinkRoute.Connected,
    )
    val requestRecoveryAction: (RecoveryDialogAction) -> Unit = { action ->
        if (recoveryAction == null) recoveryAction = action
    }
    val modalVisible = state.modal != null || showRecoveryDialog
    val modalReplacementPending = state.modalPresentation?.replacement != null
    val modalDismissing = state.modalPresentation?.dismissRequested == true &&
        !modalReplacementPending
    val recoveryDismissing = showRecoveryDialog && recoveryAction != null
    val backgroundShouldBlur = modalVisible && !modalDismissing && !recoveryDismissing
    val backgroundBlurRadius by animateDpAsState(
        targetValue = if (backgroundShouldBlur) 12.dp else 0.dp,
        animationSpec = tween(
            durationMillis = if (backgroundShouldBlur) {
                TunesLinkMotion.ModalEnter
            } else {
                TunesLinkMotion.ModalExit
            },
            easing = TunesLinkMotion.EaseOut,
        ),
        label = "Modal background blur",
    )
    var modalWasVisible by remember { mutableStateOf(false) }

    LaunchedEffect(modalVisible) {
        when {
            modalVisible && !modalWasVisible -> appFocusRequester.saveFocusedChild()
            !modalVisible && modalWasVisible -> appFocusRequester.restoreFocusedChild()
        }
        modalWasVisible = modalVisible
    }

    LaunchedEffect(state.announcement?.id) {
        val announcement = state.announcement ?: return@LaunchedEffect
        when (announcement.hapticIntent) {
            HapticIntent.Confirm -> haptic.performHapticFeedback(HapticFeedbackType.Confirm)
            HapticIntent.Reject -> haptic.performHapticFeedback(HapticFeedbackType.Reject)
            HapticIntent.None -> Unit
        }
        delay(1_500)
        viewModel.consumeAnnouncement(announcement.id)
    }

    val connectedDestination = (state.route as? TunesLinkRoute.Connected)?.destination
    val connected = connectedDestination != null
    LaunchedEffect(useTabletWorkspace) { viewModel.tabletWorkspaceVisible.value = useTabletWorkspace }
    LaunchedEffect(useTabletWorkspace, connected) {
        // Returning from the workspace (for example rotating a phone back to portrait) restores
        // the Library root if the workspace only opened its default category for display.
        if (connected && !useTabletWorkspace) viewModel.restoreWorkspaceAutoOpenedRoot()
    }
    val backDestination = effectiveBackDestination(connectedDestination, useTabletWorkspace)
    val searchBackable = searchBackEnabled(
        destination = backDestination,
        searchActive = state.library.searchActive,
        editingQuery = state.library.editingQuery,
    )
    val backAction = navigationBackAction(state.modal != null, searchBackable, backDestination)
    val browseBackable = browseBackEnabled(backDestination, state.browse, useTabletWorkspace)
    val backHandled = !imeVisible && (showRecoveryDialog || browseBackable ||
        backAction != NavigationBackAction.System)
    // One handler owns every in-app back step. Modals are Compose Dialogs with their own
    // dispatcher, so the gesture preview below only moves the screen that back would leave.
    val backState = rememberNavigationEventState(currentInfo = NavigationEventInfo.None)
    NavigationBackHandler(state = backState, isBackEnabled = backHandled) {
        if (showRecoveryDialog) {
            requestRecoveryAction(RecoveryDialogAction.Dismiss)
        } else if (state.modal == null && browseBackable) {
            viewModel.navigateUpLibrary()
        } else {
            when (backAction) {
                NavigationBackAction.DismissModal -> viewModel.requestModalDismiss()
                NavigationBackAction.CancelSearch -> viewModel.cancelSearch()
                NavigationBackAction.ShowLibrary -> viewModel.navigate(TunesLinkDestination.Library)
                NavigationBackAction.System -> Unit
            }
        }
    }
    val previewBack = TunesLinkTheme.motion.spatialEnabled && !modalVisible
    val routeTransitionDuration = if (TunesLinkTheme.motion.spatialEnabled) {
        TunesLinkMotion.StatusCrossfade
    } else {
        TunesLinkMotion.ReducedMotionFade
    }
    TunesLinkScaffold(
        modifier = Modifier
            .focusRequester(appFocusRequester)
            .focusGroup()
            .onKeyEvent { event ->
                if (event.type != KeyEventType.KeyDown || connectedDestination == null || modalVisible) {
                    return@onKeyEvent false
                }
                val shortcut = keyboardShortcut(event.key, event.isCtrlPressed) ?: return@onKeyEvent false
                // Holding a key must not toggle playback or skip repeatedly.
                if (event.nativeKeyEvent.repeatCount > 0) return@onKeyEvent true
                when (shortcut) {
                    KeyboardShortcut.PlayPause -> if (state.playbackControlsEnabled) viewModel.togglePlayback()
                    KeyboardShortcut.Next -> if (state.playbackControlsEnabled) viewModel.next()
                    KeyboardShortcut.Previous -> if (state.playbackControlsEnabled) viewModel.previous()
                    KeyboardShortcut.Search -> viewModel.navigate(TunesLinkDestination.Search)
                }
                true
            }
            // Read in the draw phase so the blur animation does not recompose the whole app.
            .graphicsLayer {
                val radius = backgroundBlurRadius.toPx()
                if (radius > 0f) {
                    renderEffect = BlurEffect(radius, radius, TileMode.Clamp)
                    clip = true
                } else {
                    renderEffect = null
                    clip = false
                }
            },
        bottomBar = {
            val route = state.route as? TunesLinkRoute.Connected
            if (route != null && !imeVisible && !useTabletWorkspace) {
                Column(
                    Modifier
                        .fillMaxWidth()
                        .background(TunesLinkTheme.colors.surface.copy(alpha = 0.91f)),
                ) {
                    // A hairline separates the translucent chrome from scrolling content.
                    HorizontalDivider(thickness = 0.5.dp, color = TunesLinkTheme.colors.separator)
                    Row(Modifier.fillMaxWidth()) {
                    if (useNavigationRail) {
                        Spacer(
                            Modifier
                                .windowInsetsPadding(
                                    WindowInsets.safeDrawing.only(WindowInsetsSides.Start),
                                )
                                .width(TunesLinkSizes.navigationRailWidth),
                        )
                    }
                    UnifiedPlayerBar(
                        player = state.player,
                        destination = route.destination,
                        onOpenPlayer = { viewModel.navigate(TunesLinkDestination.NowPlaying) },
                        onLibrary = { viewModel.navigate(TunesLinkDestination.Library) },
                        onPlayer = { viewModel.navigate(TunesLinkDestination.NowPlaying) },
                        onSearch = { viewModel.navigate(TunesLinkDestination.Search) },
                        onPlayPause = viewModel::togglePlayback,
                        showMiniPlayer = route.destination != TunesLinkDestination.NowPlaying,
                        controlsEnabled = state.playbackControlsEnabled,
                        showNavigation = !useNavigationRail,
                        modifier = Modifier.weight(1f),
                        insetStart = !useNavigationRail,
                    )
                    }
                }
            }
        },
    ) { scaffoldPadding ->
        AnimatedContent(
            targetState = state.route,
            transitionSpec = {
                fadeIn(
                    androidx.compose.animation.core.tween(
                        routeTransitionDuration,
                        easing = TunesLinkMotion.EaseOut,
                    ),
                ) togetherWith fadeOut(
                    androidx.compose.animation.core.tween(
                        routeTransitionDuration,
                        easing = TunesLinkMotion.EaseOut,
                    ),
                )
            },
            contentKey = TunesLinkRoute::rootContentKey,
            label = "Root destination",
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer {
                    val gesture = (backState.transitionState as? NavigationEventTransitionState.InProgress)
                        ?.latestEvent
                    if (previewBack && gesture != null) {
                        val scale = predictiveBackScale(gesture.progress)
                        scaleX = scale
                        scaleY = scale
                        val direction = if (gesture.swipeEdge == NavigationEvent.EDGE_RIGHT) -1f else 1f
                        translationX = direction * 12.dp.toPx() * gesture.progress
                    } else {
                        scaleX = 1f
                        scaleY = 1f
                        translationX = 0f
                    }
                },
        ) { route ->
            when (route) {
                TunesLinkRoute.Welcome -> WelcomeScreen(
                    state = state,
                    padding = scaffoldPadding,
                    onDiscover = { viewModel.requestDiscovery(hasLocalNetworkAccess()) },
                    onManual = { viewModel.requestManualAddress(hasLocalNetworkAccess()) },
                    onChooseBridge = viewModel::chooseBridge,
                    onReturnToComputer = viewModel::returnToSavedComputer,
                    onRetryRevocations = {
                        viewModel.requestRetryPendingRevocations(hasLocalNetworkAccess())
                    },
                    onOpenSettings = openAppSettings,
                    onPcSetup = viewModel::showPcSetup,
                )
                TunesLinkRoute.LocalNetworkPermission -> PermissionScreen(
                    padding = scaffoldPadding,
                    blocked = state.localNetworkBlocked,
                    onContinue = requestLocalNetworkPermission,
                    onOpenSettings = openAppSettings,
                )
                TunesLinkRoute.Connecting -> ConnectingScreen(state.bridgeName, scaffoldPadding)
                is TunesLinkRoute.Connected -> ConnectedScreen(
                    state = state,
                    destination = route.destination,
                    padding = scaffoldPadding,
                    viewModel = viewModel,
                    showNavigationRail = useNavigationRail,
                    showTabletWorkspace = useTabletWorkspace,
                )
            }
        }
        state.announcement?.let { announcement ->
            val announcementText = if (announcement.quantity != null) {
                pluralStringResource(
                    announcement.messageRes,
                    announcement.quantity,
                    *announcement.arguments.toTypedArray(),
                )
            } else {
                stringResource(announcement.messageRes, *announcement.arguments.toTypedArray())
            }
            Text(
                announcementText,
                modifier = Modifier
                    .size(1.dp)
                    .semantics { liveRegion = LiveRegionMode.Polite },
                color = Color.Transparent,
                fontSize = 1.sp,
            )
        }
    }

    TunesLinkModalHost(state, viewModel)
    if (showRecoveryDialog) {
        ConnectionRecoveryDialog(
            availability = availability,
            dismissRequested = recoveryAction != null,
            onDismiss = { requestRecoveryAction(RecoveryDialogAction.Dismiss) },
            onPrimary = { requestRecoveryAction(RecoveryDialogAction.Primary) },
            onChooseAnother = { requestRecoveryAction(RecoveryDialogAction.ChooseAnother) },
            onDismissComplete = {
                val completedAction = recoveryAction ?: RecoveryDialogAction.Dismiss
                val completedKind = availability.kind
                dismissedRecoveryKind = completedKind
                recoveryAction = null
                when (completedAction) {
                    RecoveryDialogAction.Dismiss -> Unit
                    RecoveryDialogAction.Primary -> when (completedKind) {
                        ConnectionAvailabilityKind.ConnectionLost -> viewModel.tryAgain()
                        ConnectionAvailabilityKind.PairingExpired,
                        ConnectionAvailabilityKind.IdentityChanged,
                        -> viewModel.pairAgain()
                        else -> Unit
                    }
                    RecoveryDialogAction.ChooseAnother -> viewModel.chooseAnotherComputer()
                }
            },
        )
    }
}

@Composable
private fun WelcomeScreen(
    state: TunesLinkUiState,
    padding: PaddingValues,
    onDiscover: () -> Unit,
    onManual: () -> Unit,
    onChooseBridge: (BridgeClient.BridgeInfo) -> Unit,
    onReturnToComputer: () -> Unit,
    onRetryRevocations: () -> Unit,
    onOpenSettings: () -> Unit,
    onPcSetup: () -> Unit,
) {
    BoxWithConstraints(
        Modifier
            .fillMaxSize()
            .padding(padding),
    ) {
        val compactHeight = maxHeight < 680.dp
        val wideContent = maxWidth > 500.dp
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(
                    horizontal = if (maxWidth >= 600.dp) 32.dp else 24.dp,
                    vertical = if (compactHeight) 16.dp else 24.dp,
                ),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            Image(
                painter = painterResource(R.drawable.tunelink_brand_app_icon),
                contentDescription = null,
                modifier = Modifier.size(if (compactHeight) 56.dp else 84.dp),
            )
            Spacer(Modifier.height(if (compactHeight) 16.dp else 32.dp))
            Text(
                stringResource(R.string.welcome_title),
                style = MaterialTheme.typography.displayLarge,
                color = TunesLinkTheme.colors.primaryText,
                textAlign = TextAlign.Center,
                modifier = Modifier.semantics { heading() },
            )
            Spacer(Modifier.height(12.dp))
            Text(
                stringResource(R.string.welcome_detail),
                style = MaterialTheme.typography.bodyLarge,
                color = TunesLinkTheme.colors.secondaryText,
                textAlign = TextAlign.Center,
                modifier = Modifier.widthIn(max = 560.dp).fillMaxWidth(),
            )
            Spacer(Modifier.height(if (compactHeight) 16.dp else 36.dp))
            val discoveryLabel = stringResource(
                if (state.connection is ConnectionState.Discovering) {
                    R.string.finding_computers
                } else {
                    R.string.find_computer
                },
            )
            if (compactHeight && wideContent) {
                Row(
                    modifier = Modifier.widthIn(max = 920.dp).fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    TunesLinkPrimaryButton(
                        label = discoveryLabel,
                        onClick = onDiscover,
                        enabled = state.connection !is ConnectionState.Discovering,
                        icon = TuneLinkIcons.Search,
                        modifier = Modifier.weight(1f),
                    )
                    TunesLinkSecondaryButton(
                        label = stringResource(R.string.enter_address),
                        onClick = onManual,
                        modifier = Modifier.weight(1f),
                        icon = TuneLinkIcons.Computer,
                    )
                }
            } else {
                TunesLinkPrimaryButton(
                    label = discoveryLabel,
                    onClick = onDiscover,
                    enabled = state.connection !is ConnectionState.Discovering,
                    icon = TuneLinkIcons.Search,
                    modifier = Modifier.widthIn(max = 460.dp).fillMaxWidth(),
                )
                Spacer(Modifier.height(8.dp))
                TunesLinkSecondaryButton(
                    label = stringResource(R.string.enter_address),
                    onClick = onManual,
                    modifier = Modifier.widthIn(max = 460.dp).fillMaxWidth(),
                    icon = TuneLinkIcons.Computer,
                )
            }
            // People who find TunesLink on Google Play may not know it needs a Windows app.
            Spacer(Modifier.height(4.dp))
            TunesLinkTextLink(stringResource(R.string.pc_setup_link), onPcSetup)
            state.returnComputer?.let { computer ->
                // Choosing another computer never forgets the paired one until a new pairing
                // succeeds, so offer the way back.
                Spacer(Modifier.height(8.dp))
                TunesLinkTonalAction(
                    label = stringResource(R.string.return_to_computer, computer),
                    onClick = onReturnToComputer,
                    modifier = Modifier.widthIn(max = 460.dp).fillMaxWidth(),
                    color = TunesLinkTheme.colors.accentText,
                )
            }
            if (state.discoveryError != null) {
                Spacer(Modifier.height(12.dp))
                Text(
                    state.discoveryError,
                    style = MaterialTheme.typography.bodyMedium,
                    color = TunesLinkTheme.colors.danger,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                )
                if (state.localNetworkBlocked) {
                    Spacer(Modifier.height(8.dp))
                    TunesLinkTonalAction(
                        label = stringResource(R.string.open_settings),
                        onClick = onOpenSettings,
                        modifier = Modifier.widthIn(max = 460.dp).fillMaxWidth(),
                        color = TunesLinkTheme.colors.accentText,
                    )
                }
            }
            if (state.pendingRevocationCount > 0) {
                Spacer(Modifier.height(12.dp))
                Text(
                    stringResource(R.string.pending_revocation_message),
                    style = MaterialTheme.typography.bodyMedium,
                    color = TunesLinkTheme.colors.danger,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                )
                TunesLinkTonalAction(
                    label = stringResource(R.string.retry),
                    onClick = onRetryRevocations,
                    modifier = Modifier.widthIn(max = 460.dp).fillMaxWidth(),
                    enabled = !state.revocationRetryBusy,
                )
            }
            if (state.discovered.isNotEmpty()) {
                Spacer(Modifier.height(18.dp))
                Text(
                    stringResource(R.string.choose_computer),
                    style = MaterialTheme.typography.titleLarge,
                    color = TunesLinkTheme.colors.primaryText,
                )
                Spacer(Modifier.height(8.dp))
                state.discovered.forEach { bridge ->
                    ComputerChoice(bridge, onChooseBridge)
                }
            }
            Spacer(Modifier.height(if (compactHeight) 8.dp else 20.dp))
            PrivacyPolicyLink()
        }
    }
}

@Composable
internal fun ComputerChoice(
    bridge: BridgeClient.BridgeInfo,
    onChoose: (BridgeClient.BridgeInfo) -> Unit,
) {
    Row(
        Modifier
            .widthIn(max = 560.dp)
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .clickable(role = Role.Button) { onChoose(bridge) }
            .padding(14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(TuneLinkIcons.Computer, contentDescription = null, tint = TunesLinkTheme.colors.secondaryText)
        Spacer(Modifier.width(12.dp))
        Column {
            Text(bridge.name, style = MaterialTheme.typography.bodyLarge, color = TunesLinkTheme.colors.primaryText)
            Text("${bridge.host}:${bridge.port}", style = MaterialTheme.typography.bodyMedium, color = TunesLinkTheme.colors.secondaryText)
        }
    }
}

@Composable
private fun PermissionScreen(
    padding: PaddingValues,
    blocked: Boolean,
    onContinue: () -> Unit,
    onOpenSettings: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(padding)
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Icon(
            TuneLinkIcons.Lock,
            contentDescription = null,
            tint = TunesLinkTheme.colors.accentText,
            modifier = Modifier.size(44.dp),
        )
        Spacer(Modifier.height(24.dp))
        Text(
            stringResource(R.string.local_network_title),
            style = MaterialTheme.typography.headlineLarge,
            color = TunesLinkTheme.colors.primaryText,
            textAlign = TextAlign.Center,
            modifier = Modifier.semantics { heading() },
        )
        Spacer(Modifier.height(12.dp))
        Text(
            stringResource(if (blocked) R.string.local_network_blocked_detail else R.string.local_network_detail),
            style = MaterialTheme.typography.bodyLarge,
            color = TunesLinkTheme.colors.secondaryText,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(28.dp))
        if (blocked) {
            TunesLinkPrimaryButton(
                stringResource(R.string.open_settings),
                onOpenSettings,
                Modifier.widthIn(max = 460.dp).fillMaxWidth(),
            )
        } else {
            TunesLinkPrimaryButton(stringResource(R.string.continue_label), onContinue, Modifier.widthIn(max = 460.dp).fillMaxWidth())
        }
    }
}

@Composable
private fun ConnectingScreen(computer: String, padding: PaddingValues) {
    ContentState(
        title = if (computer.isBlank()) stringResource(R.string.connecting) else stringResource(R.string.connecting_to, computer),
        detail = stringResource(R.string.connecting_detail),
        loading = true,
        modifier = Modifier.fillMaxSize().padding(padding),
    )
}

@Composable
private fun ConnectedScreen(
    state: TunesLinkUiState,
    destination: TunesLinkDestination,
    padding: PaddingValues,
    viewModel: TunesLinkViewModel,
    showNavigationRail: Boolean,
    showTabletWorkspace: Boolean,
) {
    val layoutDirection = LocalLayoutDirection.current
    val destinations = rememberSaveableStateHolder()
    // Hoisted above the layout switch so folding, unfolding or resizing across 600 dp keeps
    // the workspace panes' scroll positions.
    val workspacePanes = rememberSaveableStateHolder()
    val commandError = state.player.commandError
    // The top inset is applied by each destination so Now Playing can draw its ambient
    // background full-bleed behind the status bar. Consuming the scaffold padding lets
    // descendants add only the keyboard height that is not already covered (imePadding).
    val topInset = if (commandError != null) 0.dp else padding.calculateTopPadding()
    Column(
        Modifier
            .fillMaxSize()
            .padding(
                start = padding.calculateStartPadding(layoutDirection),
                end = padding.calculateEndPadding(layoutDirection),
                // The tablet workspace draws its panes behind the gesture bar and pads its
                // scrolling content instead, so no empty band is left at the bottom edge.
                bottom = if (showTabletWorkspace) 0.dp else padding.calculateBottomPadding(),
            )
            .consumeWindowInsets(padding),
    ) {
        commandError?.let { message ->
            Row(
                Modifier.fillMaxWidth().background(TunesLinkTheme.colors.surface)
                    .padding(top = padding.calculateTopPadding())
                    .padding(horizontal = 16.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(message, modifier = Modifier.weight(1f),
                    style = MaterialTheme.typography.bodyMedium,
                    maxLines = 3, overflow = TextOverflow.Ellipsis,
                    color = TunesLinkTheme.colors.danger)
                TextButton(onClick = viewModel::dismissCommandError) {
                    Text(stringResource(R.string.dismiss))
                }
            }
        }
        Box(Modifier.weight(1f)) {
            if (showTabletWorkspace) {
                TabletTunesWorkspace(
                    state = state,
                    destination = destination,
                    viewModel = viewModel,
                    panes = workspacePanes,
                    bottomInset = padding.calculateBottomPadding(),
                    modifier = Modifier.fillMaxSize().padding(top = topInset),
                )
            } else {
                Row(modifier = Modifier.fillMaxSize()) {
                    if (showNavigationRail) {
                        TunesLinkDestinationRail(
                            destination = destination,
                            onLibrary = { viewModel.navigate(TunesLinkDestination.Library) },
                            onPlayer = { viewModel.navigate(TunesLinkDestination.NowPlaying) },
                            onSearch = { viewModel.navigate(TunesLinkDestination.Search) },
                            modifier = Modifier
                                .width(TunesLinkSizes.navigationRailWidth)
                                .fillMaxHeight(),
                            topInset = topInset,
                        )
                    }
                    Box(Modifier.weight(1f).fillMaxHeight()) {
                        // Each destination keeps its scroll position while another one is shown.
                        destinations.SaveableStateProvider(destination.name) {
                            when (destination) {
                                TunesLinkDestination.Library -> LibraryBrowseScreen(
                                    state,
                                    viewModel,
                                    Modifier
                                        .padding(top = topInset)
                                        .widthIn(max = TunesLinkSizes.readableContentMaxWidth)
                                        .fillMaxWidth()
                                        .fillMaxHeight()
                                        .align(Alignment.Center),
                                )
                                TunesLinkDestination.NowPlaying -> NowPlayingScreen(
                                    state,
                                    viewModel,
                                    Modifier.fillMaxSize(),
                                    topInset = topInset,
                                )
                                TunesLinkDestination.Search -> SearchScreen(
                                    state,
                                    viewModel,
                                    Modifier
                                        .padding(top = topInset)
                                        .widthIn(max = TunesLinkSizes.readableContentMaxWidth)
                                        .fillMaxWidth()
                                        .fillMaxHeight()
                                        .align(Alignment.Center),
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
