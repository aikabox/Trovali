package com.example.ui

import android.net.Uri
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Settings
import com.example.ui.components.TrovaliIcons
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.launch
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import com.example.BuildConfig
import com.example.data.model.LocalSettings
import com.example.data.model.LocationHistoryEntryEntity
import com.example.data.model.LocationProtocol
import com.example.data.model.MapLayerMode
import com.example.data.model.PairedDeviceEntity
import com.example.data.model.RequestStatus
import com.example.location.LiveTrackingState
import com.example.notifications.RequestLogNotifier
import com.example.permissions.PermissionChecker
import com.example.ui.components.OsmMapPreview
import com.example.ui.theme.StatusError
import com.example.ui.theme.StatusSuccess
import com.example.ui.theme.StatusWarning
import kotlinx.coroutines.delay
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(
    uiState: TrovaliUiState,
    snackbarHostState: SnackbarHostState,
    openUpdateDetailsTrigger: Boolean = false,
    onConsumeOpenUpdateDetails: () -> Unit = {},
    openPermissionWizardTrigger: Boolean = false,
    onConsumeOpenPermissionWizard: () -> Unit = {},
    openRequestLogTrigger: Boolean = false,
    onConsumeOpenRequestLog: () -> Unit = {},
    appForegroundSession: Int = 0,
    onDismissUpdateBanner: (Int) -> Unit = {},
    onOpenSettings: () -> Unit,
    onOpenUpdater: () -> Unit = {},
    onSelectDevice: (String) -> Unit,
    onLocateDevice: (PairedDeviceEntity) -> Unit,
    onRequestOnlineWatch: (PairedDeviceEntity) -> Unit = {},
    onCancelOnlineWatch: (PairedDeviceEntity) -> Unit = {},
    onStartLiveTracking: (PairedDeviceEntity) -> Unit = {},
    onStopLiveTracking: () -> Unit = {},
    onSelectHistoryEntry: (LocationHistoryEntryEntity) -> Unit = {},
    onClearHistoryPreview: () -> Unit = {},
    mapLayerMode: MapLayerMode = MapLayerMode.MAP,
    onMapLayerModeChange: (MapLayerMode) -> Unit = {},
    onMarkRequestLogViewed: () -> Unit = {},
    onClearRequestLog: () -> Unit = {},
    onToggleNotifyOnRequest: (String, Boolean) -> Unit = { _, _ -> },
    onRegenerateQr: () -> Unit = {},
    onRenameDevice: (String, String) -> Unit,
    onSaveWizardDeviceName: (String) -> Unit,
    onCompleteNfcSetup: (String, com.example.nfc.NfcProvisionedBundle, () -> Unit) -> Unit,
    onCompleteSetupWizard: (String, () -> Unit) -> Unit,
    onRestoreFromBackup: (Uri, () -> Unit) -> Unit = { _, _ -> },
    onOpenManualSetupInAdvanced: () -> Unit = {}
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var showRequestLogDialog by remember { mutableStateOf(false) }
    var requestLogOpenedSinceMillis by remember { mutableLongStateOf(0L) }
    var showMyQrDialog by remember { mutableStateOf(false) }
    var showSetupWizard by remember { mutableStateOf(false) }
    var showUpdateDetailsDialog by remember { mutableStateOf(false) }
    var showPermissionWizardDialog by rememberSaveable { mutableStateOf(false) }
    var lastDismissedForegroundSession by rememberSaveable { mutableIntStateOf(-1) }
    var missingPermissionsSummary by remember { mutableStateOf("") }
    var resumePermissionCheckTick by remember { mutableIntStateOf(0) }
    var deviceToRename by remember { mutableStateOf<PairedDeviceEntity?>(null) }

    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                resumePermissionCheckTick += 1
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    LaunchedEffect(showRequestLogDialog, uiState.requestLogs.firstOrNull()?.id) {
        if (showRequestLogDialog && uiState.hasUnreadRequestLogs) {
            onMarkRequestLogViewed()
        }
    }

    LaunchedEffect(openRequestLogTrigger, uiState.localSettings.installationId) {
        if (openRequestLogTrigger && uiState.localSettings.installationId.isNotBlank()) {
            requestLogOpenedSinceMillis = uiState.localSettings.lastRequestLogViewedAtMillis
            showRequestLogDialog = true
            RequestLogNotifier.cancelAll(context)
            onMarkRequestLogViewed()
            onConsumeOpenRequestLog()
        }
    }

    LaunchedEffect(
        openUpdateDetailsTrigger,
        uiState.hasAvailableUpdate,
        uiState.localSettings.installationId
    ) {
        if (openUpdateDetailsTrigger) {
            if (uiState.hasAvailableUpdate) {
                showUpdateDetailsDialog = true
                onConsumeOpenUpdateDetails()
            } else if (uiState.localSettings.installationId.isNotBlank()) {
                onConsumeOpenUpdateDetails()
            }
        }
    }

    LaunchedEffect(
        openPermissionWizardTrigger,
        appForegroundSession,
        resumePermissionCheckTick,
        uiState.localSettings.installationId,
        uiState.credentials.isFullyConfigured,
        uiState.localSettings.setupWizardCompleted,
        uiState.devices.size,
        showSetupWizard
    ) {
        if (uiState.localSettings.installationId.isBlank()) return@LaunchedEffect
        val isExistingOrConfigured = uiState.credentials.isFullyConfigured ||
            uiState.localSettings.setupWizardCompleted ||
            uiState.devices.isNotEmpty()
        val status = PermissionChecker.checkAllRequiredPermissions(context)
        if (status.allGranted) {
            PermissionChecker.cancelMissingPermissionsNotification(context)
        }
        missingPermissionsSummary = if (isExistingOrConfigured) {
            PermissionChecker.formatMissingPermissionsSummary(status)
        } else {
            ""
        }

        if (openPermissionWizardTrigger) {
            lastDismissedForegroundSession = -1
            showPermissionWizardDialog = true
            onConsumeOpenPermissionWizard()
        } else if (
            isExistingOrConfigured &&
            !showSetupWizard &&
            !status.allGranted &&
            lastDismissedForegroundSession != appForegroundSession
        ) {
            showPermissionWizardDialog = true
        }
    }

    Scaffold(
        snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = buildAnnotatedString {
                            append("Trovali ")
                            withStyle(
                                SpanStyle(
                                    fontSize = MaterialTheme.typography.labelLarge.fontSize,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            ) {
                                append("v${BuildConfig.VERSION_NAME}")
                            }
                        },
                        style = MaterialTheme.typography.titleLarge,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.testTag("home_app_title")
                    )
                },
                actions = {
                    IconButton(
                        onClick = {
                            requestLogOpenedSinceMillis = uiState.localSettings.lastRequestLogViewedAtMillis
                            showRequestLogDialog = true
                            RequestLogNotifier.cancelAll(context)
                            onMarkRequestLogViewed()
                        },
                        modifier = Modifier.testTag("home_request_log_button")
                    ) {
                        Icon(
                            imageVector = TrovaliIcons.ReceiptLong,
                            contentDescription = if (uiState.hasUnreadRequestLogs) {
                                "Registro richieste, nuove voci presenti"
                            } else {
                                "Registro richieste"
                            },
                            tint = if (uiState.hasUnreadRequestLogs) {
                                StatusWarning
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            }
                        )
                    }
                    IconButton(
                        onClick = onOpenSettings,
                        modifier = Modifier.testTag("settings_button")
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Settings,
                            contentDescription = "Impostazioni"
                        )
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surface
                )
            )
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .padding(horizontal = 16.dp, vertical = 8.dp)
        ) {
            AnimatedVisibility(visible = uiState.showHomeUpdateBanner) {
                UpdateAvailableBanner(
                    localSettings = uiState.localSettings,
                    onClick = { showUpdateDetailsDialog = true },
                    modifier = Modifier.padding(bottom = 10.dp)
                )
            }

            AnimatedVisibility(visible = missingPermissionsSummary.isNotBlank()) {
                MissingPermissionsBanner(
                    missingSummary = missingPermissionsSummary,
                    onClick = { showPermissionWizardDialog = true },
                    modifier = Modifier.padding(bottom = 10.dp)
                )
            }

            BoxWithConstraints(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
            ) {
                if (uiState.devices.isEmpty()) {
                    EmptyDevicesHomeState(
                        isConfigured = uiState.credentials.isFullyConfigured,
                        hasMyQrReady = uiState.myQrPayloadJson.isNotBlank(),
                        onStartSetup = {
                            showSetupWizard = true
                        },
                        onShowMyQr = { showMyQrDialog = true },
                        onOpenSettings = onOpenSettings
                    )
                } else {
                    val isWide = maxWidth >= 720.dp
                    val selectedDevice = uiState.selectedDevice

                    if (isWide) {
                        Row(
                            modifier = Modifier.fillMaxSize(),
                            horizontalArrangement = Arrangement.spacedBy(16.dp)
                        ) {
                            DeviceLocatorList(
                                devices = uiState.devices,
                                selectedDeviceId = selectedDevice?.installationId,
                                liveTracking = uiState.liveTracking,
                                onSelectDevice = onSelectDevice,
                                onLocateDevice = onLocateDevice,
                                onStartLiveTracking = onStartLiveTracking,
                                onStopLiveTracking = onStopLiveTracking,
                                onRequestRename = { deviceToRename = it },
                                modifier = Modifier
                                    .weight(0.42f)
                                    .fillMaxHeight()
                            )
                            Column(
                                modifier = Modifier
                                    .weight(0.58f)
                                    .fillMaxHeight(),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                SelectedDeviceErrorBanner(
                                    device = selectedDevice,
                                    onRequestOnlineWatch = onRequestOnlineWatch,
                                    onCancelOnlineWatch = onCancelOnlineWatch
                                )
                                OsmMapPreview(
                                    device = selectedDevice,
                                    liveTracking = uiState.liveTracking,
                                    locationHistory = uiState.selectedDeviceHistory,
                                    previewedHistoryEntry = uiState.previewedHistoryEntry,
                                    mapLayerMode = mapLayerMode,
                                    onMapLayerModeChange = onMapLayerModeChange,
                                    onStopLiveTracking = onStopLiveTracking,
                                    onSelectHistoryEntry = onSelectHistoryEntry,
                                    onClearHistoryPreview = onClearHistoryPreview,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .weight(1f)
                                )
                            }
                        }
                    } else {
                        Column(
                            modifier = Modifier.fillMaxSize(),
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            DeviceLocatorList(
                                devices = uiState.devices,
                                selectedDeviceId = selectedDevice?.installationId,
                                liveTracking = uiState.liveTracking,
                                onSelectDevice = onSelectDevice,
                                onLocateDevice = onLocateDevice,
                                onStartLiveTracking = onStartLiveTracking,
                                onStopLiveTracking = onStopLiveTracking,
                                onRequestRename = { deviceToRename = it },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .weight(0.40f)
                            )
                            SelectedDeviceErrorBanner(
                                device = selectedDevice,
                                onRequestOnlineWatch = onRequestOnlineWatch,
                                onCancelOnlineWatch = onCancelOnlineWatch
                            )
                            OsmMapPreview(
                                device = selectedDevice,
                                liveTracking = uiState.liveTracking,
                                locationHistory = uiState.selectedDeviceHistory,
                                previewedHistoryEntry = uiState.previewedHistoryEntry,
                                mapLayerMode = mapLayerMode,
                                onMapLayerModeChange = onMapLayerModeChange,
                                onStopLiveTracking = onStopLiveTracking,
                                onSelectHistoryEntry = onSelectHistoryEntry,
                                onClearHistoryPreview = onClearHistoryPreview,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .weight(0.60f)
                            )
                        }
                    }
                }
            }
        }
    }

    if (showRequestLogDialog) {
        val notifyByDeviceId = remember(uiState.devices) {
            uiState.devices.associate { it.installationId to it.notifyOnRequest }
        }
        RequestLogDialog(
            entries = uiState.requestLogs,
            unreadSinceMillis = requestLogOpenedSinceMillis,
            notifyByDeviceId = notifyByDeviceId,
            onToggleNotifyOnRequest = onToggleNotifyOnRequest,
            onClearAll = onClearRequestLog,
            onDismiss = { showRequestLogDialog = false }
        )
    }

    if (showMyQrDialog) {
        MyQrCodeDialog(
            deviceName = uiState.localSettings.deviceName.ifBlank { "Dispositivo" },
            installationId = uiState.localSettings.installationId,
            qrPayloadJson = uiState.myQrPayloadJson,
            onDismiss = { showMyQrDialog = false },
            onCopied = { msg -> scope.launch { snackbarHostState.showSnackbar(msg) } },
            onRegenerateQr = onRegenerateQr
        )
    }

    if (showSetupWizard) {
        SetupWizardDialog(
            uiState = uiState,
            onDismiss = { showSetupWizard = false },
            onSaveDeviceName = onSaveWizardDeviceName,
            onCompleteNfcSetup = onCompleteNfcSetup,
            onCompleteWizard = onCompleteSetupWizard,
            onRestoreFromBackup = onRestoreFromBackup,
            onOpenManualSetupInAdvanced = {
                showSetupWizard = false
                onOpenManualSetupInAdvanced()
            }
        )
    }

    if (showUpdateDetailsDialog && uiState.hasAvailableUpdate) {
        UpdateDetailsDialog(
            localSettings = uiState.localSettings,
            onDismiss = { showUpdateDetailsDialog = false },
            onIgnoreVersion = onDismissUpdateBanner,
            onOpenUpdater = {
                showUpdateDetailsDialog = false
                onOpenUpdater()
            }
        )
    }

    if (showPermissionWizardDialog) {
        PermissionWizardDialog(
            onDismiss = {
                showPermissionWizardDialog = false
                lastDismissedForegroundSession = appForegroundSession
                scope.launch {
                    val status = PermissionChecker.checkAllRequiredPermissions(context)
                    if (status.allGranted) {
                        PermissionChecker.cancelMissingPermissionsNotification(context)
                    }
                    missingPermissionsSummary = PermissionChecker.formatMissingPermissionsSummary(status)
                }
            }
        )
    }

    deviceToRename?.let { target ->
        RenameDialog(
            title = "Rinomina ${target.name}",
            initialValue = target.name,
            onDismiss = { deviceToRename = null },
            onConfirm = { newName ->
                onRenameDevice(target.installationId, newName)
                deviceToRename = null
            }
        )
    }
}

