package com.example.ui

import android.app.Application
import android.app.NotificationManager
import android.content.Context
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.BuildConfig
import com.example.data.local.BackupLocalProfile
import com.example.data.local.BackupPreferences
import com.example.data.local.DeviceBackupManager
import com.example.data.local.KeystoreCipherStore
import com.example.data.local.LocalPreferencesDataStore
import com.example.data.local.TrovaliConfigBackup
import com.example.data.local.TrovaliDatabase
import com.example.data.model.CloudCredentialsSummary
import com.example.data.model.DeviceRole
import com.example.data.model.FcmRegistrationState
import com.example.data.model.FirebaseClientConfig
import com.example.data.model.LocalSettings
import com.example.data.model.LocationHistoryEntryEntity
import com.example.data.model.LocationProtocol
import com.example.data.model.LocationRequestLogEntity
import com.example.data.model.LocationRequestPayload
import com.example.data.model.MapLayerMode
import com.example.data.model.PairRequestPayload
import com.example.data.model.PairedDeviceEntity
import com.example.data.model.QrRegistrationPayload
import com.example.data.model.RequestStatus
import com.example.data.model.SelfMembershipMode
import com.example.data.model.TrackStartPayload
import com.example.data.model.TrackStopPayload
import com.example.data.model.resolveEffectiveSelfMembershipMode
import com.example.fcm.FcmV1Client
import com.example.fcm.FirebaseBootstrap
import com.example.fcm.SyncEngine
import com.example.location.LiveTrackingCoordinator
import com.example.location.LiveTrackingState
import com.example.nfc.NfcProvisionedBundle
import com.example.nfc.NfcProvisioningSessionManager
import com.example.nfc.NfcSenderSessionUiState
import com.example.update.AppUpdateManager
import com.example.update.AppUpdateState
import com.example.update.LatestApkShareInfo
import com.example.update.RemoteAppRelease
import com.google.firebase.FirebaseOptions
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID

data class PendingQrSelection(
    val payload: QrRegistrationPayload,
    val targetDeviceIdToUpdate: String? = null
)

data class TrovaliUiState(
    val devices: List<PairedDeviceEntity> = emptyList(),
    val blockedOrBannedDevices: List<PairedDeviceEntity> = emptyList(),
    val selectedDeviceId: String? = null,
    val localSettings: LocalSettings = LocalSettings(),
    val credentials: CloudCredentialsSummary = CloudCredentialsSummary(),
    val fcmState: FcmRegistrationState = FcmRegistrationState.NOT_CONFIGURED,
    val fcmErrorDetail: String? = null,
    val isRefreshingToken: Boolean = false,
    val isPropagatingSettings: Boolean = false,
    val isCompletingWizard: Boolean = false,
    val pendingQrSelection: PendingQrSelection? = null,
    val appUpdateState: AppUpdateState = AppUpdateState.Idle,
    val liveTracking: LiveTrackingState? = null,
    val selectedDeviceHistory: List<LocationHistoryEntryEntity> = emptyList(),
    val previewedHistoryEntry: LocationHistoryEntryEntity? = null,
    val requestLogs: List<LocationRequestLogEntity> = emptyList()
) {
    val hasUnreadRequestLogs: Boolean
        get() = requestLogs.any { it.requestedAtMillis > localSettings.lastRequestLogViewedAtMillis }

    val selectedDevice: PairedDeviceEntity?
        get() = devices.firstOrNull { it.installationId == selectedDeviceId }
            ?: devices.firstOrNull { it.isFamily }
            ?: devices.firstOrNull()

    val pendingIncomingPairRequest: PairRequestPayload?
        get() = PairRequestPayload.fromJson(localSettings.pendingPairRequestJson)

    val myQrPayloadJson: String
        get() = if (localSettings.installationId.isNotBlank() && localSettings.fcmToken.isNotBlank()) {
            QrRegistrationPayload(
                version = 2,
                installationId = localSettings.installationId,
                name = localSettings.deviceName.ifBlank { "Dispositivo Trovali" },
                fcmToken = localSettings.fcmToken,
                qrSecret = localSettings.qrSecret
            ).toJson()
        } else {
            ""
        }

    val effectiveUpdateRepo: String
        get() = AppUpdateManager.resolveEffectiveRepo(localSettings.customUpdateRepo)

    val hasAvailableUpdate: Boolean
        get() = localSettings.latestKnownVersionCode > BuildConfig.VERSION_CODE

    val showHomeUpdateBanner: Boolean
        get() = hasAvailableUpdate &&
            localSettings.latestKnownVersionCode > localSettings.dismissedUpdateVersionCode
}

class TrovaliViewModel(application: Application) : AndroidViewModel(application) {

    private val appContext: Context = application.applicationContext
    private val database = TrovaliDatabase.getInstance(appContext)
    private val dao = database.pairedDeviceDao()
    private val historyDao = database.locationHistoryDao()
    private val requestLogDao = database.locationRequestLogDao()
    private val prefsStore = LocalPreferencesDataStore(appContext)
    private val keyStore = KeystoreCipherStore(appContext)

    private val credentialsFlow = MutableStateFlow(keyStore.loadSummary())
    private val fcmErrorFlow = MutableStateFlow<String?>(null)
    private val isRefreshingTokenFlow = MutableStateFlow(false)
    private val isPropagatingSettingsFlow = MutableStateFlow(false)
    private val isCompletingWizardFlow = MutableStateFlow(false)
    private val pendingQrSelectionFlow = MutableStateFlow<PendingQrSelection?>(null)
    private val appUpdateStateFlow = MutableStateFlow<AppUpdateState>(AppUpdateState.Idle)
    private val previewedHistoryEntryFlow = MutableStateFlow<LocationHistoryEntryEntity?>(null)

