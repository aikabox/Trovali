package com.example

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.example.ui.HomeScreen
import com.example.ui.IncomingPairRequestDialog
import com.example.ui.QrRoleSelectionDialog
import com.example.ui.SettingsScreen
import com.example.ui.TrovaliViewModel
import com.example.ui.theme.TrovaliTheme

object TrovaliRoutes {
    const val HOME = "home"
    const val SETTINGS = "settings?tab={tab}"
    fun settingsRoute(tab: Int = 0): String = "settings?tab=$tab"
}

class MainActivity : ComponentActivity() {

    companion object {
        const val EXTRA_SHOW_UPDATE_DETAILS = "extra_show_update_details"
        const val EXTRA_START_APP_UPDATE = "extra_start_app_update"
        const val EXTRA_OPEN_PERMISSION_WIZARD = "extra_open_permission_wizard"
        const val EXTRA_SELECT_DEVICE_ID = "extra_select_device_id"
        const val EXTRA_OPEN_SECURITY_TAB = "extra_open_security_tab"
        const val EXTRA_OPEN_PAIR_REQUEST = "extra_open_pair_request"
        const val EXTRA_OPEN_REQUEST_LOG = "extra_open_request_log"
    }

    private var openUpdateDetailsTrigger by mutableStateOf(false)
    private var startAppUpdateTrigger by mutableStateOf(false)
    private var openPermissionWizardTrigger by mutableStateOf(false)
    private var openSecurityTabTrigger by mutableStateOf(false)
    private var openPairRequestTrigger by mutableStateOf(false)
    private var openRequestLogTrigger by mutableStateOf(false)
    private var selectDeviceIdTrigger by mutableStateOf<String?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (savedInstanceState == null) {
            openUpdateDetailsTrigger = intent?.getBooleanExtra(EXTRA_SHOW_UPDATE_DETAILS, false) == true
            startAppUpdateTrigger = intent?.getBooleanExtra(EXTRA_START_APP_UPDATE, false) == true
            openPermissionWizardTrigger = intent?.getBooleanExtra(EXTRA_OPEN_PERMISSION_WIZARD, false) == true
            openSecurityTabTrigger = intent?.getBooleanExtra(EXTRA_OPEN_SECURITY_TAB, false) == true
            openPairRequestTrigger = intent?.getBooleanExtra(EXTRA_OPEN_PAIR_REQUEST, false) == true
            openRequestLogTrigger = intent?.getBooleanExtra(EXTRA_OPEN_REQUEST_LOG, false) == true
            selectDeviceIdTrigger = intent?.getStringExtra(EXTRA_SELECT_DEVICE_ID)?.takeIf { it.isNotBlank() }
        }
        setContent {
            TrovaliTheme {
                TrovaliAppRoot(
                    openUpdateDetailsTrigger = openUpdateDetailsTrigger,
                    onConsumeOpenUpdateDetails = { openUpdateDetailsTrigger = false },
                    startAppUpdateTrigger = startAppUpdateTrigger,
                    onConsumeStartAppUpdate = { startAppUpdateTrigger = false },
                    openPermissionWizardTrigger = openPermissionWizardTrigger,
                    onConsumeOpenPermissionWizard = { openPermissionWizardTrigger = false },
                    openSecurityTabTrigger = openSecurityTabTrigger,
                    onConsumeOpenSecurityTab = { openSecurityTabTrigger = false },
                    openPairRequestTrigger = openPairRequestTrigger,
                    onConsumeOpenPairRequest = { openPairRequestTrigger = false },
                    openRequestLogTrigger = openRequestLogTrigger,
                    onConsumeOpenRequestLog = { openRequestLogTrigger = false },
                    selectDeviceIdTrigger = selectDeviceIdTrigger,
                    onConsumeSelectDeviceId = { selectDeviceIdTrigger = null }
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (intent.getBooleanExtra(EXTRA_SHOW_UPDATE_DETAILS, false)) {
            openUpdateDetailsTrigger = true
        }
        if (intent.getBooleanExtra(EXTRA_START_APP_UPDATE, false)) {
            startAppUpdateTrigger = true
        }
        if (intent.getBooleanExtra(EXTRA_OPEN_PERMISSION_WIZARD, false)) {
            openPermissionWizardTrigger = true
        }
        if (intent.getBooleanExtra(EXTRA_OPEN_SECURITY_TAB, false)) {
            openSecurityTabTrigger = true
        }
        if (intent.getBooleanExtra(EXTRA_OPEN_PAIR_REQUEST, false)) {
            openPairRequestTrigger = true
        }
        if (intent.getBooleanExtra(EXTRA_OPEN_REQUEST_LOG, false)) {
            openRequestLogTrigger = true
        }
        intent.getStringExtra(EXTRA_SELECT_DEVICE_ID)?.takeIf { it.isNotBlank() }?.let { deviceId ->
            selectDeviceIdTrigger = deviceId
        }
    }
}

@Composable
fun TrovaliAppRoot(
    openUpdateDetailsTrigger: Boolean = false,
    onConsumeOpenUpdateDetails: () -> Unit = {},
    startAppUpdateTrigger: Boolean = false,
    onConsumeStartAppUpdate: () -> Unit = {},
    openPermissionWizardTrigger: Boolean = false,
    onConsumeOpenPermissionWizard: () -> Unit = {},
    openSecurityTabTrigger: Boolean = false,
    onConsumeOpenSecurityTab: () -> Unit = {},
    openPairRequestTrigger: Boolean = false,
    onConsumeOpenPairRequest: () -> Unit = {},
    openRequestLogTrigger: Boolean = false,
    onConsumeOpenRequestLog: () -> Unit = {},
    selectDeviceIdTrigger: String? = null,
    onConsumeSelectDeviceId: () -> Unit = {},
    viewModel: TrovaliViewModel = viewModel()
) {
    val navController = rememberNavController()
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    var appForegroundSession by rememberSaveable { mutableIntStateOf(0) }
    val lifecycleOwner = LocalLifecycleOwner.current

    androidx.compose.runtime.DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> viewModel.triggerAutoSyncOnResume()
                Lifecycle.Event.ON_STOP -> appForegroundSession += 1
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    LaunchedEffect(Unit) {
        viewModel.events.collect { message ->
            snackbarHostState.showSnackbar(message)
        }
    }

    LaunchedEffect(
        openUpdateDetailsTrigger,
        openPermissionWizardTrigger,
        openPairRequestTrigger,
        openRequestLogTrigger
    ) {
        if (openUpdateDetailsTrigger || openPermissionWizardTrigger || openPairRequestTrigger || openRequestLogTrigger) {
            navController.popBackStack(TrovaliRoutes.HOME, inclusive = false)
            if (openPairRequestTrigger) {
                onConsumeOpenPairRequest()
            }
        }
    }

    LaunchedEffect(startAppUpdateTrigger) {
        if (startAppUpdateTrigger) {
            navController.popBackStack(TrovaliRoutes.HOME, inclusive = false)
            navController.navigate(TrovaliRoutes.settingsRoute(1))
            viewModel.startAutoAppUpdate()
            onConsumeStartAppUpdate()
        }
    }

    LaunchedEffect(openSecurityTabTrigger) {
        if (openSecurityTabTrigger) {
            navController.popBackStack(TrovaliRoutes.HOME, inclusive = false)
            navController.navigate(TrovaliRoutes.settingsRoute(0))
            onConsumeOpenSecurityTab()
        }
    }

    LaunchedEffect(selectDeviceIdTrigger) {
        val targetId = selectDeviceIdTrigger ?: return@LaunchedEffect
        navController.popBackStack(TrovaliRoutes.HOME, inclusive = false)
        viewModel.selectDevice(targetId)
        onConsumeSelectDeviceId()
    }

    NavHost(
        navController = navController,
        startDestination = TrovaliRoutes.HOME
    ) {
        composable(TrovaliRoutes.HOME) {
            HomeScreen(
                uiState = uiState,
                snackbarHostState = snackbarHostState,
                openUpdateDetailsTrigger = openUpdateDetailsTrigger,
                onConsumeOpenUpdateDetails = onConsumeOpenUpdateDetails,
                openPermissionWizardTrigger = openPermissionWizardTrigger,
                onConsumeOpenPermissionWizard = onConsumeOpenPermissionWizard,
                openRequestLogTrigger = openRequestLogTrigger,
                onConsumeOpenRequestLog = onConsumeOpenRequestLog,
                appForegroundSession = appForegroundSession,
                onDismissUpdateBanner = { viewModel.dismissUpdateBanner(it) },
                onOpenSettings = { navController.navigate(TrovaliRoutes.settingsRoute(0)) },
                onOpenUpdater = { navController.navigate(TrovaliRoutes.settingsRoute(1)) },
                onSelectDevice = { viewModel.selectDevice(it) },
                onLocateDevice = { viewModel.requestDeviceLocation(it) },
                onRequestOnlineWatch = { viewModel.requestOnlineWatch(it) },
                onCancelOnlineWatch = { viewModel.cancelOnlineWatch(it.installationId) },
                onStartLiveTracking = { viewModel.startLiveTracking(it) },
                onStopLiveTracking = { viewModel.stopLiveTracking() },
                onSelectHistoryEntry = { viewModel.selectHistoryEntry(it) },
                onClearHistoryPreview = { viewModel.clearHistoryPreview() },
                mapLayerMode = uiState.localSettings.mapLayerMode,
                onMapLayerModeChange = { viewModel.updateMapLayerMode(it) },
                onMarkRequestLogViewed = { viewModel.markRequestLogViewed() },
                onClearRequestLog = { viewModel.clearRequestLog() },
                onToggleNotifyOnRequest = { id, notify -> viewModel.setDeviceNotifyOnRequest(id, notify) },
                onRegenerateQr = { viewModel.regenerateQrSecret() },
                onRenameDevice = { id, newName -> viewModel.renameDevice(id, newName) },
                onSaveWizardDeviceName = { name -> viewModel.saveWizardDeviceName(name) },
                onCompleteNfcSetup = { name, bundle, onFinished ->
                    viewModel.completeNfcProvisionedSetup(name, bundle, onFinished)
                },
                onCompleteSetupWizard = { name, onFinished ->
                    viewModel.completeSetupWizard(name, onFinished)
                },
                onRestoreFromBackup = { uri, onFinished ->
                    viewModel.restoreConfigBackupFromUri(uri, onFinished)
                },
                onOpenManualSetupInAdvanced = {
                    navController.navigate(TrovaliRoutes.settingsRoute(1))
                }
            )
        }

        composable(
            route = TrovaliRoutes.SETTINGS,
            arguments = listOf(
                navArgument("tab") {
                    type = NavType.IntType
                    defaultValue = 0
                }
            )
        ) { backStackEntry ->
            val initialTab = backStackEntry.arguments?.getInt("tab") ?: 0
            SettingsScreen(
                uiState = uiState,
                snackbarHostState = snackbarHostState,
                viewModel = viewModel,
                initialTab = initialTab,
                onBack = { navController.popBackStack() }
            )
        }
    }

    uiState.pendingQrSelection?.let { selection ->
        QrRoleSelectionDialog(
            selection = selection,
            selfMembershipMode = uiState.localSettings.selfMembershipMode,
            onConfirmRole = { role -> viewModel.confirmQrPairingWithRole(selection, role) },
            onSendReverseRequest = if (selection.targetDeviceIdToUpdate == null) {
                { viewModel.sendReversePairRequest(selection) }
            } else {
                null
            },
            onDismiss = { viewModel.dismissQrRoleSelection() }
        )
    }

    if (uiState.pendingQrSelection == null) {
        uiState.pendingIncomingPairRequest?.let { req ->
            IncomingPairRequestDialog(
                request = req,
                selfMembershipMode = uiState.localSettings.selfMembershipMode,
                onApprove = { role -> viewModel.confirmIncomingPairRequest(req, role) },
                onReject = { alsoBan -> viewModel.rejectIncomingPairRequest(req, alsoBan) }
            )
        }
    }
}