@Composable
private fun UpdateAvailableBanner(
    localSettings: LocalSettings,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val versionLabel = localSettings.latestKnownVersionName
        .takeIf { it.isNotBlank() }
        ?.let { if (it.startsWith("build ")) it else "v$it" }
        ?: "build ${localSettings.latestKnownVersionCode}"
    val sourceLabel = localSettings.latestVersionSourceName.ifBlank { "un altro dispositivo" }

    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.primaryContainer,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.35f)),
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .minimumInteractiveComponentSize()
            .clickable(onClick = onClick)
            .testTag("home_update_banner")
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Icon(
                imageVector = TrovaliIcons.SystemUpdate,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onPrimaryContainer,
                modifier = Modifier.size(22.dp)
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "Aggiornamento disponibile: $versionLabel",
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = "Segnalato da $sourceLabel • Tocca per dettagli",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.85f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Icon(
                imageVector = TrovaliIcons.ChevronRight,
                contentDescription = "Mostra dettagli aggiornamento",
                tint = MaterialTheme.colorScheme.onPrimaryContainer,
                modifier = Modifier.size(20.dp)
            )
        }
    }
}

@Composable
private fun MissingPermissionsBanner(
    missingSummary: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = StatusWarning.copy(alpha = 0.14f),
        border = BorderStroke(1.dp, StatusWarning.copy(alpha = 0.45f)),
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .minimumInteractiveComponentSize()
            .clickable(onClick = onClick)
            .testTag("home_missing_permissions_banner")
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Icon(
                imageVector = TrovaliIcons.WarningAmber,
                contentDescription = null,
                tint = StatusWarning,
                modifier = Modifier.size(22.dp)
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "Permessi incompleti",
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = "Mancano: $missingSummary • Tocca per completare",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Icon(
                imageVector = TrovaliIcons.ChevronRight,
                contentDescription = "Apri procedura guidata permessi",
                tint = StatusWarning,
                modifier = Modifier.size(20.dp)
            )
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun DeviceLocatorList(
    devices: List<PairedDeviceEntity>,
    selectedDeviceId: String?,
    liveTracking: LiveTrackingState?,
    onSelectDevice: (String) -> Unit,
    onLocateDevice: (PairedDeviceEntity) -> Unit,
    onStartLiveTracking: (PairedDeviceEntity) -> Unit,
    onStopLiveTracking: () -> Unit,
    onRequestRename: (PairedDeviceEntity) -> Unit,
    modifier: Modifier = Modifier
) {
    val haptic = LocalHapticFeedback.current
    var menuExpandedDeviceId by remember { mutableStateOf<String?>(null) }
    var nowMillis by remember { mutableLongStateOf(System.currentTimeMillis()) }
    val isLiveSessionActive = liveTracking?.isActive == true

    LaunchedEffect(isLiveSessionActive) {
        nowMillis = System.currentTimeMillis()
        val intervalMs = if (isLiveSessionActive) 1_000L else 30_000L
        while (true) {
            delay(intervalMs)
            nowMillis = System.currentTimeMillis()
        }
    }

    val (familyDevices, guestDevices) = remember(devices) {
        devices.partition { it.isFamily }
    }

    LazyColumn(
        modifier = modifier.testTag("devices_list"),
        contentPadding = PaddingValues(bottom = 4.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        items(familyDevices, key = { it.installationId }) { device ->
            DeviceLocatorCard(
                device = device,
                isSelected = device.installationId == selectedDeviceId,
                liveTracking = liveTracking,
                nowMillis = nowMillis,
                isMenuExpanded = menuExpandedDeviceId == device.installationId,
                onSelect = { onSelectDevice(device.installationId) },
                onOpenMenu = {
                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                    menuExpandedDeviceId = device.installationId
                },
                onDismissMenu = { menuExpandedDeviceId = null },
                onLocateDevice = { onLocateDevice(device) },
                onStartLiveTracking = { onStartLiveTracking(device) },
                onStopLiveTracking = onStopLiveTracking,
                onRequestRename = {
                    menuExpandedDeviceId = null
                    onRequestRename(device)
                }
            )
        }

        if (familyDevices.isNotEmpty() && guestDevices.isNotEmpty()) {
            item(key = "family_guest_divider") {
                HorizontalDivider(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 2.dp)
                        .testTag("family_guest_divider"),
                    thickness = 1.dp,
                    color = MaterialTheme.colorScheme.outline.copy(alpha = 0.25f)
                )
            }
        }

        items(guestDevices, key = { it.installationId }) { device ->
            DeviceLocatorCard(
                device = device,
                isSelected = device.installationId == selectedDeviceId,
                liveTracking = liveTracking,
                nowMillis = nowMillis,
                isMenuExpanded = menuExpandedDeviceId == device.installationId,
                onSelect = { onSelectDevice(device.installationId) },
                onOpenMenu = {
                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                    menuExpandedDeviceId = device.installationId
                },
                onDismissMenu = { menuExpandedDeviceId = null },
                onLocateDevice = { onLocateDevice(device) },
                onStartLiveTracking = { onStartLiveTracking(device) },
                onStopLiveTracking = onStopLiveTracking,
                onRequestRename = {
                    menuExpandedDeviceId = null
                    onRequestRename(device)
                }
            )
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun DeviceLocatorCard(
    device: PairedDeviceEntity,
    isSelected: Boolean,
    liveTracking: LiveTrackingState?,
    nowMillis: Long,
    isMenuExpanded: Boolean,
    onSelect: () -> Unit,
    onOpenMenu: () -> Unit,
    onDismissMenu: () -> Unit,
    onLocateDevice: () -> Unit,
    onStartLiveTracking: () -> Unit,
    onStopLiveTracking: () -> Unit,
    onRequestRename: () -> Unit
) {
    val isLiveSessionActive = liveTracking?.isActive == true
    val isBusy = device.statusEnum == RequestStatus.PENDING || device.isStage2Running
    val isLiveOnThisDevice = isLiveSessionActive && liveTracking.deviceId == device.installationId
    val isOnlineWatchActive = device.isOnlineWatchActive(nowMillis)

    Box(modifier = Modifier.fillMaxWidth()) {
        Surface(
            shape = RoundedCornerShape(16.dp),
            color = if (isSelected) {
                MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f)
            } else {
                MaterialTheme.colorScheme.surfaceContainer
            },
            border = if (isSelected) {
                BorderStroke(1.5.dp, MaterialTheme.colorScheme.primary)
            } else {
                BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.35f))
            },
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(16.dp))
                .combinedClickable(
                    onClick = onSelect,
                    onLongClick = onOpenMenu
                )
                .testTag("device_row_${device.installationId}")
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    modifier = Modifier.weight(1f),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    val isCachedStale = device.lastStage == LocationProtocol.STAGE_FAST_CACHED ||
                        device.lastStage == LocationProtocol.STAGE_FAST_CACHED_TIMEOUT
                    val isUncertainStage2 = (device.lastStage == LocationProtocol.STAGE_PRECISE ||
                        device.lastStage == LocationProtocol.STAGE_PRECISE_TIMEOUT) &&
                        (device.lastAccuracyMeters ?: 0f) > 100f
                    val isUncertainNetwork = isUncertainStage2 && device.lastSatellitesUsed == 0
                    Icon(
                        imageVector = TrovaliIcons.PhoneAndroid,
                        contentDescription = null,
                        tint = when {
                            isLiveOnThisDevice -> MaterialTheme.colorScheme.primary
                            device.statusEnum == RequestStatus.ERROR -> StatusError
                            device.statusEnum == RequestStatus.PENDING || device.isStage2Running -> StatusWarning
                            isCachedStale || isUncertainStage2 -> StatusWarning
                            device.statusEnum == RequestStatus.FAST_RECEIVED ||
                                device.statusEnum == RequestStatus.PRECISE_RECEIVED -> StatusSuccess
                            else -> MaterialTheme.colorScheme.onSurfaceVariant
                        },
                        modifier = Modifier.size(22.dp)
                    )
                    Spacer(modifier = Modifier.width(10.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = device.name,
                            style = MaterialTheme.typography.titleMedium,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                        val subtitle = when {
                            isLiveOnThisDevice -> {
                                val secLeft = liveTracking.remainingSeconds(nowMillis)
                                "Live • stop tra ${secLeft}s"
                            }
                            device.statusEnum == RequestStatus.PENDING -> "Richiesta in corso…"
                            device.isStage2Running && isCachedStale -> "Posizione obsoleta (cache) • Affinamento GPS…"
                            device.isStage2Running -> "Fix rapido ricevuto • Affinamento GPS…"
                            isOnlineWatchActive -> "Avviso online attivo (24h)"
                            device.statusEnum == RequestStatus.ERROR -> "Errore ultimo rilevamento"
                            device.hasCoordinates -> {
                                val timeLabel = formatElapsedOrDateTime(
                                    fixTimestampMillis = device.lastFixTimestampMillis,
                                    nowMillis = nowMillis
                                )
                                when {
                                    device.lastStage == LocationProtocol.STAGE_FAST_CACHED ->
                                        "Posizione obsoleta (cache) • $timeLabel"
                                    device.lastStage == LocationProtocol.STAGE_FAST_CACHED_TIMEOUT ->
                                        "Posizione obsoleta (cache) • Timeout Fase 2 • $timeLabel"
                                    isUncertainNetwork ->
                                        "Posizione incerta (solo rete) • $timeLabel"
                                    isUncertainStage2 ->
                                        "Posizione imprecisa • $timeLabel"
                                    (device.lastStage == LocationProtocol.STAGE_PRECISE ||
                                        device.lastStage == LocationProtocol.STAGE_PRECISE_TIMEOUT) &&
                                        device.lastSatellitesUsed == 0 ->
                                        "Wi-Fi/rete • $timeLabel"
                                    device.lastStage == LocationProtocol.STAGE_PRECISE_TIMEOUT ||
                                        device.lastStage == LocationProtocol.STAGE_FAST_TIMEOUT ->
                                        "Timeout Fase 2 • $timeLabel"
                                    else -> timeLabel
                                }
                            }
                            else -> "Pronto per la localizzazione"
                        }
                        Text(
                            text = subtitle,
                            style = MaterialTheme.typography.bodySmall,
                            color = when {
                                isLiveOnThisDevice -> MaterialTheme.colorScheme.primary
                                isOnlineWatchActive -> MaterialTheme.colorScheme.secondary
                                device.statusEnum == RequestStatus.ERROR -> StatusError
                                (isCachedStale || isUncertainStage2) && !device.isStage2Running -> StatusWarning
                                else -> MaterialTheme.colorScheme.onSurfaceVariant
                            },
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }

                Spacer(modifier = Modifier.width(8.dp))

                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (isLiveOnThisDevice) {
                        Button(
                            onClick = onStopLiveTracking,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = MaterialTheme.colorScheme.error,
                                contentColor = MaterialTheme.colorScheme.onError
                            ),
                            shape = RoundedCornerShape(12.dp),
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("live_track_button_${device.installationId}")
                        ) {
                            Icon(
                                imageVector = TrovaliIcons.Stop,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(text = "Stop", maxLines = 1)
                        }
                    } else {
                        FilledTonalButton(
                            onClick = onStartLiveTracking,
                            shape = RoundedCornerShape(12.dp),
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("live_track_button_${device.installationId}")
                        ) {
                            Icon(
                                imageVector = TrovaliIcons.Timeline,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(text = "Live", maxLines = 1)
                        }
                    }

                    Button(
                        onClick = onLocateDevice,
                        enabled = !isBusy && !isLiveOnThisDevice,
                        shape = RoundedCornerShape(12.dp),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("locate_button_${device.installationId}")
                    ) {
                        if (isBusy) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(16.dp),
                                strokeWidth = 2.dp,
                                color = MaterialTheme.colorScheme.onPrimary
                            )
                        } else {
                            Icon(
                                imageVector = TrovaliIcons.MyLocation,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp)
                            )
                        }
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(text = "Localizza", maxLines = 1)
                    }
                }
            }
        }

        DropdownMenu(
            expanded = isMenuExpanded,
            onDismissRequest = onDismissMenu
        ) {
            DropdownMenuItem(
                text = { Text("Rinomina") },
                leadingIcon = {
                    Icon(
                        imageVector = Icons.Filled.Edit,
                        contentDescription = null
                    )
                },
                onClick = onRequestRename,
                modifier = Modifier.testTag("quick_rename_device_${device.installationId}")
            )
        }
    }
}

