package com.example.ui

import android.Manifest
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Share
import com.example.ui.components.TrovaliIcons
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.BuildConfig
import com.example.data.model.DeviceRole
import com.example.data.model.FcmRegistrationState
import com.example.data.model.PairedDeviceEntity
import com.example.data.model.SelfMembershipMode
import com.example.permissions.PermissionChecker
import com.example.qr.QrScannerDialog
import com.example.ui.theme.StatusError
import com.example.ui.theme.StatusSuccess
import com.example.ui.theme.StatusWarning
import com.example.update.AppUpdateManager
import com.example.update.AppUpdateState
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    uiState: TrovaliUiState,
    snackbarHostState: SnackbarHostState,
    viewModel: TrovaliViewModel,
    initialTab: Int = 0,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()

    var selectedTab by rememberSaveable(initialTab) { mutableIntStateOf(initialTab.coerceIn(0, 1)) }
    var showMyQrDialog by remember { mutableStateOf(false) }
    var showEditMyNameDialog by remember { mutableStateOf(false) }
    var showEditUpdateRepoDialog by remember { mutableStateOf(false) }
    var showPermissionWizardDialog by remember { mutableStateOf(false) }
    var scannerTargetDeviceId by remember { mutableStateOf<String?>(null) }
    var showScannerDialog by remember { mutableStateOf(false) }
    var deviceToRename by remember { mutableStateOf<PairedDeviceEntity?>(null) }
    var deviceToViewToken by remember { mutableStateOf<PairedDeviceEntity?>(null) }
    var deviceToDelete by remember { mutableStateOf<PairedDeviceEntity?>(null) }
    var showUpdateDetailsDialog by remember { mutableStateOf(false) }
    var showNfcSendDialog by remember { mutableStateOf(false) }
    var isSharingLatestApk by remember { mutableStateOf(false) }
    var pendingRestoreConfigUri by remember { mutableStateOf<Uri?>(null) }
    val nfcSenderState by viewModel.nfcSenderState.collectAsStateWithLifecycle()

    var permissionRefreshTick by remember { mutableIntStateOf(0) }
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                permissionRefreshTick++
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val googleServicesPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri -> uri?.let { viewModel.importGoogleServicesFromUri(it) } }

    val serviceAccountPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri -> uri?.let { viewModel.importServiceAccountFromUri(it) } }

    val exportBackupLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/octet-stream")
    ) { uri -> uri?.let { viewModel.exportConfigBackupToUri(it) } }

    val importBackupLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            pendingRestoreConfigUri = uri
        }
    }

    val fineLocationLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) { permissionRefreshTick++ }

    val bgLocationLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { permissionRefreshTick++ }

    val notificationsLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { permissionRefreshTick++ }

    val cameraLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { permissionRefreshTick++ }

    val unusedAppRestrictionsLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult()
    ) { permissionRefreshTick++ }

    var permStatus by remember {
        mutableStateOf(readPermissionSnapshotSync(context))
    }
    LaunchedEffect(permissionRefreshTick) {
        permStatus = readPermissionSnapshotAsync(context)
    }
    val canInstallPackages = remember(permissionRefreshTick) {
        AppUpdateManager.canRequestPackageInstalls(context)
    }

    Scaffold(
        snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
        topBar = {
            TopAppBar(
                title = { Text("Impostazioni") },
                navigationIcon = {
                    IconButton(
                        onClick = onBack,
                        modifier = Modifier.testTag("settings_back_button")
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = "Torna alla schermata principale"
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
        ) {
            PrimaryTabRow(
                selectedTabIndex = selectedTab,
                containerColor = MaterialTheme.colorScheme.surface
            ) {
                Tab(
                    selected = selectedTab == 0,
                    onClick = { selectedTab = 0 },
                    text = {
                        Text(
                            text = "Dispositivi",
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    },
                    modifier = Modifier.testTag("settings_tab_devices")
                )
                Tab(
                    selected = selectedTab == 1,
                    onClick = { selectedTab = 1 },
                    text = {
                        Text(
                            text = "Avanzate",
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    },
                    modifier = Modifier.testTag("settings_tab_diagnostics")
                )
            }

            val devicesTabScrollState = rememberScrollState()
            val diagnosticsTabScrollState = rememberScrollState()

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .verticalScroll(if (selectedTab == 0) devicesTabScrollState else diagnosticsTabScrollState)
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Column(
                    modifier = Modifier
                        .widthIn(max = 680.dp)
                        .fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(16.dp)
                ) {
                    if (selectedTab == 0) {
                        // Scheda 1: Questo dispositivo & QR Code
                        SettingsSectionCard(title = "Questo dispositivo") {
                            val settings = uiState.localSettings
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Row(
                                    modifier = Modifier.weight(1f),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Text(
                                        text = settings.deviceName.ifBlank { "Dispositivo" },
                                        style = MaterialTheme.typography.titleMedium,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f, fill = false)
                                    )
                                    MembershipModePill(mode = settings.selfMembershipMode)
                                }
                                IconButton(
                                    onClick = { showEditMyNameDialog = true },
                                    modifier = Modifier.testTag("edit_local_name_button")
                                ) {
                                    Icon(Icons.Filled.Edit, contentDescription = "Rinomina questo dispositivo")
                                }
                            }

                            Button(
                                onClick = { showMyQrDialog = true },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("show_my_qr_button")
                            ) {
                                Icon(TrovaliIcons.QrCode2, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(modifier = Modifier.width(8.dp))
                                Text("Mostra il mio QR")
                            }
                        }

                        // Dispositivi associati & Backup JSON
                        SettingsSectionCard(title = "Dispositivi associati (${uiState.devices.size})") {
                            Button(
                                onClick = {
                                    scannerTargetDeviceId = null
                                    showScannerDialog = true
                                },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("add_device_qr_button")
                            ) {
                                Icon(TrovaliIcons.QrCodeScanner, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(modifier = Modifier.width(8.dp))
                                Text("Aggiungi dispositivo tramite QR")
                            }

                            FilledTonalButton(
                                onClick = { showNfcSendDialog = true },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("open_nfc_provisioning_button")
                            ) {
                                Icon(TrovaliIcons.Nfc, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(modifier = Modifier.width(8.dp))
                                Text("Configura nuovo telefono (NFC)")
                            }

                            if (uiState.devices.isEmpty()) {
                                Text(
                                    text = "Nessun dispositivo ancora associato. Mostra il tuo QR o scansiona il QR code di un altro telefono.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            } else {
                                uiState.devices.forEach { device ->
                                    PairedDeviceManageRow(
                                        device = device,
                                        onRename = { deviceToRename = device },
                                        onViewToken = { deviceToViewToken = device },
                                        onRescanQr = {
                                            scannerTargetDeviceId = device.installationId
                                            showScannerDialog = true
                                        },
                                        onDelete = { deviceToDelete = device }
                                    )
                                }
                            }

                            HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.25f))

                            Text(
                                text = "I dispositivi nell'elenco possono localizzarsi a vicenda. Se elimini un dispositivo, viene rimosso solo da questo telefono e le sue richieste future saranno bloccate; sull'altro telefono resterai visibile finché non ti eliminerà a sua volta.",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }

                        // Sicurezza, tentativi bloccati e dispositivi espulsi
                        SettingsSectionCard(title = "Sicurezza e dispositivi espulsi") {
                            val blockedEntries = uiState.blockedOrBannedDevices
                            if (blockedEntries.isEmpty()) {
                                Text(
                                    text = "Nessun tentativo non autorizzato o dispositivo espulso rilevato.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            } else {
                                Text(
                                    text = "Richieste ricevute da dispositivi non autorizzati o rimossi, oppure dispositivi espulsi.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                blockedEntries.forEach { entry ->
                                    SecurityDeviceRow(
                                        entry = entry,
                                        onBan = {
                                            viewModel.banDevice(
                                                deviceId = entry.installationId,
                                                name = entry.name,
                                                token = entry.fcmToken
                                            )
                                        },
                                        onUnban = { viewModel.unbanDevice(entry.installationId) },
                                        onDismissAttempt = { viewModel.dismissBlockedAttempt(entry.installationId) }
                                    )
                                }
                            }
                        }

                        // Parametri di localizzazione
                        SettingsSectionCard(title = "Parametri di localizzazione") {
                            val s = uiState.localSettings
                            Text(
                                text = "Applicati alle ricerche avviate da questo telefono; la Fase 2 combina automaticamente GPS e rete dando priorità ai satelliti.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            ThresholdStepperRow(
                                label = "Fase 1 — Timeout rapido",
                                valueText = "${s.fastTimeoutSec} s",
                                onDecrease = {
                                    viewModel.updateLocationThresholds(
                                        s.fastTimeoutSec - 5,
                                        s.preciseTimeoutSec,
                                        s.maxAccuracyMeters,
                                        s.minSatellites
                                    )
                                },
                                onIncrease = {
                                    viewModel.updateLocationThresholds(
                                        s.fastTimeoutSec + 5,
                                        s.preciseTimeoutSec,
                                        s.maxAccuracyMeters,
                                        s.minSatellites
                                    )
                                }
                            )
                            ThresholdStepperRow(
                                label = "Fase 2 — Timeout preciso",
                                valueText = "${s.preciseTimeoutSec} s",
                                onDecrease = {
                                    viewModel.updateLocationThresholds(
                                        s.fastTimeoutSec,
                                        s.preciseTimeoutSec - 5,
                                        s.maxAccuracyMeters,
                                        s.minSatellites
                                    )
                                },
                                onIncrease = {
                                    viewModel.updateLocationThresholds(
                                        s.fastTimeoutSec,
                                        s.preciseTimeoutSec + 5,
                                        s.maxAccuracyMeters,
                                        s.minSatellites
                                    )
                                }
                            )
                            ThresholdStepperRow(
                                label = "Fase 2 — Precisione richiesta",
                                valueText = "< ${s.maxAccuracyMeters} m",
                                onDecrease = {
                                    viewModel.updateLocationThresholds(
                                        s.fastTimeoutSec,
                                        s.preciseTimeoutSec,
                                        s.maxAccuracyMeters + 5,
                                        s.minSatellites
                                    )
                                },
                                onIncrease = {
                                    viewModel.updateLocationThresholds(
                                        s.fastTimeoutSec,
                                        s.preciseTimeoutSec,
                                        s.maxAccuracyMeters - 5,
                                        s.minSatellites
                                    )
                                },
                                decreaseContentDescription = "Riduci precisione richiesta (più metri)",
                                increaseContentDescription = "Aumenta precisione richiesta (meno metri)"
                            )
                            ThresholdStepperRow(
                                label = "Fase 2 — Satelliti minimi",
                                valueText = if (s.minSatellites == 0) "Disattivato" else "${s.minSatellites} sat.",
                                onDecrease = {
                                    viewModel.updateLocationThresholds(
                                        s.fastTimeoutSec,
                                        s.preciseTimeoutSec,
                                        s.maxAccuracyMeters,
                                        s.minSatellites - 1
                                    )
                                },
                                onIncrease = {
                                    viewModel.updateLocationThresholds(
                                        s.fastTimeoutSec,
                                        s.preciseTimeoutSec,
                                        s.maxAccuracyMeters,
                                        s.minSatellites + 1
                                    )
                                }
                            )

                            FilledTonalButton(
                                onClick = { viewModel.propagateLocationSettingsToPeers() },
                                enabled = !uiState.isPropagatingSettings &&
                                    s.selfMembershipMode != SelfMembershipMode.GUEST_ONLY,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("propagate_settings_button")
                            ) {
                                if (uiState.isPropagatingSettings) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(18.dp),
                                        strokeWidth = 2.dp
                                    )
                                } else {
                                    Icon(TrovaliIcons.Sync, contentDescription = null, modifier = Modifier.size(18.dp))
                                }
                                Spacer(modifier = Modifier.width(8.dp))
                                Text("Propaga parametri alla Famiglia")
                            }
                            if (s.selfMembershipMode == SelfMembershipMode.GUEST_ONLY) {
                                Text(
                                    text = "Solo i membri Famiglia possono inviare o ricevere parametri propagati.",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    } else {
                        // Scheda 2 (Avanzate): Aggiornamento in-app, Configurazione JSON e Diagnostica
                        AppUpdateSectionCard(
                            uiState = uiState,
                            canInstallPackages = canInstallPackages,
                            isSharingLatestApk = isSharingLatestApk,
                            onEditRepo = { showEditUpdateRepoDialog = true },
                            onShareLatestApk = {
                                if (!isSharingLatestApk) {
                                    isSharingLatestApk = true
                                    viewModel.fetchLatestApkShareLink(
                                        onReady = { subject, shareText ->
                                            val sendIntent = Intent(Intent.ACTION_SEND).apply {
                                                type = "text/plain"
                                                putExtra(Intent.EXTRA_SUBJECT, subject)
                                                putExtra(Intent.EXTRA_TEXT, shareText)
                                            }
                                            runCatching {
                                                context.startActivity(
                                                    Intent.createChooser(sendIntent, "Condividi link APK Trovali")
                                                )
                                            }
                                        },
                                        onFinished = { isSharingLatestApk = false }
                                    )
                                }
                            },
                            onCheckForUpdate = { viewModel.checkForAppUpdate() },
                            onDownloadAndVerify = { release -> viewModel.downloadAndVerifyAppUpdate(release) },
                            onInstallApk = { apkPath -> viewModel.installVerifiedApk(apkPath) }
                        )

                        SettingsSectionCard(title = "Configurazione Firebase e Google Cloud") {
                            val fbConfig = uiState.credentials.firebaseConfig
                            val bundledProject = uiState.credentials.bundledFirebaseProjectId
                            val saConfig = uiState.credentials.serviceAccountConfig

                            Text(
                                text = "Configurazione Firebase integrata nell'app; importa qui il file JSON del Service Account.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )

                            CredentialItemRow(
                                label = "1. Google Firebase (google-services.json)",
                                detail = when {
                                    fbConfig != null -> buildString {
                                        append("Override manuale — Progetto: ${fbConfig.projectId}")
                                        if (fbConfig.packageName.isNotBlank() && fbConfig.packageName != context.packageName) {
                                            append(" (package JSON: ${fbConfig.packageName})")
                                        }
                                    }
                                    !bundledProject.isNullOrBlank() -> "Integrato nell'APK — Progetto: $bundledProject"
                                    else -> "Non configurato"
                                },
                                configured = uiState.credentials.isFirebaseReady,
                                onImport = {
                                    googleServicesPicker.launch(arrayOf("application/json", "text/plain", "*/*"))
                                },
                                onClear = if (fbConfig != null) {
                                    { viewModel.clearFirebaseConfig() }
                                } else {
                                    null
                                },
                                testTagPrefix = "firebase_json"
                            )

                            HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.25f))

                            CredentialItemRow(
                                label = "2. Google Cloud Service Account (.json)",
                                detail = if (saConfig != null) {
                                    "${saConfig.clientEmail} • Progetto: ${saConfig.projectId}"
                                } else {
                                    "Non importato"
                                },
                                configured = saConfig != null,
                                onImport = {
                                    serviceAccountPicker.launch(arrayOf("application/json", "text/plain", "*/*"))
                                },
                                onClear = if (saConfig != null) {
                                    { viewModel.clearServiceAccountConfig() }
                                } else {
                                    null
                                },
                                testTagPrefix = "service_account_json"
                            )
                        }

                        // Backup e ripristino configurazione
                        SettingsSectionCard(title = "Backup configurazione") {
                            Text(
                                text = "Esporta o ripristina in un unico file cifrato dispositivi, credenziali JSON, preferenze, cronologia e registro.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                OutlinedButton(
                                    onClick = {
                                        exportBackupLauncher.launch(
                                            com.example.data.local.DeviceBackupManager.buildDefaultBackupFileName()
                                        )
                                    },
                                    enabled = !uiState.isCompletingWizard,
                                    modifier = Modifier
                                        .weight(1f)
                                        .defaultMinSize(minHeight = 48.dp)
                                        .testTag("export_config_button")
                                ) {
                                    Icon(TrovaliIcons.Download, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text("Esporta")
                                }
                                OutlinedButton(
                                    onClick = { importBackupLauncher.launch(arrayOf("*/*")) },
                                    enabled = !uiState.isCompletingWizard,
                                    modifier = Modifier
                                        .weight(1f)
                                        .defaultMinSize(minHeight = 48.dp)
                                        .testTag("import_config_button")
                                ) {
                                    Icon(TrovaliIcons.UploadFile, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text("Ripristina")
                                }
                            }
                            if (uiState.isCompletingWizard) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(18.dp),
                                        strokeWidth = 2.dp
                                    )
                                    Text(
                                        text = "Ripristino configurazione in corso…",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        }

                        // Diagnostica e permessi
                        SettingsSectionCard(title = "Diagnostica e permessi") {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    val stateText = when (uiState.fcmState) {
                                        FcmRegistrationState.NOT_CONFIGURED -> "FCM non configurato"
                                        FcmRegistrationState.PENDING -> "Registrazione FCM in corso…"
                                        FcmRegistrationState.READY -> "FCM attivo e registrato"
                                        FcmRegistrationState.ERROR -> "Errore registrazione FCM"
                                    }
                                    Text(stateText, style = MaterialTheme.typography.titleSmall)
                                    val tokenPreview = uiState.localSettings.fcmToken
                                        .takeIf { it.isNotBlank() }
                                        ?.let { "${it.take(18)}…${it.takeLast(12)}" }
                                        ?: uiState.fcmErrorDetail
                                        ?: "Nessun token disponibile"
                                    Text(
                                        text = tokenPreview,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                IconButton(
                                    onClick = { viewModel.refreshFcmToken() },
                                    enabled = !uiState.isRefreshingToken,
                                    modifier = Modifier.testTag("refresh_fcm_button")
                                ) {
                                    Icon(Icons.Filled.Refresh, contentDescription = "Aggiorna token FCM")
                                }
                            }

                            HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.25f))

                            PermissionStatusRow(
                                title = "Posizione precisa (GPS)",
                                granted = permStatus.fineLocation,
                                onAction = {
                                    fineLocationLauncher.launch(
                                        arrayOf(
                                            Manifest.permission.ACCESS_FINE_LOCATION,
                                            Manifest.permission.ACCESS_COARSE_LOCATION
                                        )
                                    )
                                }
                            )

                            PermissionStatusRow(
                                title = "Posizione in background ('Consenti sempre')",
                                granted = permStatus.backgroundLocation,
                                onAction = {
                                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && permStatus.fineLocation) {
                                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                                            PermissionChecker.openAppDetailsSettings(context)
                                        } else {
                                            bgLocationLauncher.launch(Manifest.permission.ACCESS_BACKGROUND_LOCATION)
                                        }
                                    } else {
                                        PermissionChecker.openAppDetailsSettings(context)
                                    }
                                }
                            )

                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                                PermissionStatusRow(
                                    title = "Notifiche (servizio posizione)",
                                    granted = permStatus.notifications,
                                    onAction = {
                                        notificationsLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                                    }
                                )
                            }

                            PermissionStatusRow(
                                title = "Fotocamera (lettura QR, facoltativa)",
                                granted = permStatus.camera,
                                onAction = { cameraLauncher.launch(Manifest.permission.CAMERA) }
                            )

                            PermissionStatusRow(
                                title = "Batteria senza restrizioni",
                                granted = permStatus.ignoringBatteryOptimizations,
                                onAction = { PermissionChecker.requestIgnoreBatteryOptimization(context) }
                            )

                            PermissionStatusRow(
                                title = "App attiva se inutilizzata (no pausa)",
                                granted = permStatus.unusedAppRestrictionsDisabled,
                                onAction = {
                                    runCatching {
                                        unusedAppRestrictionsLauncher.launch(
                                            PermissionChecker.createManageUnusedAppRestrictionsIntent(context)
                                        )
                                    }.onFailure {
                                        PermissionChecker.openAppDetailsSettings(context)
                                    }
                                }
                            )

                            FilledTonalButton(
                                onClick = { showPermissionWizardDialog = true },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("open_permission_wizard_button")
                            ) {
                                Icon(
                                    imageVector = TrovaliIcons.Security,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Text("Avvia procedura guidata permessi")
                            }

                            val s = uiState.localSettings
                            if (uiState.hasAvailableUpdate) {
                                HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.25f))

                                val detectedName = s.latestKnownVersionName
                                    .takeIf { it.isNotBlank() }
                                    ?.let { if (it.startsWith("build ")) it else "v$it" }
                                    ?: "build ${s.latestKnownVersionCode}"
                                Surface(
                                    shape = RoundedCornerShape(12.dp),
                                    color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.65f),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(12.dp))
                                        .minimumInteractiveComponentSize()
                                        .clickable { showUpdateDetailsDialog = true }
                                        .testTag("settings_update_available_row")
                                ) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(horizontal = 12.dp, vertical = 10.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                                    ) {
                                        Icon(
                                            imageVector = TrovaliIcons.SystemUpdate,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.onPrimaryContainer,
                                            modifier = Modifier.size(18.dp)
                                        )
                                        Text(
                                            text = "Aggiornamento disponibile: $detectedName",
                                            style = MaterialTheme.typography.labelMedium,
                                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                                            modifier = Modifier.weight(1f),
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Icon(
                                            imageVector = TrovaliIcons.ChevronRight,
                                            contentDescription = "Apri dettagli aggiornamento",
                                            tint = MaterialTheme.colorScheme.onPrimaryContainer,
                                            modifier = Modifier.size(18.dp)
                                        )
                                    }
                                }
                            }
                        }

                        // Informazioni tecniche e ultima posizione (copia al tocco)
                        SettingsSectionCard(title = "Informazioni") {
                            val s = uiState.localSettings
                            InfoCopyRow(
                                label = "ID",
                                value = s.installationId.ifBlank { "Non disponibile" },
                                enabled = s.installationId.isNotBlank(),
                                testTag = "info_copy_id_row",
                                onClick = {
                                    copyTextToClipboard(context, "Trovali ID dispositivo", s.installationId)
                                    scope.launch { snackbarHostState.showSnackbar("ID dispositivo copiato.") }
                                }
                            )

                            val tokenPreview = s.fcmToken
                                .takeIf { it.isNotBlank() }
                                ?.let { "${it.take(18)}…${it.takeLast(12)}" }
                                ?: "Nessun token disponibile"
                            InfoCopyRow(
                                label = "Token",
                                value = tokenPreview,
                                enabled = s.fcmToken.isNotBlank(),
                                testTag = "info_copy_token_row",
                                onClick = {
                                    copyTextToClipboard(context, "Trovali FCM Token", s.fcmToken)
                                    scope.launch { snackbarHostState.showSnackbar("Token FCM copiato.") }
                                }
                            )

                            val hasLastLocal = s.lastLocalLatitude != null && s.lastLocalLongitude != null
                            val lastLocalValue = if (hasLastLocal) {
                                val acc = s.lastLocalAccuracyMeters?.let { "±${it.roundToInt()} m" } ?: ""
                                val ts = s.lastLocalTimestampMillis?.let {
                                    SimpleDateFormat("dd/MM HH:mm:ss", Locale.getDefault()).format(Date(it))
                                }.orEmpty()
                                val coords = "${"%.5f".format(Locale.US, s.lastLocalLatitude)}, ${"%.5f".format(Locale.US, s.lastLocalLongitude)}"
                                val meta = listOfNotNull(
                                    acc.takeIf { it.isNotBlank() }?.let { "($it)" },
                                    ts.takeIf { it.isNotBlank() }
                                ).joinToString(" • ")
                                val requesterLine = when {
                                    !s.lastLocalRequesterName.isNullOrBlank() && !s.lastLocalRequesterId.isNullOrBlank() ->
                                        "Da: ${s.lastLocalRequesterName} (ID: ${s.lastLocalRequesterId})"
                                    !s.lastLocalRequesterId.isNullOrBlank() ->
                                        "Da ID: ${s.lastLocalRequesterId}"
                                    !s.lastLocalRequesterName.isNullOrBlank() ->
                                        "Da: ${s.lastLocalRequesterName}"
                                    else -> null
                                }
                                listOfNotNull(
                                    if (meta.isNotBlank()) "$coords $meta" else coords,
                                    requesterLine
                                ).joinToString("\n")
                            } else {
                                "Nessuna rilevazione locale ancora eseguita"
                            }
                            InfoCopyRow(
                                label = "Ultima posizione acquisita",
                                value = lastLocalValue,
                                enabled = hasLastLocal,
                                testTag = "info_copy_last_location_row",
                                onClick = {
                                    copyTextToClipboard(context, "Ultima posizione acquisita", lastLocalValue)
                                    scope.launch { snackbarHostState.showSnackbar("Ultima posizione copiata.") }
                                }
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(24.dp))
                }
            }
        }
    }

    if (showMyQrDialog) {
        MyQrCodeDialog(
            deviceName = uiState.localSettings.deviceName.ifBlank { "Dispositivo" },
            installationId = uiState.localSettings.installationId,
            qrPayloadJson = uiState.myQrPayloadJson,
            onDismiss = { showMyQrDialog = false },
            onCopied = { msg -> scope.launch { snackbarHostState.showSnackbar(msg) } },
            onRegenerateQr = { viewModel.regenerateQrSecret() }
        )
    }

    if (showEditMyNameDialog) {
        RenameDialog(
            title = "Nome di questo dispositivo",
            initialValue = uiState.localSettings.deviceName,
            onDismiss = { showEditMyNameDialog = false },
            onConfirm = { newName ->
                viewModel.updateLocalDeviceName(newName)
                showEditMyNameDialog = false
            }
        )
    }

    if (showScannerDialog) {
        QrScannerDialog(
            title = if (scannerTargetDeviceId != null) "Aggiorna QR dispositivo" else "Aggiungi dispositivo",
            onDismiss = {
                showScannerDialog = false
                scannerTargetDeviceId = null
            },
            onQrScanned = { payload ->
                viewModel.onQrScannedForPairing(payload, scannerTargetDeviceId)
                showScannerDialog = false
                scannerTargetDeviceId = null
            }
        )
    }

    deviceToRename?.let { target ->
        RenameDialog(
            title = "Rinomina ${target.name}",
            initialValue = target.name,
            onDismiss = { deviceToRename = null },
            onConfirm = { newName ->
                viewModel.renameDevice(target.installationId, newName)
                deviceToRename = null
            }
        )
    }

    deviceToViewToken?.let { target ->
        TokenDetailsDialog(
            device = target,
            onDismiss = { deviceToViewToken = null },
            onCopied = { msg -> scope.launch { snackbarHostState.showSnackbar(msg) } }
        )
    }

    deviceToDelete?.let { target ->
        AlertDialog(
            onDismissRequest = { deviceToDelete = null },
            title = { Text("Elimina dispositivo") },
            text = { Text("Vuoi rimuovere '${target.name}' dall'elenco locale? Non potrà più localizzarti finché non lo riassoci via QR.") },
            confirmButton = {
                Button(
                    onClick = {
                        viewModel.deleteDevice(target.installationId)
                        deviceToDelete = null
                    }
                ) {
                    Text("Elimina")
                }
            },
            dismissButton = {
                TextButton(onClick = { deviceToDelete = null }) {
                    Text("Annulla")
                }
            }
        )
    }

    if (showNfcSendDialog) {
        NfcSendProvisioningDialog(
            credentials = uiState.credentials,
            selfMembershipMode = uiState.localSettings.selfMembershipMode,
            fcmTokenReady = uiState.localSettings.fcmToken.isNotBlank(),
            senderState = nfcSenderState,
            onArmSession = { role -> viewModel.armNfcProvisioningSession(role) },
            onDisarm = { viewModel.disarmNfcProvisioningSession() },
            onDismiss = {
                viewModel.disarmNfcProvisioningSession()
                showNfcSendDialog = false
            }
        )
    }

    if (showUpdateDetailsDialog && uiState.hasAvailableUpdate) {
        UpdateDetailsDialog(
            localSettings = uiState.localSettings,
            onDismiss = { showUpdateDetailsDialog = false },
            onIgnoreVersion = { versionCode -> viewModel.dismissUpdateBanner(versionCode) }
        )
    }

    if (showEditUpdateRepoDialog) {
        EditUpdateRepoDialog(
            currentCustomRepo = uiState.localSettings.customUpdateRepo,
            defaultRepo = BuildConfig.DEFAULT_UPDATE_REPO,
            onDismiss = { showEditUpdateRepoDialog = false },
            onSave = { newRepo ->
                viewModel.updateCustomUpdateRepo(newRepo)
                showEditUpdateRepoDialog = false
            }
        )
    }

    if (showPermissionWizardDialog) {
        PermissionWizardDialog(
            onDismiss = {
                showPermissionWizardDialog = false
                permissionRefreshTick++
            }
        )
    }

    pendingRestoreConfigUri?.let { backupUri ->
        AlertDialog(
            onDismissRequest = { pendingRestoreConfigUri = null },
            title = { Text("Ripristinare configurazione?") },
            text = {
                Text(
                    "I dispositivi, le credenziali cloud, le preferenze, la cronologia e il registro attuali verranno sostituiti con quelli del backup. Un nuovo token FCM sarà inviato automaticamente ai contatti."
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        pendingRestoreConfigUri = null
                        viewModel.restoreConfigBackupFromUri(backupUri)
                    },
                    modifier = Modifier.testTag("confirm_restore_config_button")
                ) {
                    Text("Ripristina")
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { pendingRestoreConfigUri = null },
                    modifier = Modifier.testTag("cancel_restore_config_button")
                ) {
                    Text("Annulla")
                }
            }
        )
    }
}