    @OptIn(ExperimentalCoroutinesApi::class)
    private val selectedDeviceHistoryFlow: StateFlow<List<LocationHistoryEntryEntity>> = combine(
        dao.observeAll(),
        prefsStore.settingsFlow
    ) { devices, settings ->
        (devices.firstOrNull { it.installationId == settings.selectedDeviceId } ?: devices.firstOrNull())
            ?.installationId
    }.distinctUntilChanged()
        .flatMapLatest { deviceId ->
            if (deviceId.isNullOrBlank()) {
                flowOf(emptyList())
            } else {
                historyDao.observeRecentForDevice(deviceId)
            }
        }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = emptyList()
        )

    private data class ScheduledTimeoutEntry(
        val key: String,
        val job: Job
    )

    private val timeoutJobs = mutableMapOf<String, ScheduledTimeoutEntry>()
    private var liveTrackingWatchdogJob: Job? = null
    private var lastNotifiedDeniedSessionId: String? = null

    private val _events = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val events: SharedFlow<String> = _events.asSharedFlow()

    val uiState: StateFlow<TrovaliUiState> = combine(
        dao.observeAll(),
        dao.observeBlockedOrBanned(),
        prefsStore.settingsFlow,
        credentialsFlow,
        combine(
            fcmErrorFlow,
            isRefreshingTokenFlow,
            isPropagatingSettingsFlow,
            combine(
                isCompletingWizardFlow,
                pendingQrSelectionFlow,
                appUpdateStateFlow,
                LiveTrackingCoordinator.state,
                combine(
                    selectedDeviceHistoryFlow,
                    previewedHistoryEntryFlow,
                    requestLogDao.observeRecent()
                ) { history, previewed, requestLogs ->
                    Triple(history, previewed, requestLogs)
                }
            ) { wizard, qrSelection, appUpdate, liveTrack, historyTriple ->
                ExtraTrackingAndWizardState(
                    isCompletingWizard = wizard,
                    pendingQrSelection = qrSelection,
                    appUpdateState = appUpdate,
                    liveTracking = liveTrack,
                    selectedDeviceHistory = historyTriple.first,
                    previewedHistoryEntry = historyTriple.second,
                    requestLogs = historyTriple.third
                )
            }
        ) { err, refresh, propagatingSettings, tail ->
            ExtraState(
                fcmError = err,
                isRefreshingToken = refresh,
                isPropagatingSettings = propagatingSettings,
                isCompletingWizard = tail.isCompletingWizard,
                pendingQrSelection = tail.pendingQrSelection,
                appUpdateState = tail.appUpdateState,
                liveTracking = tail.liveTracking,
                selectedDeviceHistory = tail.selectedDeviceHistory,
                previewedHistoryEntry = tail.previewedHistoryEntry,
                requestLogs = tail.requestLogs
            )
        }
    ) { devices, blockedOrBanned, settings, creds, extra ->
        val isFirebaseActive = FirebaseBootstrap.isFirebaseInitialized(appContext) || creds.isFirebaseReady
        val fcmState = when {
            !isFirebaseActive -> FcmRegistrationState.NOT_CONFIGURED
            settings.fcmToken.isNotBlank() -> FcmRegistrationState.READY
            extra.fcmError != null -> FcmRegistrationState.ERROR
            else -> FcmRegistrationState.PENDING
        }
        val effectiveSelectedId = (devices.firstOrNull { it.installationId == settings.selectedDeviceId }
            ?: devices.firstOrNull())?.installationId
        val isLiveActiveForSelected = extra.liveTracking?.isActive == true &&
            extra.liveTracking.deviceId == effectiveSelectedId
        val validPreview = extra.previewedHistoryEntry?.takeIf {
            !isLiveActiveForSelected && it.deviceId == effectiveSelectedId
        }
        TrovaliUiState(
            devices = devices,
            blockedOrBannedDevices = blockedOrBanned,
            selectedDeviceId = settings.selectedDeviceId,
            localSettings = settings,
            credentials = creds,
            fcmState = fcmState,
            fcmErrorDetail = extra.fcmError,
            isRefreshingToken = extra.isRefreshingToken,
            isPropagatingSettings = extra.isPropagatingSettings,
            isCompletingWizard = extra.isCompletingWizard,
            pendingQrSelection = extra.pendingQrSelection,
            appUpdateState = extra.appUpdateState,
            liveTracking = extra.liveTracking,
            selectedDeviceHistory = extra.selectedDeviceHistory,
            previewedHistoryEntry = validPreview,
            requestLogs = extra.requestLogs
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = TrovaliUiState()
    )

    private data class ExtraTrackingAndWizardState(
        val isCompletingWizard: Boolean,
        val pendingQrSelection: PendingQrSelection?,
        val appUpdateState: AppUpdateState,
        val liveTracking: LiveTrackingState?,
        val selectedDeviceHistory: List<LocationHistoryEntryEntity>,
        val previewedHistoryEntry: LocationHistoryEntryEntity?,
        val requestLogs: List<LocationRequestLogEntity>
    )

    private data class ExtraState(
        val fcmError: String?,
        val isRefreshingToken: Boolean,
        val isPropagatingSettings: Boolean,
        val isCompletingWizard: Boolean,
        val pendingQrSelection: PendingQrSelection?,
        val appUpdateState: AppUpdateState,
        val liveTracking: LiveTrackingState?,
        val selectedDeviceHistory: List<LocationHistoryEntryEntity>,
        val previewedHistoryEntry: LocationHistoryEntryEntity?,
        val requestLogs: List<LocationRequestLogEntity>
    )

    init {
        observeBusyTimeouts()
        observeHistoryUpdatesForPreviewReset()
        observeLiveTrackingAccessDenied()
        viewModelScope.launch {
            withContext(Dispatchers.IO) {
                AppUpdateManager.cleanupStaleCachedApks(appContext, BuildConfig.VERSION_CODE)
            }
            prefsStore.clearStaleUpdateInfoIfCurrent(BuildConfig.VERSION_CODE)
            var settings = prefsStore.ensureIdentityInitialized()
            val reconciledMode = resolveEffectiveSelfMembershipMode(
                currentMode = settings.selfMembershipMode,
                activeDevices = dao.getAllOnce()
            )
            if (reconciledMode != settings.selfMembershipMode) {
                prefsStore.updateSelfMembershipMode(reconciledMode)
                settings = prefsStore.getSnapshot()
            }
            reconcileExpiredTimeoutsNow(settings)
            if (FirebaseBootstrap.ensureInitialized(appContext)) {
                if (settings.fcmToken.isBlank()) {
                    refreshFcmToken(silent = true)
                } else {
                    FirebaseBootstrap.syncTopicSubscription(appContext, settings.selfMembershipMode)
                }
            }
        }
    }

    private fun observeLiveTrackingAccessDenied() {
        viewModelScope.launch {
            LiveTrackingCoordinator.state.collect { trackState ->
                if (trackState != null &&
                    !trackState.isActive &&
                    trackState.stopReason == LocationProtocol.ERROR_CODE_ACCESS_DENIED &&
                    lastNotifiedDeniedSessionId != trackState.sessionId
                ) {
                    lastNotifiedDeniedSessionId = trackState.sessionId
                    liveTrackingWatchdogJob?.cancel()
                    emitMessage("Accesso negato: il dispositivo remoto non consente la localizzazione da questo telefono.")
                }
            }
        }
    }

    fun dismissUpdateBanner(versionCode: Int) {
        viewModelScope.launch {
            prefsStore.dismissUpdateBanner(versionCode)
        }
    }

    fun updateCustomUpdateRepo(rawInput: String) {
        viewModelScope.launch {
            val trimmed = rawInput.trim()
            if (trimmed.isEmpty()) {
                prefsStore.updateCustomUpdateRepo("")
                appUpdateStateFlow.value = AppUpdateState.Idle
                emitMessage("Ripristinato repository predefinito.")
                return@launch
            }
            val normalized = com.example.update.normalizeGitHubRepoSlug(trimmed)
            if (normalized == null) {
                emitMessage("Formato repository non valido. Usa 'utente/Trovali'.")
                return@launch
            }
            prefsStore.updateCustomUpdateRepo(normalized)
            appUpdateStateFlow.value = AppUpdateState.Idle
            emitMessage("Repository aggiornamenti impostato su '$normalized'.")
        }
    }

    fun checkForAppUpdate() {
        val current = appUpdateStateFlow.value
        if (current is AppUpdateState.Checking ||
            current is AppUpdateState.Downloading ||
            current is AppUpdateState.Verifying
        ) {
            return
        }
        viewModelScope.launch {
            val snapshot = prefsStore.getSnapshot()
            val repo = AppUpdateManager.resolveEffectiveRepo(snapshot.customUpdateRepo)
            if (repo.isBlank()) {
                val msg = "Configura prima il repository pubblico GitHub (es. utente/Trovali)."
                appUpdateStateFlow.value = AppUpdateState.Error(msg)
                emitMessage(msg)
                return@launch
            }
            appUpdateStateFlow.value = AppUpdateState.Checking
            val result = AppUpdateManager.checkLatestRelease(repo)
            result.onSuccess { release ->
                if (release.versionCode > BuildConfig.VERSION_CODE) {
                    prefsStore.recordRemoteAppVersion(
                        installedVersionCode = BuildConfig.VERSION_CODE,
                        remoteVersionCode = release.versionCode,
                        remoteVersionName = release.versionName,
                        sourceDeviceName = "GitHub ($repo)"
                    )
                    appUpdateStateFlow.value = AppUpdateState.UpdateAvailable(release)
                } else {
                    appUpdateStateFlow.value = AppUpdateState.UpToDate(
                        checkedAtMillis = System.currentTimeMillis(),
                        latestVersionName = release.versionName,
                        latestVersionCode = release.versionCode
                    )
                    emitMessage("Hai già l'ultima versione disponibile (v${BuildConfig.VERSION_NAME}).")
                }
            }.onFailure { err ->
                val msg = err.message ?: "Impossibile controllare gli aggiornamenti."
                appUpdateStateFlow.value = AppUpdateState.Error(msg)
                emitMessage(msg)
            }
        }
    }

    fun startAutoAppUpdate() {
        val nm = appContext.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
        runCatching { nm?.cancel(5300) }

        val current = appUpdateStateFlow.value
        if (current is AppUpdateState.Checking ||
            current is AppUpdateState.Downloading ||
            current is AppUpdateState.Verifying ||
            current is AppUpdateState.ReadyToInstall
        ) {
            return
        }
        if (current is AppUpdateState.UpdateAvailable) {
            viewModelScope.launch {
                performDownloadAndVerify(current.release)
            }
            return
        }

        viewModelScope.launch {
            val snapshot = prefsStore.getSnapshot()
            val repo = AppUpdateManager.resolveEffectiveRepo(snapshot.customUpdateRepo)
            if (repo.isBlank()) {
                val msg = "Configura prima il repository pubblico GitHub (es. utente/Trovali)."
                appUpdateStateFlow.value = AppUpdateState.Error(msg)
                emitMessage(msg)
                return@launch
            }
            appUpdateStateFlow.value = AppUpdateState.Checking
            val result = AppUpdateManager.checkLatestRelease(repo)
            result.onSuccess { release ->
                if (release.versionCode > BuildConfig.VERSION_CODE) {
                    prefsStore.recordRemoteAppVersion(
                        installedVersionCode = BuildConfig.VERSION_CODE,
                        remoteVersionCode = release.versionCode,
                        remoteVersionName = release.versionName,
                        sourceDeviceName = "GitHub ($repo)"
                    )
                    performDownloadAndVerify(release)
                } else {
                    appUpdateStateFlow.value = AppUpdateState.UpToDate(
                        checkedAtMillis = System.currentTimeMillis(),
                        latestVersionName = release.versionName,
                        latestVersionCode = release.versionCode
                    )
                    emitMessage("Hai già l'ultima versione disponibile (v${BuildConfig.VERSION_NAME}).")
                }
            }.onFailure { err ->
                val msg = err.message ?: "Impossibile controllare gli aggiornamenti."
                appUpdateStateFlow.value = AppUpdateState.Error(msg)
                emitMessage(msg)
            }
        }
    }

    fun downloadAndVerifyAppUpdate(release: RemoteAppRelease) {
        val current = appUpdateStateFlow.value
        if (current is AppUpdateState.Downloading || current is AppUpdateState.Verifying) return
        viewModelScope.launch {
            performDownloadAndVerify(release)
        }
    }

    private suspend fun performDownloadAndVerify(release: RemoteAppRelease) {
        appUpdateStateFlow.value = AppUpdateState.Downloading(
            release = release,
            downloadedBytes = 0L,
            totalBytes = release.apkSizeBytes
        )
        val result = AppUpdateManager.downloadAndVerifyApk(
            context = appContext,
            release = release,
            onProgress = { downloaded, total ->
                appUpdateStateFlow.value = AppUpdateState.Downloading(
                    release = release,
                    downloadedBytes = downloaded,
                    totalBytes = total
                )
            },
            onVerifying = {
                appUpdateStateFlow.value = AppUpdateState.Verifying(release)
            }
        )
        result.onSuccess { (apkFile, sha256) ->
            appUpdateStateFlow.value = AppUpdateState.ReadyToInstall(
                release = release,
                apkFilePath = apkFile.absolutePath,
                verifiedSha256 = sha256
            )
        }.onFailure { err ->
            val msg = err.message ?: "Errore durante download o verifica APK."
            appUpdateStateFlow.value = AppUpdateState.Error(msg, release = release)
            emitMessage(msg)
        }
    }

    fun installVerifiedApk(apkFilePath: String) {
        if (!AppUpdateManager.canRequestPackageInstalls(appContext)) {
            AppUpdateManager.openUnknownAppSourcesSettings(appContext).onFailure { err ->
                emitMessage(err.message ?: "Apri le impostazioni per consentire l'installazione da Trovali.")
            }
            return
        }
        AppUpdateManager.launchApkInstaller(appContext, File(apkFilePath)).onFailure { err ->
            val msg = err.message ?: "Impossibile avviare l'installer Android."
            appUpdateStateFlow.value = AppUpdateState.Error(msg)
            emitMessage(msg)
        }
    }

    fun fetchLatestApkShareLink(
        onReady: (subject: String, shareText: String) -> Unit,
        onFinished: () -> Unit
    ) {
        viewModelScope.launch {
            try {
                val repo = AppUpdateManager.resolveEffectiveRepo(prefsStore.getSnapshot().customUpdateRepo)
                if (repo.isBlank()) {
                    emitMessage("Configura prima il repository GitHub per condividere il link APK.")
                    return@launch
                }

                val remoteResult = AppUpdateManager.fetchLatestApkShareInfo(repo)
                val info = remoteResult.getOrNull() ?: run {
                    val cachedRelease = when (val upd = appUpdateStateFlow.value) {
                        is AppUpdateState.UpdateAvailable -> upd.release
                        is AppUpdateState.Downloading -> upd.release
                        is AppUpdateState.Verifying -> upd.release
                        is AppUpdateState.ReadyToInstall -> upd.release
                        is AppUpdateState.Error -> upd.release
                        else -> null
                    }
                    cachedRelease?.let { rel ->
                        LatestApkShareInfo(
                            apkDownloadUrl = rel.apkDownloadUrl,
                            apkFileName = rel.apkFileName,
                            versionName = rel.versionName,
                            versionCode = rel.versionCode,
                            tagName = rel.tagName
                        )
                    }
                }

                if (info == null) {
                    emitMessage(
                        remoteResult.exceptionOrNull()?.message
                            ?: "Impossibile recuperare il link APK dell'ultima versione."
                    )
                    return@launch
                }

                val versionLabel = buildString {
                    if (info.versionName.isNotBlank()) {
                        append("v").append(info.versionName.removePrefix("v").removePrefix("V"))
                    }
                    if (info.versionCode != null) {
                        if (isNotEmpty()) append(" ")
                        append("(build ").append(info.versionCode).append(")")
                    }
                }.ifBlank { info.tagName.ifBlank { "ultima versione" } }

                val subject = "Trovali $versionLabel — APK"
                val shareText = "Scarica l'ultima versione di Trovali ($versionLabel):\n${info.apkDownloadUrl}"
                onReady(subject, shareText)
            } finally {
                onFinished()
            }
        }
    }

    fun triggerAutoSyncOnResume() {
        viewModelScope.launch {
            reconcileExpiredTimeoutsNow()
            val snapshot = prefsStore.getSnapshot()
            if (FirebaseBootstrap.ensureInitialized(appContext)) {
                if (snapshot.fcmToken.isBlank()) {
                    val tokenRes = FirebaseBootstrap.refreshAndPersistToken(appContext)
                    if (tokenRes.isSuccess && snapshot.needsSyncRecovery) {
                        val summary = SyncEngine.propagateSelfProfileToPeers(appContext)
                        if (summary.succeededPeers > 0) {
                            prefsStore.setNeedsSyncRecovery(false)
                        }
                    }
                } else {
                    FirebaseBootstrap.syncTopicSubscription(appContext, snapshot.selfMembershipMode)
                    if (snapshot.needsSyncRecovery) {
                        val summary = SyncEngine.propagateSelfProfileToPeers(appContext)
                        if (summary.succeededPeers > 0) {
                            prefsStore.setNeedsSyncRecovery(false)
                        }
                    }
                }
            }
        }
    }

    private fun observeHistoryUpdatesForPreviewReset() {
        viewModelScope.launch {
            var lastDeviceId: String? = null
            var lastHeadSignature: String? = null
            selectedDeviceHistoryFlow.collect { entries ->
                val head = entries.firstOrNull()
                val currentDeviceId = head?.deviceId
                val headSignature = head?.let { "${it.requestId}|${it.updatedAtMillis}|${it.fixTimestampMillis}" }
                if (currentDeviceId != lastDeviceId || headSignature != lastHeadSignature) {
                    lastDeviceId = currentDeviceId
                    lastHeadSignature = headSignature
                    previewedHistoryEntryFlow.value = null
                }
            }
        }
    }

    private fun observeBusyTimeouts() {
        viewModelScope.launch {
            combine(dao.observeAll(), prefsStore.settingsFlow) { devices, settings ->
                devices to settings
            }.collectLatest { (devices, settings) ->
                syncTimeoutWatchdogs(devices, settings)
            }
        }
    }

    private suspend fun reconcileExpiredTimeoutsNow(snapshotSettings: LocalSettings? = null) {
        val settings = snapshotSettings ?: prefsStore.getSnapshot()
        dao.clearExpiredOnlineWatches(System.currentTimeMillis())
        val devices = dao.getAllOnce()
        syncTimeoutWatchdogs(devices, settings)
    }

    private suspend fun syncTimeoutWatchdogs(
        devices: List<PairedDeviceEntity>,
        settings: LocalSettings
    ) {
        val now = System.currentTimeMillis()
        val activeIds = mutableSetOf<String>()

        for (device in devices) {
            val isPending = device.statusEnum == RequestStatus.PENDING
            val isStage2 = !isPending && device.isStage2Running
            if (!isPending && !isStage2) continue

            activeIds += device.installationId
            val timeoutMs = if (isPending) {
                computePendingTimeoutMillis(settings.fastTimeoutSec)
            } else {
                computeStage2TimeoutMillis(settings.preciseTimeoutSec)
            }
            val startAt = device.updatedAtMillis.takeIf { it > 0L } ?: now
            val remainingMs = (startAt + timeoutMs) - now
            val watchKey = "${device.installationId}|${device.lastRequestStatus}|${device.activeRequestId.orEmpty()}|$startAt|$timeoutMs"

            if (remainingMs <= 0L) {
                timeoutJobs.remove(device.installationId)?.job?.cancel()
                expireBusyDevice(device, isPending, timeoutMs)
            } else {
                val existing = timeoutJobs[device.installationId]
                if (existing == null || existing.key != watchKey || !existing.job.isActive) {
                    existing?.job?.cancel()
                    val job = viewModelScope.launch {
                        delay(remainingMs)
                        expireBusyDevice(device, isPending, timeoutMs)
                    }
                    timeoutJobs[device.installationId] = ScheduledTimeoutEntry(watchKey, job)
                }
            }
        }

        val staleIds = timeoutJobs.keys.filter { it !in activeIds }
        for (id in staleIds) {
            timeoutJobs.remove(id)?.job?.cancel()
        }
    }

    private suspend fun expireBusyDevice(
        device: PairedDeviceEntity,
        wasPending: Boolean,
        timeoutMs: Long
    ) {
        val now = System.currentTimeMillis()
        if (wasPending) {
            val timeoutSec = (timeoutMs / 1000L).coerceAtLeast(1L)
            val msg = "Nessuna risposta da ${device.name} entro ${timeoutSec}s (dispositivo spento, offline o irraggiungibile)."
            val updated = dao.markTimeoutIfPending(
                id = device.installationId,
                requestId = device.activeRequestId,
                errorMessage = msg,
                updatedAt = now
            )
            if (updated > 0) {
                emitMessage(msg)
            }
        } else {
            val updated = dao.finishStage2AsLocalTimeout(
                id = device.installationId,
                requestId = device.activeRequestId,
                updatedAt = now
            )
            if (updated > 0) {
                device.activeRequestId?.takeIf { it.isNotBlank() }?.let { reqId ->
                    historyDao.markStage2TimeoutForRequest(device.installationId, reqId, now)
                }
                emitMessage("Affinamento GPS di ${device.name} scaduto (nessuna risposta Fase 2).")
            }
        }
    }

    fun selectDevice(deviceId: String) {
        viewModelScope.launch {
            previewedHistoryEntryFlow.value = null
            LiveTrackingCoordinator.clearTrailIfInactiveForOtherDevice(deviceId)
            prefsStore.updateSelectedDeviceId(deviceId)
        }
    }

    fun selectHistoryEntry(entry: LocationHistoryEntryEntity) {
        val latest = selectedDeviceHistoryFlow.value.firstOrNull()
        previewedHistoryEntryFlow.value = if (latest != null && latest.id == entry.id) {
            null
        } else {
            entry
        }
    }

    fun clearHistoryPreview() {
        previewedHistoryEntryFlow.value = null
    }

    fun updateMapLayerMode(mode: MapLayerMode) {
        viewModelScope.launch {
            prefsStore.updateMapLayerMode(mode)
        }
    }

    fun requestDeviceLocation(device: PairedDeviceEntity) {
        viewModelScope.launch {
            previewedHistoryEntryFlow.value = null
            if (LiveTrackingCoordinator.state.value?.isActive == true) {
                stopLiveTrackingInternal("LOCATE_REQUEST")
            }
            LiveTrackingCoordinator.clearTrailIfInactiveForDevice(device.installationId)
            prefsStore.updateSelectedDeviceId(device.installationId)
            val state = uiState.value
            val serviceAccount = keyStore.loadServiceAccountConfig()
            if (serviceAccount == null) {
                emitMessage("Importa il file JSON Service Account nelle Impostazioni per inviare richieste.")
                return@launch
            }
            val replyToken = state.localSettings.fcmToken
            if (replyToken.isBlank()) {
                emitMessage("Token FCM locale non disponibile. Verifica la configurazione Firebase nelle Impostazioni.")
                return@launch
            }
            if (device.fcmToken.isBlank()) {
                emitMessage("Token FCM mancante per ${device.name}.")
                return@launch
            }

            val requestId = UUID.randomUUID().toString()
            val now = System.currentTimeMillis()
            dao.markPending(device.installationId, requestId, now)

            val payload = LocationRequestPayload(
                requestId = requestId,
                requesterId = state.localSettings.installationId,
                requesterName = state.localSettings.deviceName,
                replyToToken = replyToken,
                sentAtMillis = now,
                fastTimeoutSec = state.localSettings.fastTimeoutSec,
                preciseTimeoutSec = state.localSettings.preciseTimeoutSec,
                maxAccuracyMeters = state.localSettings.maxAccuracyMeters,
                minSatellites = state.localSettings.minSatellites,
                stage2GpsOnly = false
            )

            val ttlSec = (state.localSettings.fastTimeoutSec + state.localSettings.preciseTimeoutSec + 30)
                .toLong()
                .coerceIn(60L, 180L)
            val result = FcmV1Client.sendDataMessage(
                serviceAccount = serviceAccount,
                targetFcmToken = device.fcmToken,
                data = payload.toFcmDataMap(),
                ttlSeconds = ttlSec
            )
            result.onFailure { err ->
                timeoutJobs.remove(device.installationId)?.job?.cancel()
                val message = err.message ?: "Errore invio richiesta FCM."
                dao.markError(device.installationId, message, System.currentTimeMillis())
                emitMessage(message)
            }
        }
    }

    fun requestOnlineWatch(device: PairedDeviceEntity) {
        viewModelScope.launch {
            val state = uiState.value
            val serviceAccount = keyStore.loadServiceAccountConfig()
            if (serviceAccount == null) {
                emitMessage("Importa il file JSON Service Account nelle Impostazioni per inviare richieste.")
                return@launch
            }
            val replyToken = state.localSettings.fcmToken
            if (replyToken.isBlank()) {
                emitMessage("Token FCM locale non disponibile.")
                return@launch
            }
            if (device.fcmToken.isBlank()) {
                emitMessage("Token FCM mancante per ${device.name}.")
                return@launch
            }

            val watchId = UUID.randomUUID().toString()
            val now = System.currentTimeMillis()
            val expiresAt = now + ONLINE_WATCH_DURATION_MS
            dao.setOnlineWatch(device.installationId, watchId, expiresAt, now)

            val payload = LocationRequestPayload(
                requestId = watchId,
                requesterId = state.localSettings.installationId,
                requesterName = state.localSettings.deviceName,
                replyToToken = replyToken,
                sentAtMillis = now,
                fastTimeoutSec = state.localSettings.fastTimeoutSec,
                preciseTimeoutSec = state.localSettings.preciseTimeoutSec,
                maxAccuracyMeters = state.localSettings.maxAccuracyMeters,
                minSatellites = state.localSettings.minSatellites,
                stage2GpsOnly = false,
                onlineWatch = true,
                expiresAtMillis = expiresAt
            )
            val result = FcmV1Client.sendDataMessage(
                serviceAccount = serviceAccount,
                targetFcmToken = device.fcmToken,
                data = payload.toFcmDataMap(LocationProtocol.TYPE_ONLINE_WATCH),
                ttlSeconds = ONLINE_WATCH_TTL_SEC
            )
            result.onSuccess {
                emitMessage("Avviso attivo per 24 ore: riceverai una notifica appena ${device.name} torna online.")
            }.onFailure { err ->
                dao.clearOnlineWatch(device.installationId)
                emitMessage(err.message ?: "Impossibile attivare l'avviso online.")
            }
        }
    }

    fun cancelOnlineWatch(deviceId: String) {
        viewModelScope.launch {
            dao.clearOnlineWatch(deviceId)
            emitMessage("Avviso di rientro online annullato.")
        }
    }

    fun startLiveTracking(device: PairedDeviceEntity) {
        viewModelScope.launch {
            val state = uiState.value
            val serviceAccount = keyStore.loadServiceAccountConfig()
            if (serviceAccount == null) {
                emitMessage("Importa il file JSON Service Account nelle Impostazioni per avviare Live.")
                return@launch
            }
            val replyToken = state.localSettings.fcmToken
            if (replyToken.isBlank()) {
                emitMessage("Token FCM locale non disponibile.")
                return@launch
            }
            if (device.fcmToken.isBlank()) {
                emitMessage("Token FCM mancante per ${device.name}.")
                return@launch
            }

            if (LiveTrackingCoordinator.state.value?.isActive == true) {
                stopLiveTrackingInternal("SWITCHED_DEVICE")
            }

            previewedHistoryEntryFlow.value = null
            timeoutJobs.remove(device.installationId)?.job?.cancel()
            LiveTrackingCoordinator.clearTrailIfInactiveForDevice(device.installationId)
            prefsStore.updateSelectedDeviceId(device.installationId)

            val sessionId = UUID.randomUUID().toString()
            val now = System.currentTimeMillis()
            LiveTrackingCoordinator.startSession(
                deviceId = device.installationId,
                sessionId = sessionId,
                durationSec = LIVE_TRACK_DURATION_SEC,
                nowMillis = now
            )

            liveTrackingWatchdogJob?.cancel()
            liveTrackingWatchdogJob = viewModelScope.launch {
                delay(LIVE_TRACK_WATCHDOG_MS)
                if (LiveTrackingCoordinator.isSessionActive(sessionId)) {
                    LiveTrackingCoordinator.markStopped(sessionId, "AUTO_STOP_TIMEOUT")
                    emitMessage("Inseguimento Live di ${device.name} terminato (durata massima 1 minuto).")
                }
            }

            val payload = TrackStartPayload(
                sessionId = sessionId,
                requesterId = state.localSettings.installationId,
                requesterName = state.localSettings.deviceName,
                replyToToken = replyToken,
                sentAtMillis = now,
                durationSec = LIVE_TRACK_DURATION_SEC,
                intervalSec = LIVE_TRACK_INTERVAL_SEC
            )
            val result = FcmV1Client.sendDataMessage(
                serviceAccount = serviceAccount,
                targetFcmToken = device.fcmToken,
                data = payload.toFcmDataMap(),
                ttlSeconds = 30L
            )
            result.onSuccess {
                emitMessage("Inseguimento Live avviato su ${device.name} (aggiornamento ogni ${LIVE_TRACK_INTERVAL_SEC}s per 1 minuto).")
            }.onFailure { err ->
                liveTrackingWatchdogJob?.cancel()
                LiveTrackingCoordinator.markStopped(sessionId, "SEND_FAILED")
                LiveTrackingCoordinator.clearTrailIfInactiveForDevice(device.installationId)
                emitMessage(err.message ?: "Impossibile avviare Inseguimento Live.")
            }
        }
    }

    fun stopLiveTracking(reason: String = "LOCAL_STOP") {
        viewModelScope.launch {
            stopLiveTrackingInternal(reason)
        }
    }

    private suspend fun stopLiveTrackingInternal(reason: String) {
        liveTrackingWatchdogJob?.cancel()
        liveTrackingWatchdogJob = null
        val stopped = LiveTrackingCoordinator.stopCurrentLocally(reason) ?: return
        val serviceAccount = keyStore.loadServiceAccountConfig() ?: return
        val target = dao.getById(stopped.deviceId) ?: return
        val targetToken = target.fcmToken.takeIf { it.isNotBlank() } ?: return
        val localId = prefsStore.getSnapshot().installationId
        FcmV1Client.sendDataMessage(
            serviceAccount = serviceAccount,
            targetFcmToken = targetToken,
            data = TrackStopPayload(
                sessionId = stopped.sessionId,
                originId = localId
            ).toFcmDataMap(),
            ttlSeconds = 30L
        )
    }

    fun updateLocalDeviceName(newName: String) {
        viewModelScope.launch {
            val trimmed = newName.trim()
            if (trimmed.isEmpty()) {
                emitMessage("Il nome del dispositivo non può essere vuoto.")
                return@launch
            }
            prefsStore.updateDeviceName(trimmed)
            if (uiState.value.credentials.isServiceAccountReady && uiState.value.devices.isNotEmpty()) {
                val summary = SyncEngine.propagateSelfProfileToPeers(appContext)
                if (summary.succeededPeers > 0) {
                    emitMessage("Nome aggiornato e inviato a ${summary.succeededPeers} dispositivi.")
                } else {
                    emitMessage("Nome dispositivo aggiornato localmente.")
                }
            } else {
                emitMessage("Nome dispositivo aggiornato.")
            }
        }
    }

    fun saveWizardDeviceName(newName: String) {
        viewModelScope.launch {
            val trimmed = newName.trim()
            if (trimmed.isNotEmpty() && trimmed != prefsStore.getSnapshot().deviceName) {
                prefsStore.updateDeviceName(trimmed)
            }
        }
    }

    fun completeSetupWizard(deviceName: String, onCompleted: () -> Unit) {
        if (isCompletingWizardFlow.value) return
        viewModelScope.launch {
            isCompletingWizardFlow.value = true
            try {
                val trimmed = deviceName.trim()
                val snapshotBefore = prefsStore.getSnapshot()
                if (trimmed.isNotEmpty() && trimmed != snapshotBefore.deviceName) {
                    prefsStore.updateDeviceName(trimmed)
                }

                val tokenResult = if (snapshotBefore.fcmToken.isBlank()) {
                    FirebaseBootstrap.refreshAndPersistToken(appContext)
                } else {
                    FirebaseBootstrap.syncTopicSubscription(appContext, snapshotBefore.selfMembershipMode)
                    Result.success(snapshotBefore.fcmToken)
                }

                prefsStore.setSetupWizardCompleted(true)
                if (tokenResult.isFailure) {
                    val errMsg = tokenResult.exceptionOrNull()?.message ?: "Token FCM non disponibile."
                    fcmErrorFlow.value = errMsg
                    emitMessage("Configurazione salvata, ma impossibile ottenere il token FCM: $errMsg")
                } else {
                    emitMessage(
                        "Configurazione completata! Apri Impostazioni per associare un telefono Famiglia o Ospite tramite QR."
                    )
                }
                onCompleted()
            } finally {
                isCompletingWizardFlow.value = false
            }
        }
    }

    val nfcSenderState: StateFlow<NfcSenderSessionUiState> = NfcProvisioningSessionManager.uiState

    fun armNfcProvisioningSession(requestedRole: DeviceRole) {
        val credentials = keyStore.loadSummary()
        val firebaseConfig = credentials.firebaseConfig ?: FirebaseOptions.fromResource(appContext)
            ?.takeIf { !it.projectId.isNullOrBlank() && !it.gcmSenderId.isNullOrBlank() }
            ?.let { opts ->
                FirebaseClientConfig(
                    projectId = opts.projectId.orEmpty(),
                    projectNumber = opts.gcmSenderId.orEmpty(),
                    applicationId = opts.applicationId,
                    apiKey = opts.apiKey,
                    packageName = appContext.packageName,
                    importedAtMillis = System.currentTimeMillis()
                )
            }
        val serviceAccountConfig = credentials.serviceAccountConfig
        if (firebaseConfig == null || serviceAccountConfig == null) {
            emitMessage("Configura prima entrambi i file JSON in Avanzate per usare l'invio NFC.")
            return
        }
        viewModelScope.launch {
            val settings = prefsStore.getSnapshot()
            if (settings.installationId.isBlank() || settings.fcmToken.isBlank()) {
                emitMessage("Token FCM non ancora pronto. Aggiorna il token prima di inviare via NFC.")
                return@launch
            }
            val effectiveRole = if (settings.selfMembershipMode == SelfMembershipMode.GUEST_ONLY) {
                DeviceRole.GUEST
            } else {
                requestedRole
            }
            NfcProvisioningSessionManager.armSession(
                firebaseConfig = firebaseConfig,
                serviceAccountConfig = serviceAccountConfig,
                senderId = settings.installationId,
                senderName = settings.deviceName.ifBlank { "Dispositivo Trovali" },
                senderToken = settings.fcmToken,
                senderQrSecret = settings.qrSecret,
                assignedRole = effectiveRole
            )
        }
    }

    fun disarmNfcProvisioningSession() {
        NfcProvisioningSessionManager.disarmAndReset()
    }

    fun completeNfcProvisionedSetup(
        deviceName: String,
        bundle: NfcProvisionedBundle,
        onCompleted: () -> Unit
    ) {
        if (isCompletingWizardFlow.value) return
        viewModelScope.launch {
            isCompletingWizardFlow.value = true
            try {
                val trimmed = deviceName.trim()
                val snapshotBefore = prefsStore.getSnapshot()
                if (trimmed.isNotEmpty() && trimmed != snapshotBefore.deviceName) {
                    prefsStore.updateDeviceName(trimmed)
                }

                withContext(Dispatchers.IO) {
                    keyStore.saveFirebaseConfig(bundle.firebaseConfig)
                    keyStore.saveServiceAccountConfig(bundle.serviceAccountConfig)
                }
                credentialsFlow.value = keyStore.loadSummary()
                FirebaseBootstrap.reinitializeWithConfig(appContext, bundle.firebaseConfig)
                prefsStore.clearFcmToken()

                val targetMode = if (bundle.assignedRole == DeviceRole.FAMILY) {
                    SelfMembershipMode.FAMILY
                } else {
                    SelfMembershipMode.GUEST_ONLY
                }
                prefsStore.updateSelfMembershipMode(targetMode)

                // Immediately register sender in Room so HomeScreen is populated right at the end of Step 3
                if (bundle.senderId.isNotBlank() && bundle.senderId != snapshotBefore.installationId) {
                    val now = System.currentTimeMillis()
                    val existingSender = dao.getById(bundle.senderId)
                    val senderEntity = PairedDeviceEntity(
                        installationId = bundle.senderId,
                        name = bundle.senderName.ifBlank { existingSender?.name ?: "Dispositivo Trovali" },
                        fcmToken = bundle.senderToken,
                        role = DeviceRole.FAMILY.storageValue,
                        allowLocateMe = true,
                        isBanned = false,
                        isDeleted = false,
                        blockedAttemptCount = 0,
                        lastBlockedAttemptAtMillis = 0L,
                        version = (existingSender?.version ?: 0L) + 1L,
                        updatedAtMillis = now,
                        lastSyncedAtMillis = now
                    )
                    dao.upsert(senderEntity)
                    prefsStore.updateSelectedDeviceId(senderEntity.installationId)
                }

                val tokenResult = FirebaseBootstrap.refreshAndPersistToken(appContext)
                prefsStore.setSetupWizardCompleted(true)

                if (tokenResult.isFailure) {
                    val errMsg = tokenResult.exceptionOrNull()?.message ?: "Token FCM non disponibile."
                    fcmErrorFlow.value = errMsg
                    emitMessage("Credenziali ricevute via NFC, ma impossibile ottenere il token FCM: $errMsg")
                    onCompleted()
                    return@launch
                }

                val pairResult = SyncEngine.sendNfcAutoPairRequest(appContext, bundle)
                val senderLabel = bundle.senderName.ifBlank { "dispositivo mittente" }
                if (pairResult.isSuccess) {
                    emitMessage("Configurazione NFC completata e associato con $senderLabel!")
                } else {
                    emitMessage("Configurazione NFC completata! $senderLabel aggiunto; completa la conferma remota appena sei online.")
                }
                onCompleted()
            } finally {
                isCompletingWizardFlow.value = false
            }
        }
    }

    fun updateLocationThresholds(
        fastTimeoutSec: Int,
        preciseTimeoutSec: Int,
        maxAccuracyMeters: Int,
        minSatellites: Int
    ) {
        viewModelScope.launch {
            prefsStore.updateLocationThresholds(
                fastTimeoutSec = fastTimeoutSec,
                preciseTimeoutSec = preciseTimeoutSec,
                maxAccuracyMeters = maxAccuracyMeters,
                minSatellites = minSatellites,
                stage2GpsOnly = false
            )
        }
    }

    fun propagateLocationSettingsToPeers() {
        viewModelScope.launch {
            val state = uiState.value
            if (state.localSettings.selfMembershipMode == SelfMembershipMode.GUEST_ONLY) {
                emitMessage("Solo i membri Famiglia possono propagare i parametri agli altri dispositivi.")
                return@launch
            }
            if (!state.credentials.isServiceAccountReady) {
                emitMessage("Importa il JSON del Service Account per propagare i parametri.")
                return@launch
            }
            if (state.devices.none { it.isFamily }) {
                emitMessage("Nessun dispositivo Famiglia associato a cui inviare i parametri.")
                return@launch
            }
            isPropagatingSettingsFlow.value = true
            val summary = SyncEngine.propagateLocationSettingsToPeers(appContext)
            isPropagatingSettingsFlow.value = false
            emitMessage(
                if (summary.attemptedPeers == 0) {
                    "Nessun altro dispositivo Famiglia da aggiornare."
                } else if (summary.failedPeers == 0) {
                    "Parametri inviati a ${summary.succeededPeers}/${summary.attemptedPeers} dispositivi Famiglia."
                } else {
                    "Parametri inviati a ${summary.succeededPeers}/${summary.attemptedPeers} dispositivi Famiglia (${summary.failedPeers} non raggiunti)."
                }
            )
        }
    }

    fun refreshFcmToken(silent: Boolean = false) {
        viewModelScope.launch {
            isRefreshingTokenFlow.value = true
            fcmErrorFlow.value = null
            val res = FirebaseBootstrap.refreshAndPersistToken(appContext)
            res.onSuccess {
                if (dao.getAllOnce().isNotEmpty() && uiState.value.credentials.isServiceAccountReady) {
                    SyncEngine.propagateSelfProfileToPeers(appContext)
                }
                if (!silent) emitMessage("Token FCM aggiornato.")
            }.onFailure { err ->
                fcmErrorFlow.value = err.message
                if (!silent) emitMessage(err.message ?: "Impossibile ottenere il token FCM.")
            }
            isRefreshingTokenFlow.value = false
        }
    }

    fun importGoogleServicesFromUri(uri: Uri) {
        viewModelScope.launch {
            val raw = readTextFromUri(uri)
            if (raw == null) {
                emitMessage("Impossibile leggere il file selezionato.")
                return@launch
            }
            val parsed = withContext(Dispatchers.IO) {
                keyStore.importGoogleServicesJson(raw)
            }
            parsed.onSuccess { config ->
                credentialsFlow.value = keyStore.loadSummary()
                FirebaseBootstrap.reinitializeWithConfig(appContext, config)
                prefsStore.clearFcmToken()
                emitMessage("google-services.json importato (Progetto: ${config.projectId}).")
                refreshFcmToken(silent = false)
            }.onFailure { err ->
                emitMessage(err.message ?: "File google-services.json non valido.")
            }
        }
    }

    fun importServiceAccountFromUri(uri: Uri) {
        viewModelScope.launch {
            val raw = readTextFromUri(uri)
            if (raw == null) {
                emitMessage("Impossibile leggere il file selezionato.")
                return@launch
            }
            val parsed = withContext(Dispatchers.IO) {
                keyStore.importServiceAccountJson(raw)
            }
            parsed.onSuccess { config ->
                credentialsFlow.value = keyStore.loadSummary()
                emitMessage("Service Account importato (${config.clientEmail}).")
            }.onFailure { err ->
                emitMessage(err.message ?: "File Service Account non valido.")
            }
        }
    }

    fun clearFirebaseConfig() {
        viewModelScope.launch {
            withContext(Dispatchers.IO) {
                keyStore.clearFirebaseConfig()
                FirebaseBootstrap.clearRuntimeApps(appContext)
            }
            prefsStore.clearFcmToken()
            credentialsFlow.value = keyStore.loadSummary()
            fcmErrorFlow.value = null
            if (FirebaseBootstrap.isFirebaseInitialized(appContext)) {
                refreshFcmToken(silent = true)
            }
            emitMessage("Override Firebase rimosso.")
        }
    }

    fun clearServiceAccountConfig() {
        viewModelScope.launch {
            withContext(Dispatchers.IO) {
                keyStore.clearServiceAccountConfig()
            }
            credentialsFlow.value = keyStore.loadSummary()
            emitMessage("Credenziali Service Account rimosse.")
        }
    }

    fun onQrScannedForPairing(payload: QrRegistrationPayload, targetDeviceIdToUpdate: String? = null) {
        viewModelScope.launch {
            val localId = uiState.value.localSettings.installationId
            if (payload.installationId == localId) {
                emitMessage("Questo è il QR code del dispositivo corrente.")
                return@launch
            }

            if (targetDeviceIdToUpdate != null) {
                val existingTarget = dao.getById(targetDeviceIdToUpdate)
                if (existingTarget != null &&
                    !existingTarget.isDeleted &&
                    !existingTarget.isBanned &&
                    existingTarget.installationId == payload.installationId
                ) {
                    val now = System.currentTimeMillis()
                    val updated = existingTarget.copy(
                        fcmToken = payload.fcmToken,
                        version = existingTarget.version + 1L,
                        updatedAtMillis = now
                    )
                    dao.upsert(updated)
                    prefsStore.updateSelectedDeviceId(updated.installationId)
                    if (uiState.value.credentials.isServiceAccountReady) {
                        SyncEngine.pairDeviceFromQr(
                            context = appContext,
                            targetDevice = updated,
                            role = updated.roleEnum,
                            targetQrSecret = payload.qrSecret
                        )
                    }
                    emitMessage("Token QR aggiornato per ${updated.name}.")
                    return@launch
                }
            }

            val existingSameId = dao.getById(payload.installationId)
            if (existingSameId != null && !existingSameId.isDeleted && !existingSameId.isBanned) {
                val now = System.currentTimeMillis()
                val updated = existingSameId.copy(
                    fcmToken = payload.fcmToken,
                    version = existingSameId.version + 1L,
                    updatedAtMillis = now
                )
                dao.upsert(updated)
                prefsStore.updateSelectedDeviceId(updated.installationId)
                if (uiState.value.credentials.isServiceAccountReady) {
                    SyncEngine.pairDeviceFromQr(
                        context = appContext,
                        targetDevice = updated,
                        role = updated.roleEnum,
                        targetQrSecret = payload.qrSecret
                    )
                }
                emitMessage("Token aggiornato per ${updated.name}.")
                return@launch
            }

            // New, deleted, banned, or replaced device -> ask role (Famiglia vs Ospite)
            pendingQrSelectionFlow.value = PendingQrSelection(
                payload = payload,
                targetDeviceIdToUpdate = targetDeviceIdToUpdate
            )
        }
    }

    fun dismissQrRoleSelection() {
        pendingQrSelectionFlow.value = null
    }

    fun confirmQrPairingWithRole(selection: PendingQrSelection, requestedRole: DeviceRole) {
        pendingQrSelectionFlow.value = null
        viewModelScope.launch {
            val settings = prefsStore.getSnapshot()
            val payload = selection.payload
            if (payload.installationId == settings.installationId) return@launch

            val effectiveRole = if (settings.selfMembershipMode == SelfMembershipMode.GUEST_ONLY) {
                DeviceRole.GUEST
            } else {
                requestedRole
            }
            val now = System.currentTimeMillis()

            if (selection.targetDeviceIdToUpdate != null &&
                selection.targetDeviceIdToUpdate != payload.installationId
            ) {
                val prevTarget = dao.getById(selection.targetDeviceIdToUpdate)
                if (prevTarget != null) {
                    dao.markDeletedTombstone(prevTarget.installationId, prevTarget.version + 1L, now)
                }
            }

            val existing = dao.getById(payload.installationId)
            val resolvedName = if (selection.targetDeviceIdToUpdate != null && existing != null && !existing.isDeleted) {
                existing.name
            } else {
                payload.name
            }
            val nextVersion = (existing?.version ?: 0L) + 1L
            val entity = PairedDeviceEntity(
                installationId = payload.installationId,
                name = resolvedName,
                fcmToken = payload.fcmToken,
                role = effectiveRole.storageValue,
                allowLocateMe = true,
                notifyOnRequest = existing?.takeIf { !it.isDeleted && !it.isBanned }?.notifyOnRequest ?: false,
                isBanned = false,
                isDeleted = false,
                blockedAttemptCount = 0,
                lastBlockedAttemptAtMillis = 0L,
                version = nextVersion,
                updatedAtMillis = now
            )
            dao.upsert(entity)
            prefsStore.updateSelectedDeviceId(entity.installationId)

            val summary = SyncEngine.pairDeviceFromQr(
                context = appContext,
                targetDevice = entity,
                role = effectiveRole,
                targetQrSecret = payload.qrSecret
            )
            val roleLabel = if (effectiveRole == DeviceRole.FAMILY) "Famiglia" else "Ospite (1-a-1)"
            if (summary.succeededPeers > 0) {
                emitMessage("'${entity.name}' aggiunto come $roleLabel e associato.")
            } else {
                emitMessage("'${entity.name}' aggiunto localmente come $roleLabel (verifica Service Account/rete per il collegamento remoto).")
            }
        }
    }

    fun sendReversePairRequest(selection: PendingQrSelection) {
        pendingQrSelectionFlow.value = null
        viewModelScope.launch {
            val res = SyncEngine.sendReversePairRequest(appContext, selection.payload)
            res.onSuccess {
                emitMessage(
                    "Richiesta inviata a '${selection.payload.name}'. Chiedigli di confermare Famiglia o Ospite sul suo schermo."
                )
            }.onFailure { err ->
                emitMessage(err.message ?: "Impossibile inviare la richiesta di associazione.")
            }
        }
    }

    fun confirmIncomingPairRequest(request: PairRequestPayload, requestedRole: DeviceRole) {
        viewModelScope.launch {
            prefsStore.setPendingPairRequestJson(null)
            val settings = prefsStore.getSnapshot()
            if (request.originId == settings.installationId) return@launch

            val effectiveRole = if (settings.selfMembershipMode == SelfMembershipMode.GUEST_ONLY) {
                DeviceRole.GUEST
            } else {
                requestedRole
            }
            val now = System.currentTimeMillis()
            val existing = dao.getById(request.originId)
            val entity = PairedDeviceEntity(
                installationId = request.originId,
                name = request.originName.ifBlank { existing?.name ?: "Dispositivo Trovali" },
                fcmToken = request.originToken,
                role = effectiveRole.storageValue,
                allowLocateMe = true,
                notifyOnRequest = existing?.takeIf { !it.isDeleted && !it.isBanned }?.notifyOnRequest ?: false,
                isBanned = false,
                isDeleted = false,
                blockedAttemptCount = 0,
                lastBlockedAttemptAtMillis = 0L,
                version = maxOf((existing?.version ?: 0L) + 1L, request.originVersion),
                updatedAtMillis = now
            )
            dao.upsert(entity)
            prefsStore.updateSelectedDeviceId(entity.installationId)

            val summary = SyncEngine.pairDeviceFromQr(
                context = appContext,
                targetDevice = entity,
                role = effectiveRole,
                targetQrSecret = request.originQrSecret
            )
            val roleLabel = if (effectiveRole == DeviceRole.FAMILY) "Famiglia" else "Ospite (1-a-1)"
            if (summary.succeededPeers > 0) {
                emitMessage("'${entity.name}' aggiunto come $roleLabel.")
            } else {
                emitMessage("'${entity.name}' aggiunto localmente come $roleLabel (invio remoto non riuscito).")
            }
        }
    }

    fun rejectIncomingPairRequest(request: PairRequestPayload, alsoBan: Boolean = false) {
        viewModelScope.launch {
            prefsStore.setPendingPairRequestJson(null)
            if (alsoBan) {
                SyncEngine.banDeviceAndPropagate(
                    context = appContext,
                    targetId = request.originId,
                    targetName = request.originName,
                    targetToken = request.originToken
                )
                emitMessage("Richiesta rifiutata e dispositivo espulso.")
            } else {
                val now = System.currentTimeMillis()
                val existing = dao.getById(request.originId)
                if (existing == null) {
                    dao.upsert(
                        PairedDeviceEntity(
                            installationId = request.originId,
                            name = request.originName.ifBlank { "Dispositivo rifiutato" },
                            fcmToken = request.originToken,
                            role = DeviceRole.GUEST.storageValue,
                            allowLocateMe = false,
                            isBanned = false,
                            isDeleted = true,
                            updatedAtMillis = now
                        )
                    )
                } else {
                    dao.markDeletedTombstone(request.originId, existing.version + 1L, now)
                }
                emitMessage("Richiesta di associazione rifiutata.")
            }
        }
    }

    fun banDevice(deviceId: String, name: String = "", token: String = "") {
        viewModelScope.launch {
            if (uiState.value.selectedDeviceId == deviceId) {
                prefsStore.updateSelectedDeviceId(null)
            }
            val summary = SyncEngine.banDeviceAndPropagate(
                context = appContext,
                targetId = deviceId,
                targetName = name,
                targetToken = token
            )
            if (summary.succeededPeers > 0) {
                emitMessage("Dispositivo espulso e provvedimento comunicato alla Famiglia.")
            } else {
                emitMessage("Dispositivo espulso definitivamente.")
            }
        }
    }

    fun unbanDevice(deviceId: String) {
        viewModelScope.launch {
            val existing = dao.getById(deviceId) ?: return@launch
            dao.upsert(
                existing.copy(
                    isBanned = false,
                    isDeleted = true,
                    allowLocateMe = false,
                    blockedAttemptCount = 0,
                    lastBlockedAttemptAtMillis = 0L,
                    updatedAtMillis = System.currentTimeMillis()
                )
            )
            emitMessage("Dispositivo riammesso. Scansiona il suo QR se vuoi riassociarlo.")
        }
    }

    fun dismissBlockedAttempt(deviceId: String) {
        viewModelScope.launch {
            dao.clearBlockedAttempts(deviceId)
        }
    }

    fun regenerateQrSecret() {
        viewModelScope.launch {
            prefsStore.regenerateQrSecret()
            emitMessage("Codice QR rigenerato: i QR condivisi in precedenza non sono più validi.")
        }
    }

    fun renameDevice(deviceId: String, newName: String) {
        viewModelScope.launch {
            val trimmed = newName.trim()
            if (trimmed.isEmpty()) return@launch
            val existing = dao.getById(deviceId) ?: return@launch
            val now = System.currentTimeMillis()
            dao.renameWithVersion(deviceId, trimmed, existing.version + 1L, now)
            emitMessage("Dispositivo rinominato in '$trimmed' (solo su questo telefono).")
        }
    }

    fun deleteDevice(deviceId: String) {
        viewModelScope.launch {
            val existing = dao.getById(deviceId) ?: return@launch
            val now = System.currentTimeMillis()
            dao.markDeletedTombstone(deviceId, existing.version + 1L, now)
            historyDao.deleteForDevice(deviceId)
            if (previewedHistoryEntryFlow.value?.deviceId == deviceId) {
                previewedHistoryEntryFlow.value = null
            }
            if (uiState.value.selectedDeviceId == deviceId) {
                prefsStore.updateSelectedDeviceId(null)
            }
            emitMessage("Dispositivo '${existing.name}' rimosso localmente.")
        }
    }

    fun exportConfigBackupToUri(uri: Uri) {
        viewModelScope.launch {
            val settings = prefsStore.ensureIdentityInitialized()
            val firebaseConfig = withContext(Dispatchers.IO) {
                keyStore.loadFirebaseConfig() ?: FirebaseOptions.fromResource(appContext)
                    ?.takeIf { !it.projectId.isNullOrBlank() && !it.gcmSenderId.isNullOrBlank() }
                    ?.let { opts ->
                        FirebaseClientConfig(
                            projectId = opts.projectId.orEmpty(),
                            projectNumber = opts.gcmSenderId.orEmpty(),
                            applicationId = opts.applicationId,
                            apiKey = opts.apiKey,
                            packageName = appContext.packageName,
                            importedAtMillis = System.currentTimeMillis()
                        )
                    }
            }
            val serviceAccountConfig = withContext(Dispatchers.IO) {
                keyStore.loadServiceAccountConfig()
            }
            val devices = dao.getAllIncludingTombstones().filter {
                it.installationId != settings.installationId &&
                    (!it.isDeleted || it.isBanned || it.blockedAttemptCount > 0)
            }
            val history = historyDao.getAllOnce()
            val requestLogs = requestLogDao.getRecentOnce()

            val backup = TrovaliConfigBackup(
                localProfile = BackupLocalProfile(
                    installationId = settings.installationId,
                    deviceName = settings.deviceName,
                    qrSecret = settings.qrSecret,
                    selfMembershipMode = settings.selfMembershipMode,
                    localProfileVersion = settings.localProfileVersion
                ),
                firebaseConfig = firebaseConfig,
                serviceAccountConfig = serviceAccountConfig,
                preferences = BackupPreferences(
                    fastTimeoutSec = settings.fastTimeoutSec,
                    preciseTimeoutSec = settings.preciseTimeoutSec,
                    maxAccuracyMeters = settings.maxAccuracyMeters,
                    minSatellites = settings.minSatellites,
                    stage2GpsOnly = settings.stage2GpsOnly,
                    settingsUpdatedAtMillis = settings.settingsUpdatedAtMillis,
                    mapLayerMode = settings.mapLayerMode,
                    customUpdateRepo = settings.customUpdateRepo,
                    selectedDeviceId = settings.selectedDeviceId,
                    lastRequestLogViewedAtMillis = settings.lastRequestLogViewedAtMillis
                ),
                devices = devices,
                locationHistory = history,
                requestLogs = requestLogs
            )

            val ok = withContext(Dispatchers.IO) {
                runCatching {
                    val bytes = DeviceBackupManager.encodeEncryptedBackup(backup)
                    appContext.contentResolver.openOutputStream(uri)?.use { out ->
                        out.write(bytes)
                    } ?: error("Stream nullo")
                    true
                }.getOrDefault(false)
            }
            if (ok) {
                val activeDevicesCount = devices.count { !it.isDeleted && !it.isBanned }
                val credStatus = if (firebaseConfig != null && serviceAccountConfig != null) {
                    ", credenziali cloud incluse"
                } else {
                    ""
                }
                emitMessage("Configurazione esportata ($activeDevicesCount dispositivi$credStatus).")
            } else {
                emitMessage("Errore durante l'esportazione della configurazione.")
            }
        }
    }

    fun restoreConfigBackupFromUri(uri: Uri, onCompleted: () -> Unit = {}) {
        viewModelScope.launch {
            if (isCompletingWizardFlow.value) return@launch
            isCompletingWizardFlow.value = true
            try {
                val rawBytes = readBytesFromUri(uri)
                if (rawBytes == null || rawBytes.isEmpty()) {
                    emitMessage("Impossibile leggere il file di backup.")
                    return@launch
                }
                val parsed = withContext(Dispatchers.Default) {
                    DeviceBackupManager.decodeEncryptedBackup(rawBytes)
                }
                val backup = parsed.getOrElse { err ->
                    emitMessage(err.message ?: "File di backup non valido.")
                    return@launch
                }

                withContext(Dispatchers.IO) {
                    if (backup.firebaseConfig != null) {
                        keyStore.saveFirebaseConfig(backup.firebaseConfig)
                    } else {
                        keyStore.clearFirebaseConfig()
                    }
                    if (backup.serviceAccountConfig != null) {
                        keyStore.saveServiceAccountConfig(backup.serviceAccountConfig)
                    } else {
                        keyStore.clearServiceAccountConfig()
                    }
                }
                credentialsFlow.value = keyStore.loadSummary()
                previewedHistoryEntryFlow.value = null
                fcmErrorFlow.value = null

                prefsStore.restoreFromBackup(
                    profile = backup.localProfile,
                    preferences = backup.preferences
                )

                val validDevices = backup.devices.filter {
                    it.installationId != backup.localProfile.installationId
                }
                withContext(Dispatchers.IO) {
                    dao.deleteAll()
                    historyDao.deleteAll()
                    requestLogDao.clearAll()
                    if (validDevices.isNotEmpty()) {
                        dao.upsertAll(validDevices)
                    }
                    if (backup.locationHistory.isNotEmpty()) {
                        historyDao.insertAll(backup.locationHistory)
                    }
                    if (backup.requestLogs.isNotEmpty()) {
                        requestLogDao.insertAll(backup.requestLogs)
                    }
                }

                val restoredActiveDevices = validDevices.filter { !it.isDeleted && !it.isBanned }
                val reconciledMode = resolveEffectiveSelfMembershipMode(
                    currentMode = backup.localProfile.selfMembershipMode,
                    activeDevices = restoredActiveDevices
                )
                if (reconciledMode != backup.localProfile.selfMembershipMode) {
                    prefsStore.updateSelfMembershipMode(reconciledMode)
                }

                val activeCount = restoredActiveDevices.size
                val fbConfig = backup.firebaseConfig
                if (fbConfig != null) {
                    withContext(Dispatchers.IO) {
                        FirebaseBootstrap.reinitializeWithConfig(appContext, fbConfig)
                    }
                    val tokenResult = FirebaseBootstrap.refreshAndPersistToken(appContext)
                    if (tokenResult.isSuccess) {
                        if (backup.serviceAccountConfig != null && activeCount > 0) {
                            val summary = SyncEngine.propagateSelfProfileToPeers(appContext)
                            if (summary.succeededPeers > 0) {
                                prefsStore.setNeedsSyncRecovery(false)
                                emitMessage(
                                    "Configurazione ripristinata ($activeCount dispositivi). Nuovo token inviato a ${summary.succeededPeers} dispositivi."
                                )
                            } else {
                                prefsStore.setNeedsSyncRecovery(true)
                                emitMessage(
                                    "Configurazione ripristinata ($activeCount dispositivi). Nuovo token in attesa di invio ai contatti."
                                )
                            }
                        } else {
                            prefsStore.setNeedsSyncRecovery(false)
                            emitMessage(
                                if (activeCount > 0) {
                                    "Configurazione ripristinata ($activeCount dispositivi)."
                                } else {
                                    "Configurazione e credenziali ripristinate con successo."
                                }
                            )
                        }
                    } else {
                        prefsStore.setNeedsSyncRecovery(true)
                        val err = tokenResult.exceptionOrNull()?.message
                        fcmErrorFlow.value = err
                        emitMessage(
                            "Configurazione ripristinata ($activeCount dispositivi). Il token FCM verrà sincronizzato appena torna la rete."
                        )
                    }
                } else {
                    withContext(Dispatchers.IO) {
                        FirebaseBootstrap.clearRuntimeApps(appContext)
                    }
                    prefsStore.setNeedsSyncRecovery(false)
                    emitMessage(
                        "Configurazione ripristinata ($activeCount dispositivi). Importa i JSON cloud per attivare le notifiche."
                    )
                }
                onCompleted()
            } finally {
                isCompletingWizardFlow.value = false
            }
        }
    }

    private suspend fun readTextFromUri(uri: Uri): String? = withContext(Dispatchers.IO) {
        runCatching {
            appContext.contentResolver.openInputStream(uri)?.bufferedReader(Charsets.UTF_8)?.use {
                it.readText()
            }
        }.getOrNull()
    }

    private suspend fun readBytesFromUri(uri: Uri): ByteArray? = withContext(Dispatchers.IO) {
        runCatching {
            appContext.contentResolver.openInputStream(uri)?.use {
                it.readBytes()
            }
        }.getOrNull()
    }

    fun markRequestLogViewed() {
        viewModelScope.launch {
            val latestEntryTs = uiState.value.requestLogs.maxOfOrNull { it.requestedAtMillis } ?: 0L
            val targetTs = maxOf(System.currentTimeMillis(), latestEntryTs)
            prefsStore.markRequestLogViewed(targetTs)
        }
    }

    fun setDeviceNotifyOnRequest(deviceId: String, notify: Boolean) {
        viewModelScope.launch {
            dao.setNotifyOnRequest(deviceId, notify, System.currentTimeMillis())
        }
    }

    fun clearRequestLog() {
        viewModelScope.launch {
            requestLogDao.clearAll()
            prefsStore.markRequestLogViewed(System.currentTimeMillis())
        }
    }

    private fun emitMessage(message: String) {
        _events.tryEmit(message)
    }

    companion object {
        const val ONLINE_WATCH_TTL_SEC = 86_400L
        const val ONLINE_WATCH_DURATION_MS = 86_400_000L
        const val LIVE_TRACK_DURATION_SEC = 60
        const val LIVE_TRACK_INTERVAL_SEC = 12
        const val LIVE_TRACK_WATCHDOG_MS = 65_000L
    }
}

internal fun computePendingTimeoutMillis(fastTimeoutSec: Int): Long {
    val totalSec = (fastTimeoutSec + 15).coerceIn(25, 60)
    return totalSec * 1000L
}

internal fun computeStage2TimeoutMillis(preciseTimeoutSec: Int): Long {
    val totalSec = (preciseTimeoutSec + 15).coerceIn(25, 110)
    return totalSec * 1000L
}