@Composable
private fun SelectedDeviceErrorBanner(
    device: PairedDeviceEntity?,
    onRequestOnlineWatch: (PairedDeviceEntity) -> Unit,
    onCancelOnlineWatch: (PairedDeviceEntity) -> Unit
) {
    val isWatchActive = device?.isOnlineWatchActive(System.currentTimeMillis()) == true
    val errorMsg = device?.takeIf { it.statusEnum == RequestStatus.ERROR }?.lastErrorMessage
    val showError = !isWatchActive && !errorMsg.isNullOrBlank()

    AnimatedVisibility(visible = device != null && (isWatchActive || showError)) {
        if (device != null && isWatchActive) {
            Surface(
                color = MaterialTheme.colorScheme.secondaryContainer,
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("online_watch_active_banner")
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = TrovaliIcons.NotificationsActive,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSecondaryContainer,
                        modifier = Modifier.size(20.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = "Avviso attivo (24h): riceverai la posizione appena ${device.name} torna online.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSecondaryContainer,
                        modifier = Modifier.weight(1f)
                    )
                    TextButton(
                        onClick = { onCancelOnlineWatch(device) },
                        modifier = Modifier.testTag("cancel_online_watch_button")
                    ) {
                        Text("Annulla")
                    }
                }
            }
        } else if (device != null && !errorMsg.isNullOrBlank()) {
            Surface(
                color = MaterialTheme.colorScheme.errorContainer,
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = TrovaliIcons.ErrorOutline,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onErrorContainer,
                            modifier = Modifier.size(20.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = errorMsg,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onErrorContainer
                        )
                    }
                    FilledTonalButton(
                        onClick = { onRequestOnlineWatch(device) },
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("notify_when_online_button")
                    ) {
                        Icon(
                            imageVector = TrovaliIcons.NotificationsActive,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("Avvisami quando torna online (24h)")
                    }
                }
            }
        }
    }
}