@Composable
private fun AppUpdateSectionCard(
    uiState: TrovaliUiState,
    canInstallPackages: Boolean,
    isSharingLatestApk: Boolean,
    onEditRepo: () -> Unit,
    onShareLatestApk: () -> Unit,
    onCheckForUpdate: () -> Unit,
    onDownloadAndVerify: (com.example.update.RemoteAppRelease) -> Unit,
    onInstallApk: (String) -> Unit
) {
    val updState = uiState.appUpdateState
    val isBusy = updState is AppUpdateState.Checking ||
        updState is AppUpdateState.Downloading ||
        updState is AppUpdateState.Verifying

    SettingsSectionCard(title = "Aggiornamento app") {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "Installata: v${BuildConfig.VERSION_NAME} (build ${BuildConfig.VERSION_CODE})",
                    style = MaterialTheme.typography.titleSmall
                )
                Text(
                    text = "Repository: ${uiState.effectiveUpdateRepo.ifBlank { "Non configurato (imposta utente/Trovali)" }}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(
                    onClick = onEditRepo,
                    enabled = !isBusy,
                    modifier = Modifier.testTag("edit_update_repo_button")
                ) {
                    Icon(
                        imageVector = Icons.Filled.Edit,
                        contentDescription = "Modifica repository aggiornamenti"
                    )
                }
                IconButton(
                    onClick = onShareLatestApk,
                    enabled = !isBusy && !isSharingLatestApk,
                    modifier = Modifier.testTag("share_latest_apk_button")
                ) {
                    if (isSharingLatestApk) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(18.dp),
                            strokeWidth = 2.dp
                        )
                    } else {
                        Icon(
                            imageVector = Icons.Filled.Share,
                            contentDescription = "Condividi link APK ultima versione"
                        )
                    }
                }
            }
        }

        when (updState) {
            is AppUpdateState.Idle -> {
                Text(
                    text = "Controlla manualmente le Release pubbliche su GitHub e installa l'APK verificato.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            is AppUpdateState.Checking -> {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(18.dp),
                        strokeWidth = 2.dp
                    )
                    Text(
                        text = "Controllo Release su GitHub in corso…",
                        style = MaterialTheme.typography.bodySmall
                    )
                }
            }

            is AppUpdateState.UpToDate -> {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = Icons.Filled.CheckCircle,
                        contentDescription = null,
                        tint = StatusSuccess,
                        modifier = Modifier.size(18.dp)
                    )
                    Text(
                        text = "App aggiornata (ultima Release: v${updState.latestVersionName} • build ${updState.latestVersionCode})",
                        style = MaterialTheme.typography.bodySmall,
                        color = StatusSuccess
                    )
                }
            }

            is AppUpdateState.UpdateAvailable -> {
                val release = updState.release
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.primaryContainer,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = "Disponibile: v${release.versionName} (build ${release.versionCode})",
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.onPrimaryContainer
                        )
                        Text(
                            text = "${release.apkFileName} • ${formatApkSize(release.apkSizeBytes)}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.85f)
                        )
                        Button(
                            onClick = { onDownloadAndVerify(release) },
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("download_app_update_button")
                        ) {
                            Icon(
                                imageVector = TrovaliIcons.Download,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("Scarica e verifica APK")
                        }
                    }
                }
            }

            is AppUpdateState.Downloading -> {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    val total = updState.totalBytes
                    val progressLabel = if (total > 0L) {
                        "Download ${updState.release.apkFileName}: ${formatApkSize(updState.downloadedBytes)} / ${formatApkSize(total)}"
                    } else {
                        "Download ${updState.release.apkFileName}: ${formatApkSize(updState.downloadedBytes)}"
                    }
                    Text(
                        text = progressLabel,
                        style = MaterialTheme.typography.bodySmall
                    )
                    if (total > 0L) {
                        LinearProgressIndicator(
                            progress = { (updState.downloadedBytes.toFloat() / total.toFloat()).coerceIn(0f, 1f) },
                            modifier = Modifier.fillMaxWidth()
                        )
                    } else {
                        LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                    }
                }
            }

            is AppUpdateState.Verifying -> {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = "Verifica SHA-256, firma e versione in corso…",
                        style = MaterialTheme.typography.bodySmall
                    )
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                }
            }

            is AppUpdateState.ReadyToInstall -> {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.primaryContainer,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Filled.CheckCircle,
                                contentDescription = null,
                                tint = StatusSuccess,
                                modifier = Modifier.size(18.dp)
                            )
                            Text(
                                text = "APK verificato (SHA-256, firma e build ${updState.release.versionCode} OK)",
                                style = MaterialTheme.typography.titleSmall,
                                color = MaterialTheme.colorScheme.onPrimaryContainer
                            )
                        }
                        Text(
                            text = "SHA-256: ${updState.verifiedSha256.take(16)}…${updState.verifiedSha256.takeLast(8)}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.8f)
                        )
                        Button(
                            onClick = { onInstallApk(updState.apkFilePath) },
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("install_app_update_button")
                        ) {
                            Icon(
                                imageVector = TrovaliIcons.SystemUpdate,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                if (canInstallPackages) {
                                    "Installa aggiornamento"
                                } else {
                                    "Consenti installazione app sconosciute"
                                }
                            )
                        }
                    }
                }
            }

            is AppUpdateState.Error -> {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.errorContainer,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(
                                imageVector = TrovaliIcons.WarningAmber,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onErrorContainer,
                                modifier = Modifier.size(18.dp)
                            )
                            Text(
                                text = updState.message,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onErrorContainer
                            )
                        }
                        updState.release?.let { retryRelease ->
                            TextButton(
                                onClick = { onDownloadAndVerify(retryRelease) },
                                modifier = Modifier.testTag("retry_download_update_button")
                            ) {
                                Text("Riprova download")
                            }
                        }
                    }
                }
            }
        }

        FilledTonalButton(
            onClick = onCheckForUpdate,
            enabled = !isBusy,
            modifier = Modifier
                .fillMaxWidth()
                .testTag("check_app_update_button")
        ) {
            Icon(
                imageVector = TrovaliIcons.SystemUpdate,
                contentDescription = null,
                modifier = Modifier.size(18.dp)
            )
            Spacer(modifier = Modifier.width(8.dp))
            Text("Controlla aggiornamenti")
        }
    }
}