@Composable
private fun EmptyDevicesHomeState(
    isConfigured: Boolean,
    hasMyQrReady: Boolean,
    onStartSetup: () -> Unit,
    onShowMyQr: () -> Unit,
    onOpenSettings: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(24.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Surface(
            color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.4f),
            shape = RoundedCornerShape(24.dp),
            modifier = Modifier.size(80.dp)
        ) {
            BoxWithConstraints(contentAlignment = Alignment.Center) {
                Icon(
                    imageVector = TrovaliIcons.MyLocation,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(40.dp)
                )
            }
        }
        Spacer(modifier = Modifier.height(20.dp))
        Text(
            text = if (isConfigured) "Nessun dispositivo associato" else "Configura Trovali",
            style = MaterialTheme.typography.titleLarge,
            textAlign = TextAlign.Center
        )
        Spacer(modifier = Modifier.height(8.dp))
        Text(
            text = if (isConfigured) {
                "Mostra il tuo QR code a un dispositivo Famiglia o Ospite per collegarti, oppure apri Impostazioni per scansionare un altro telefono."
            } else {
                "Avvia la configurazione guidata per impostare il nome del dispositivo, i permessi e ricevere la configurazione via NFC."
            },
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center
        )
        Spacer(modifier = Modifier.height(20.dp))
        if (isConfigured) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                if (hasMyQrReady) {
                    Button(
                        onClick = onShowMyQr,
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("empty_show_my_qr_button")
                    ) {
                        Icon(TrovaliIcons.QrCode2, contentDescription = null)
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("Mostra il mio QR")
                    }
                }
                FilledTonalButton(
                    onClick = onOpenSettings,
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("empty_open_settings_button")
                ) {
                    Icon(Icons.Filled.Settings, contentDescription = null)
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("Vai alle Impostazioni")
                }
            }
        } else {
            Button(
                onClick = onStartSetup,
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("empty_start_setup_button")
            ) {
                Icon(Icons.Filled.PlayArrow, contentDescription = null)
                Spacer(modifier = Modifier.width(8.dp))
                Text("Avvia configurazione")
            }
        }
    }
}

internal fun formatElapsedOrDateTime(
    fixTimestampMillis: Long?,
    nowMillis: Long = System.currentTimeMillis()
): String {
    if (fixTimestampMillis == null || fixTimestampMillis <= 0L) {
        return "Posizione salvata"
    }
    val diffMs = nowMillis - fixTimestampMillis
    if (diffMs < 0L) {
        return SimpleDateFormat("dd/MM/yyyy HH:mm", Locale.getDefault()).format(Date(fixTimestampMillis))
    }
    val totalSeconds = diffMs / 1000L
    if (totalSeconds < 60L) {
        return "Adesso"
    }
    val totalMinutes = totalSeconds / 60L
    if (totalMinutes < 60L) {
        return "$totalMinutes min fa"
    }
    val totalHours = totalMinutes / 60L
    if (totalHours < 24L) {
        return if (totalHours == 1L) "1 ora fa" else "$totalHours ore fa"
    }
    val totalDays = totalHours / 24L
    if (totalDays < 7L) {
        return if (totalDays == 1L) "1 giorno fa" else "$totalDays giorni fa"
    }
    return SimpleDateFormat("dd/MM/yyyy HH:mm", Locale.getDefault()).format(Date(fixTimestampMillis))
}