private fun formatApkSize(bytes: Long): String {
    if (bytes <= 0L) return "0 KB"
    val kb = bytes / 1024.0
    return if (kb >= 1024.0) {
        String.format(Locale.US, "%.1f MB", kb / 1024.0)
    } else {
        String.format(Locale.US, "%.0f KB", kb)
    }
}

@Composable
private fun SettingsSectionCard(
    title: String,
    content: @Composable ColumnScope.() -> Unit
) {
    Surface(
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        tonalElevation = 1.dp,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.primary
            )
            content()
        }
    }
}

@Composable
private fun CredentialItemRow(
    label: String,
    detail: String,
    configured: Boolean,
    onImport: () -> Unit,
    onClear: (() -> Unit)?,
    testTagPrefix: String
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Icon(
                imageVector = if (configured) Icons.Filled.CheckCircle else TrovaliIcons.WarningAmber,
                contentDescription = null,
                tint = if (configured) StatusSuccess else StatusWarning,
                modifier = Modifier.size(20.dp)
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(label, style = MaterialTheme.typography.labelLarge)
                Text(
                    text = detail,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilledTonalButton(
                onClick = onImport,
                modifier = Modifier.testTag("${testTagPrefix}_import_button")
            ) {
                Icon(TrovaliIcons.CloudUpload, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(modifier = Modifier.width(6.dp))
                Text(if (configured) "Sostituisci JSON" else "Importa JSON")
            }
            if (onClear != null) {
                TextButton(
                    onClick = onClear,
                    modifier = Modifier.testTag("${testTagPrefix}_clear_button")
                ) {
                    Text("Rimuovi", color = StatusError)
                }
            }
        }
    }
}

@Composable
private fun MembershipModePill(mode: SelfMembershipMode) {
    val (label, containerColor, contentColor) = when (mode) {
        SelfMembershipMode.FAMILY -> Triple(
            "Famiglia",
            MaterialTheme.colorScheme.primaryContainer,
            MaterialTheme.colorScheme.onPrimaryContainer
        )
        SelfMembershipMode.GUEST_ONLY -> Triple(
            "Ospite (1-a-1)",
            MaterialTheme.colorScheme.secondaryContainer,
            MaterialTheme.colorScheme.onSecondaryContainer
        )
        SelfMembershipMode.UNASSIGNED -> Triple(
            "Non associato",
            MaterialTheme.colorScheme.surfaceVariant,
            MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
    Surface(
        shape = RoundedCornerShape(8.dp),
        color = containerColor
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = contentColor,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
        )
    }
}

@Composable
private fun PairedDeviceManageRow(
    device: PairedDeviceEntity,
    onRename: () -> Unit,
    onViewToken: () -> Unit,
    onRescanQr: () -> Unit,
    onDelete: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surface,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 12.dp, end = 6.dp, top = 8.dp, bottom = 8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    modifier = Modifier.weight(1f),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        text = device.name,
                        style = MaterialTheme.typography.titleSmall,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false)
                    )
                    Surface(
                        shape = RoundedCornerShape(6.dp),
                        color = if (device.roleEnum == DeviceRole.FAMILY) {
                            MaterialTheme.colorScheme.primaryContainer
                        } else {
                            MaterialTheme.colorScheme.secondaryContainer
                        }
                    ) {
                        Text(
                            text = if (device.roleEnum == DeviceRole.FAMILY) "Famiglia" else "Ospite",
                            style = MaterialTheme.typography.labelSmall,
                            maxLines = 1,
                            softWrap = false,
                            color = if (device.roleEnum == DeviceRole.FAMILY) {
                                MaterialTheme.colorScheme.onPrimaryContainer
                            } else {
                                MaterialTheme.colorScheme.onSecondaryContainer
                            },
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                        )
                    }
                }
                Spacer(modifier = Modifier.width(4.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    CompactDeviceActionIcon(
                        onClick = onRename,
                        contentDescription = "Rinomina ${device.name}",
                        icon = {
                            Icon(
                                imageVector = Icons.Filled.Edit,
                                contentDescription = "Rinomina ${device.name}",
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    )
                    CompactDeviceActionIcon(
                        onClick = onViewToken,
                        contentDescription = "Mostra token ${device.name}",
                        icon = {
                            Icon(
                                imageVector = TrovaliIcons.Key,
                                contentDescription = "Mostra token ${device.name}",
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    )
                    CompactDeviceActionIcon(
                        onClick = onRescanQr,
                        contentDescription = "Aggiorna QR ${device.name}",
                        icon = {
                            Icon(
                                imageVector = TrovaliIcons.QrCodeScanner,
                                contentDescription = "Aggiorna QR ${device.name}",
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    )
                    CompactDeviceActionIcon(
                        onClick = onDelete,
                        contentDescription = "Elimina ${device.name}",
                        icon = {
                            Icon(
                                imageVector = Icons.Filled.Delete,
                                contentDescription = "Elimina ${device.name}",
                                tint = StatusError,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    )
                }
            }
        }
    }
}

@Composable
private fun CompactDeviceActionIcon(
    onClick: () -> Unit,
    contentDescription: String,
    icon: @Composable () -> Unit
) {
    Box(
        modifier = Modifier
            .size(width = 36.dp, height = 48.dp)
            .clip(CircleShape)
            .clickable(
                onClick = onClick,
                onClickLabel = contentDescription,
                role = Role.Button
            ),
        contentAlignment = Alignment.Center
    ) {
        icon()
    }
}

@Composable
private fun InfoCopyRow(
    label: String,
    value: String,
    enabled: Boolean,
    testTag: String,
    onClick: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surface,
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .minimumInteractiveComponentSize()
            .then(if (enabled) Modifier.clickable(onClick = onClick) else Modifier)
            .testTag(testTag)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelMedium
                )
                Text(
                    text = value,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            if (enabled) {
                Icon(
                    imageVector = TrovaliIcons.ContentCopy,
                    contentDescription = "Copia $label",
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(18.dp)
                )
            }
        }
    }
}

@Composable
private fun SecurityDeviceRow(
    entry: PairedDeviceEntity,
    onBan: () -> Unit,
    onUnban: () -> Unit,
    onDismissAttempt: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(
            width = 1.dp,
            color = if (entry.isBanned) {
                StatusError.copy(alpha = 0.45f)
            } else {
                StatusWarning.copy(alpha = 0.45f)
            }
        ),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(
                    imageVector = if (entry.isBanned) TrovaliIcons.Block else TrovaliIcons.WarningAmber,
                    contentDescription = null,
                    tint = if (entry.isBanned) StatusError else StatusWarning,
                    modifier = Modifier.size(20.dp)
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = entry.name.ifBlank { "Dispositivo sconosciuto" },
                        style = MaterialTheme.typography.titleSmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = "ID: ${entry.installationId}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Surface(
                    shape = RoundedCornerShape(6.dp),
                    color = if (entry.isBanned) {
                        MaterialTheme.colorScheme.errorContainer
                    } else {
                        StatusWarning.copy(alpha = 0.16f)
                    }
                ) {
                    Text(
                        text = if (entry.isBanned) "Espulso" else "${entry.blockedAttemptCount} tentativi",
                        style = MaterialTheme.typography.labelSmall,
                        color = if (entry.isBanned) {
                            MaterialTheme.colorScheme.onErrorContainer
                        } else {
                            StatusWarning
                        },
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                    )
                }
            }

            if (entry.lastBlockedAttemptAtMillis > 0L) {
                val formatted = SimpleDateFormat("dd/MM HH:mm:ss", Locale.getDefault())
                    .format(Date(entry.lastBlockedAttemptAtMillis))
                Text(
                    text = "Ultimo tentativo: $formatted",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (entry.isBanned) {
                    TextButton(
                        onClick = onUnban,
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("unban_device_${entry.installationId}")
                    ) {
                        Text("Riammetti")
                    }
                } else {
                    TextButton(
                        onClick = onDismissAttempt,
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("dismiss_attempt_${entry.installationId}")
                    ) {
                        Text("Ignora")
                    }
                    Spacer(modifier = Modifier.width(6.dp))
                    FilledTonalButton(
                        onClick = onBan,
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("ban_device_${entry.installationId}")
                    ) {
                        Icon(TrovaliIcons.Block, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Espelli")
                    }
                }
            }
        }
    }
}

@Composable
private fun ThresholdStepperRow(
    label: String,
    valueText: String,
    onDecrease: () -> Unit,
    onIncrease: () -> Unit,
    decreaseContentDescription: String = "Riduci $label",
    increaseContentDescription: String = "Aumenta $label"
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(label, style = MaterialTheme.typography.bodyMedium)
            Text(
                text = valueText,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.primary
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            FilledTonalIconButton(
                onClick = onDecrease,
                modifier = Modifier.size(48.dp)
            ) {
                Icon(TrovaliIcons.Remove, contentDescription = decreaseContentDescription)
            }
            FilledTonalIconButton(
                onClick = onIncrease,
                modifier = Modifier.size(48.dp)
            ) {
                Icon(Icons.Filled.Add, contentDescription = increaseContentDescription)
            }
        }
    }
}

@Composable
private fun PermissionStatusRow(
    title: String,
    granted: Boolean,
    onAction: () -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Row(
            modifier = Modifier.weight(1f),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Icon(
                imageVector = if (granted) Icons.Filled.CheckCircle else TrovaliIcons.WarningAmber,
                contentDescription = null,
                tint = if (granted) StatusSuccess else StatusWarning,
                modifier = Modifier.size(18.dp)
            )
            Text(title, style = MaterialTheme.typography.bodyMedium)
        }
        if (granted) {
            Text(
                text = "Attivo",
                style = MaterialTheme.typography.labelMedium,
                color = StatusSuccess,
                modifier = Modifier.padding(horizontal = 8.dp)
            )
        } else {
            TextButton(onClick = onAction) {
                Text("Consenti")
            }
        }
    }
}

private data class PermissionSnapshot(
    val fineLocation: Boolean,
    val backgroundLocation: Boolean,
    val notifications: Boolean,
    val camera: Boolean,
    val ignoringBatteryOptimizations: Boolean,
    val unusedAppRestrictionsDisabled: Boolean
)

private fun readPermissionSnapshotSync(context: Context): PermissionSnapshot {
    val req = PermissionChecker.checkRequiredPermissionsSync(context)
    return PermissionSnapshot(
        fineLocation = req.fineLocation,
        backgroundLocation = req.backgroundLocation,
        notifications = req.notifications,
        camera = PermissionChecker.hasCameraPermission(context),
        ignoringBatteryOptimizations = req.batteryUnrestricted,
        unusedAppRestrictionsDisabled = req.unusedAppRestrictionsDisabled
    )
}

private suspend fun readPermissionSnapshotAsync(context: Context): PermissionSnapshot {
    val req = PermissionChecker.checkAllRequiredPermissions(context)
    return PermissionSnapshot(
        fineLocation = req.fineLocation,
        backgroundLocation = req.backgroundLocation,
        notifications = req.notifications,
        camera = PermissionChecker.hasCameraPermission(context),
        ignoringBatteryOptimizations = req.batteryUnrestricted,
        unusedAppRestrictionsDisabled = req.unusedAppRestrictionsDisabled
    )
}
