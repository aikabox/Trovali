package com.example.fcm

import android.Manifest
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.example.BuildConfig
import com.example.MainActivity
import com.example.TrovaliApplication
import com.example.data.local.KeystoreCipherStore
import com.example.data.local.LocalPreferencesDataStore
import com.example.data.local.TrovaliDatabase
import com.example.data.model.DeviceRole
import com.example.data.model.FamilyIntroducePayload
import com.example.data.model.FamilySnapshotPayload
import com.example.data.model.LocationProtocol
import com.example.data.model.LocationRequestLogEntity
import com.example.data.model.LocationRequestLogKind
import com.example.data.model.LocationRequestLogOutcome
import com.example.data.model.LocationRequestPayload
import com.example.data.model.LocationResponsePayload
import com.example.data.model.NetworkBanPayload
import com.example.data.model.PairRequestPayload
import com.example.data.model.PeerAppVersion
import com.example.data.model.QrPairLinkPayload
import com.example.data.model.RequestStatus
import com.example.data.model.SelfProfileUpdatePayload
import com.example.data.model.SyncSettingsPayload
import com.example.data.model.TrackStartPayload
import com.example.data.model.TrackStopPayload
import com.example.data.model.TrackStoppedPayload
import com.example.data.model.TrackUpdatePayload
import com.example.location.LiveTrackingCoordinator
import com.example.location.LocationResponderService
import com.example.nfc.NfcProvisioningSessionManager
import com.example.notifications.RequestLogNotifier
import com.example.permissions.PermissionChecker
import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage
import kotlinx.coroutines.runBlocking
import kotlin.math.roundToInt

class TrovaliMessagingService : FirebaseMessagingService() {

    override fun onNewToken(token: String) {
        super.onNewToken(token)
        runBlocking {
            val prefs = LocalPreferencesDataStore(applicationContext)
            val changed = prefs.updateFcmToken(token)
            val mode = prefs.getSnapshot().selfMembershipMode
            FirebaseBootstrap.syncTopicSubscription(applicationContext, mode)
            if (changed) {
                SyncEngine.propagateSelfProfileToPeers(applicationContext)
            }
        }
    }

    override fun onDeletedMessages() {
        super.onDeletedMessages()
        // Intentionally do not auto-request list sync from peers.
    }

    override fun onMessageReceived(remoteMessage: RemoteMessage) {
        super.onMessageReceived(remoteMessage)
        val data = remoteMessage.data
        if (data.isEmpty()) return

        inspectIncomingPeerVersion(data)

        when (data[LocationProtocol.KEY_TYPE]) {
            LocationProtocol.TYPE_REQUEST -> handleLocationRequest(data, isOnlineWatch = false)
            LocationProtocol.TYPE_ONLINE_WATCH -> handleLocationRequest(data, isOnlineWatch = true)
            LocationProtocol.TYPE_RESPONSE -> handleLocationResponse(data)
            LocationProtocol.TYPE_TRACK_START -> handleTrackStart(data)
            LocationProtocol.TYPE_TRACK_UPDATE -> handleTrackUpdate(data)
            LocationProtocol.TYPE_TRACK_STOP -> handleTrackStop(data)
            LocationProtocol.TYPE_TRACK_STOPPED -> handleTrackStopped(data)

            LocationProtocol.TYPE_QR_PAIR_LINK -> runBlocking {
                QrPairLinkPayload.fromFcmDataMap(data)?.let { payload ->
                    when (val outcome = SyncEngine.applyIncomingQrPairLink(applicationContext, payload)) {
                        is QrPairLinkOutcome.Accepted -> {
                            if (outcome.isNewAssociation) {
                                val roleLabel = if (outcome.assignedRole == DeviceRole.FAMILY) {
                                    "membro Famiglia"
                                } else {
                                    "Ospite (1-a-1)"
                                }
                                showNetworkInfoNotification(
                                    deviceId = payload.originId,
                                    title = "Nuovo dispositivo associato",
                                    body = "${outcome.peerName} ti ha aggiunto come $roleLabel."
                                )
                            }
                        }
                        is QrPairLinkOutcome.RejectedInvalidSecret -> {
                            showIntrusionAlertNotification(
                                senderId = payload.originId,
                                senderName = payload.originName.ifBlank { "Dispositivo sconosciuto" },
                                senderToken = payload.originToken,
                                detail = "Tentativo di associazione con codice QR non valido."
                            )
                        }
                        QrPairLinkOutcome.RejectedBanned,
                        QrPairLinkOutcome.IgnoredDuplicateOrMismatch -> Unit
                    }
                }
            }

            LocationProtocol.TYPE_PAIR_REQUEST -> runBlocking {
                PairRequestPayload.fromFcmDataMap(data)?.let { payload ->
                    val nfcPending = if (payload.nfcToken.isNotBlank()) {
                        NfcProvisioningSessionManager.consumePendingPairing(
                            originId = payload.originId,
                            nfcToken = payload.nfcToken
                        )
                    } else {
                        null
                    }
                    if (nfcPending != null) {
                        val pairedName = SyncEngine.applyIncomingNfcAutoPairRequest(
                            context = applicationContext,
                            payload = payload,
                            assignedRole = nfcPending.assignedRole
                        )
                        if (!pairedName.isNullOrBlank()) {
                            val roleLabel = if (nfcPending.assignedRole == DeviceRole.FAMILY) {
                                "membro Famiglia"
                            } else {
                                "Ospite (1-a-1)"
                            }
                            showNetworkInfoNotification(
                                deviceId = payload.originId,
                                title = "Dispositivo configurato via NFC",
                                body = "$pairedName configurato e associato come $roleLabel."
                            )
                        }
                        return@let
                    }

                    val acceptedForPrompt = SyncEngine.applyIncomingPairRequest(applicationContext, payload)
                    if (acceptedForPrompt) {
                        showPairRequestNotification(payload)
                    } else {
                        val existing = TrovaliDatabase.getInstance(applicationContext)
                            .pairedDeviceDao()
                            .getById(payload.originId)
                        if (existing?.isBanned != true) {
                            showIntrusionAlertNotification(
                                senderId = payload.originId,
                                senderName = payload.originName.ifBlank { "Dispositivo sconosciuto" },
                                senderToken = payload.originToken,
                                detail = "Richiesta di associazione con QR non valido."
                            )
                        }
                    }
                }
            }

            LocationProtocol.TYPE_FAMILY_SNAPSHOT -> runBlocking {
                FamilySnapshotPayload.fromFcmDataMap(data)?.let { payload ->
                    SyncEngine.applyIncomingFamilySnapshot(applicationContext, payload)
                }
            }

            LocationProtocol.TYPE_FAMILY_INTRODUCE -> runBlocking {
                FamilyIntroducePayload.fromFcmDataMap(data)?.let { payload ->
                    val addedName = SyncEngine.applyIncomingFamilyIntroduce(applicationContext, payload)
                    if (!addedName.isNullOrBlank()) {
                        val viaName = payload.originName.ifBlank { "un membro Famiglia" }
                        showNetworkInfoNotification(
                            deviceId = payload.targetId,
                            title = "Nuovo membro Famiglia",
                            body = "$addedName aggiunto alla Famiglia tramite $viaName."
                        )
                    }
                }
            }

            LocationProtocol.TYPE_SELF_PROFILE_UPDATE -> runBlocking {
                SelfProfileUpdatePayload.fromFcmDataMap(data)?.let { payload ->
                    SyncEngine.applyIncomingSelfProfileUpdate(applicationContext, payload)
                }
            }

            LocationProtocol.TYPE_NETWORK_BAN_PEER -> runBlocking {
                NetworkBanPayload.fromFcmDataMap(data)?.let { payload ->
                    SyncEngine.applyIncomingNetworkBan(applicationContext, payload)
                }
            }

            LocationProtocol.TYPE_SYNC_SETTINGS -> runBlocking {
                SyncSettingsPayload.fromFcmDataMap(data)?.let { payload ->
                    val appliedInfo = SyncEngine.applyIncomingLocationSettings(applicationContext, payload)
                    if (appliedInfo != null) {
                        val p = appliedInfo.payload
                        val satLabel = if (p.minSatellites == 0) "disattivato" else "${p.minSatellites} sat."
                        showNetworkInfoNotification(
                            deviceId = appliedInfo.senderId,
                            title = "Parametri di localizzazione aggiornati",
                            body = "${appliedInfo.senderName} ha propagato i nuovi parametri (Fase 1: ${p.fastTimeoutSec}s, Fase 2: ${p.preciseTimeoutSec}s, <${p.maxAccuracyMeters}m, $satLabel).",
                            notificationIdBase = 5300
                        )
                    }
                }
            }

            // Legacy blind broadcasts / list-sync packets: treat strictly as zero-leak intrusion sensor
            LocationProtocol.TYPE_DEVICE_ANNOUNCE,
            LocationProtocol.TYPE_SYNC_UPSERT,
            LocationProtocol.TYPE_SYNC_DELETE,
            LocationProtocol.TYPE_SYNC_REQUEST,
            LocationProtocol.TYPE_SYNC_SNAPSHOT -> handleLegacyOrUnauthorizedBroadcast(data)
        }
    }

    private fun handleLocationRequest(data: Map<String, String>, isOnlineWatch: Boolean) {
        val request = LocationRequestPayload.fromFcmDataMap(data) ?: return
        val effectiveOnlineWatch = isOnlineWatch || request.onlineWatch
        if (effectiveOnlineWatch && request.expiresAtMillis != null &&
            System.currentTimeMillis() > request.expiresAtMillis
        ) {
            return
        }

        val logKind = if (effectiveOnlineWatch) {
            LocationRequestLogKind.ONLINE_WATCH
        } else {
            LocationRequestLogKind.SINGLE
        }
        val authResult = runBlocking {
            SyncEngine.authorizeLocationSender(applicationContext, request.requesterId)
        }
        when (authResult) {
            is SenderAuthResult.Authorized -> {
                val resolvedName = authResult.device.name
                    .ifBlank { request.requesterName }
                    .ifBlank { "Dispositivo" }
                runBlocking {
                    val recordedAt = recordIncomingLocationRequestLog(
                        requesterId = request.requesterId,
                        requesterName = resolvedName,
                        kind = logKind,
                        outcome = LocationRequestLogOutcome.AUTHORIZED
                    )
                    if (authResult.device.notifyOnRequest) {
                        RequestLogNotifier.showSilentRequestNotification(
                            context = applicationContext,
                            requesterId = request.requesterId,
                            requesterName = resolvedName,
                            kind = logKind,
                            requestedAtMillis = recordedAt
                        )
                    }
                    PermissionChecker.notifyIfMissingPermissions(applicationContext)
                }
            }
            SenderAuthResult.DeniedBanned -> {
                runBlocking {
                    recordIncomingLocationRequestLog(
                        requesterId = request.requesterId,
                        requesterName = request.requesterName.ifBlank { "Dispositivo bannato" },
                        kind = logKind,
                        outcome = LocationRequestLogOutcome.DENIED_BANNED
                    )
                    SyncEngine.recordBlockedIntrusionAttempt(
                        context = applicationContext,
                        senderId = request.requesterId,
                        senderName = request.requesterName,
                        senderToken = request.replyToToken
                    )
                }
                return
            }
            is SenderAuthResult.DeniedDisabledOrRemoved -> {
                val resolvedName = authResult.device.name
                    .ifBlank { request.requesterName }
                    .ifBlank { "Dispositivo" }
                runBlocking {
                    recordIncomingLocationRequestLog(
                        requesterId = request.requesterId,
                        requesterName = resolvedName,
                        kind = logKind,
                        outcome = if (authResult.wasDeleted) {
                            LocationRequestLogOutcome.DENIED_REMOVED
                        } else {
                            LocationRequestLogOutcome.DENIED_DISABLED
                        }
                    )
                    sendAccessDeniedLocationResponse(
                        requestId = request.requestId,
                        replyToToken = request.replyToToken
                    )
                    if (authResult.wasDeleted) {
                        val shouldNotify = SyncEngine.recordBlockedIntrusionAttempt(
                            context = applicationContext,
                            senderId = request.requesterId,
                            senderName = request.requesterName,
                            senderToken = request.replyToToken
                        )
                        if (shouldNotify) {
                            showIntrusionAlertNotification(
                                senderId = request.requesterId,
                                senderName = resolvedName,
                                senderToken = request.replyToToken,
                                detail = "Dispositivo rimosso ha provato a localizzarti (bloccato)."
                            )
                        }
                    }
                }
                return
            }
            is SenderAuthResult.DeniedUnknown -> {
                val resolvedName = request.requesterName.ifBlank { "Dispositivo sconosciuto" }
                runBlocking {
                    recordIncomingLocationRequestLog(
                        requesterId = request.requesterId,
                        requesterName = resolvedName,
                        kind = logKind,
                        outcome = LocationRequestLogOutcome.DENIED_UNKNOWN
                    )
                    sendAccessDeniedLocationResponse(
                        requestId = request.requestId,
                        replyToToken = request.replyToToken
                    )
                    val shouldNotify = SyncEngine.recordBlockedIntrusionAttempt(
                        context = applicationContext,
                        senderId = request.requesterId,
                        senderName = request.requesterName,
                        senderToken = request.replyToToken
                    )
                    if (shouldNotify) {
                        showIntrusionAlertNotification(
                            senderId = request.requesterId,
                            senderName = resolvedName,
                            senderToken = request.replyToToken,
                            detail = "Dispositivo non autorizzato ha chiesto la tua posizione (bloccato)."
                        )
                    }
                }
                return
            }
        }

        val resolvedRequesterName = authResult.device.name.ifBlank { request.requesterName }
        val intent = Intent(applicationContext, LocationResponderService::class.java).apply {
            action = LocationResponderService.ACTION_LOCATE
            putExtra(LocationResponderService.EXTRA_REQUEST_ID, request.requestId)
            putExtra(LocationResponderService.EXTRA_REPLY_TO_TOKEN, request.replyToToken)
            putExtra(LocationResponderService.EXTRA_REQUESTER_ID, request.requesterId)
            putExtra(LocationResponderService.EXTRA_REQUESTER_NAME, resolvedRequesterName)
            putExtra(LocationResponderService.EXTRA_ONLINE_WATCH, effectiveOnlineWatch)
            request.expiresAtMillis?.let {
                putExtra(LocationResponderService.EXTRA_EXPIRES_AT_MILLIS, it)
            }
            request.fastTimeoutSec?.let { putExtra(LocationResponderService.EXTRA_FAST_TIMEOUT_SEC, it) }
            request.preciseTimeoutSec?.let { putExtra(LocationResponderService.EXTRA_PRECISE_TIMEOUT_SEC, it) }
            request.maxAccuracyMeters?.let { putExtra(LocationResponderService.EXTRA_MAX_ACCURACY_METERS, it) }
            request.minSatellites?.let { putExtra(LocationResponderService.EXTRA_MIN_SATELLITES, it) }
            request.stage2GpsOnly?.let { putExtra(LocationResponderService.EXTRA_STAGE2_GPS_ONLY, it) }
        }
        runCatching {
            ContextCompat.startForegroundService(applicationContext, intent)
        }.onFailure { error ->
            runBlocking {
                sendErrorLocationResponse(
                    requestId = request.requestId,
                    replyToToken = request.replyToToken,
                    errorCode = "FGS_START_RESTRICTED",
                    errorMessage = "Impossibile avviare il servizio posizione da background (${error.javaClass.simpleName}). Verifica i permessi dell'app."
                )
            }
        }
    }

    private fun handleTrackStart(data: Map<String, String>) {
        val payload = TrackStartPayload.fromFcmDataMap(data) ?: return
        val authResult = runBlocking {
            SyncEngine.authorizeLocationSender(applicationContext, payload.requesterId)
        }
        when (authResult) {
            is SenderAuthResult.Authorized -> {
                val resolvedName = authResult.device.name
                    .ifBlank { payload.requesterName }
                    .ifBlank { "Dispositivo" }
                runBlocking {
                    val recordedAt = recordIncomingLocationRequestLog(
                        requesterId = payload.requesterId,
                        requesterName = resolvedName,
                        kind = LocationRequestLogKind.LIVE,
                        outcome = LocationRequestLogOutcome.AUTHORIZED
                    )
                    if (authResult.device.notifyOnRequest) {
                        RequestLogNotifier.showSilentRequestNotification(
                            context = applicationContext,
                            requesterId = payload.requesterId,
                            requesterName = resolvedName,
                            kind = LocationRequestLogKind.LIVE,
                            requestedAtMillis = recordedAt
                        )
                    }
                    PermissionChecker.notifyIfMissingPermissions(applicationContext)
                }
            }
            SenderAuthResult.DeniedBanned -> {
                runBlocking {
                    recordIncomingLocationRequestLog(
                        requesterId = payload.requesterId,
                        requesterName = payload.requesterName.ifBlank { "Dispositivo bannato" },
                        kind = LocationRequestLogKind.LIVE,
                        outcome = LocationRequestLogOutcome.DENIED_BANNED
                    )
                    SyncEngine.recordBlockedIntrusionAttempt(
                        context = applicationContext,
                        senderId = payload.requesterId,
                        senderName = payload.requesterName,
                        senderToken = payload.replyToToken
                    )
                }
                return
            }
            is SenderAuthResult.DeniedDisabledOrRemoved -> {
                val resolvedName = authResult.device.name
                    .ifBlank { payload.requesterName }
                    .ifBlank { "Dispositivo" }
                runBlocking {
                    recordIncomingLocationRequestLog(
                        requesterId = payload.requesterId,
                        requesterName = resolvedName,
                        kind = LocationRequestLogKind.LIVE,
                        outcome = if (authResult.wasDeleted) {
                            LocationRequestLogOutcome.DENIED_REMOVED
                        } else {
                            LocationRequestLogOutcome.DENIED_DISABLED
                        }
                    )
                    sendAccessDeniedTrackStopped(
                        sessionId = payload.sessionId,
                        replyToToken = payload.replyToToken
                    )
                    if (authResult.wasDeleted) {
                        val shouldNotify = SyncEngine.recordBlockedIntrusionAttempt(
                            context = applicationContext,
                            senderId = payload.requesterId,
                            senderName = payload.requesterName,
                            senderToken = payload.replyToToken
                        )
                        if (shouldNotify) {
                            showIntrusionAlertNotification(
                                senderId = payload.requesterId,
                                senderName = resolvedName,
                                senderToken = payload.replyToToken,
                                detail = "Dispositivo rimosso ha provato ad avviare Live (bloccato)."
                            )
                        }
                    }
                }
                return
            }
            is SenderAuthResult.DeniedUnknown -> {
                val resolvedName = payload.requesterName.ifBlank { "Dispositivo sconosciuto" }
                runBlocking {
                    recordIncomingLocationRequestLog(
                        requesterId = payload.requesterId,
                        requesterName = resolvedName,
                        kind = LocationRequestLogKind.LIVE,
                        outcome = LocationRequestLogOutcome.DENIED_UNKNOWN
                    )
                    sendAccessDeniedTrackStopped(
                        sessionId = payload.sessionId,
                        replyToToken = payload.replyToToken
                    )
                    val shouldNotify = SyncEngine.recordBlockedIntrusionAttempt(
                        context = applicationContext,
                        senderId = payload.requesterId,
                        senderName = payload.requesterName,
                        senderToken = payload.replyToToken
                    )
                    if (shouldNotify) {
                        showIntrusionAlertNotification(
                            senderId = payload.requesterId,
                            senderName = resolvedName,
                            senderToken = payload.replyToToken,
                            detail = "Dispositivo non autorizzato ha provato ad avviare Live (bloccato)."
                        )
                    }
                }
                return
            }
        }

        val resolvedRequesterName = authResult.device.name.ifBlank { payload.requesterName }
        val intent = Intent(applicationContext, LocationResponderService::class.java).apply {
            action = LocationResponderService.ACTION_START_TRACKING
            putExtra(LocationResponderService.EXTRA_REQUEST_ID, payload.sessionId)
            putExtra(LocationResponderService.EXTRA_REPLY_TO_TOKEN, payload.replyToToken)
            putExtra(LocationResponderService.EXTRA_REQUESTER_ID, payload.requesterId)
            putExtra(LocationResponderService.EXTRA_REQUESTER_NAME, resolvedRequesterName)
            putExtra(LocationResponderService.EXTRA_DURATION_SEC, payload.durationSec)
            putExtra(LocationResponderService.EXTRA_INTERVAL_SEC, payload.intervalSec)
        }
        runCatching {
            ContextCompat.startForegroundService(applicationContext, intent)
        }.onFailure {
            runBlocking {
                sendTrackStoppedResponse(
                    sessionId = payload.sessionId,
                    replyToToken = payload.replyToToken,
                    reason = "FGS_START_RESTRICTED"
                )
            }
        }
    }

    private suspend fun recordIncomingLocationRequestLog(
        requesterId: String,
        requesterName: String,
        kind: LocationRequestLogKind,
        outcome: LocationRequestLogOutcome
    ): Long {
        val db = TrovaliDatabase.getInstance(applicationContext)
        val savedName = if (requesterId.isNotBlank()) {
            db.pairedDeviceDao().getById(requesterId)?.name?.takeIf { it.isNotBlank() }
        } else {
            null
        }
        val displayName = (savedName ?: requesterName.trim()).ifBlank { "Dispositivo sconosciuto" }
        val recordedAt = System.currentTimeMillis()
        db.locationRequestLogDao().recordAndPrune(
            LocationRequestLogEntity(
                requesterId = requesterId.trim(),
                requesterName = displayName,
                requestKind = kind.storageValue,
                outcome = outcome.storageValue,
                requestedAtMillis = recordedAt
            )
        )
        return recordedAt
    }

    private fun handleTrackStop(data: Map<String, String>) {
        val payload = TrackStopPayload.fromFcmDataMap(data) ?: return
        if (!LocationResponderService.isTrackingSession(payload.sessionId)) return
        val authorized = runBlocking {
            if (payload.originId.isBlank()) return@runBlocking false
            SyncEngine.authorizeLocationSender(applicationContext, payload.originId) is SenderAuthResult.Authorized
        }
        if (!authorized) return
        val stopIntent = Intent(applicationContext, LocationResponderService::class.java).apply {
            action = LocationResponderService.ACTION_STOP_TRACKING
            putExtra(LocationResponderService.EXTRA_REQUEST_ID, payload.sessionId)
            putExtra(LocationResponderService.EXTRA_STOP_REASON, "REMOTE_STOP")
        }
        runCatching { applicationContext.startService(stopIntent) }
    }

    private fun handleTrackUpdate(data: Map<String, String>) {
        val payload = TrackUpdatePayload.fromFcmDataMap(data) ?: return
        val db = TrovaliDatabase.getInstance(applicationContext)
        val dao = db.pairedDeviceDao()
        val historyDao = db.locationHistoryDao()
        val now = System.currentTimeMillis()
        runBlocking {
            val existing = dao.getById(payload.responderId) ?: return@runBlocking
            if (existing.isDeleted || existing.isBanned) return@runBlocking
            if (!LiveTrackingCoordinator.isSessionActive(payload.sessionId)) return@runBlocking

            LiveTrackingCoordinator.appendPoint(payload)
            dao.applyLocationFix(
                id = existing.installationId,
                latitude = payload.latitude,
                longitude = payload.longitude,
                accuracyMeters = payload.accuracyMeters,
                satellitesUsed = payload.satellitesUsed,
                stage = LocationProtocol.STAGE_PRECISE,
                fixTimestampMillis = payload.fixTimestampMillis,
                status = RequestStatus.PRECISE_RECEIVED.name,
                stage2Running = false,
                responderToken = payload.responderToken,
                updatedAt = now
            )
            historyDao.recordFixAndPrune(
                deviceId = existing.installationId,
                requestId = payload.sessionId,
                latitude = payload.latitude,
                longitude = payload.longitude,
                accuracyMeters = payload.accuracyMeters,
                satellitesUsed = payload.satellitesUsed,
                stage = LocationProtocol.STAGE_PRECISE,
                fixTimestampMillis = payload.fixTimestampMillis,
                isLiveSession = true,
                updatedAtMillis = now
            )
        }
    }

    private fun handleTrackStopped(data: Map<String, String>) {
        val payload = TrackStoppedPayload.fromFcmDataMap(data) ?: return
        val existing = runBlocking {
            TrovaliDatabase.getInstance(applicationContext).pairedDeviceDao().getById(payload.responderId)
        } ?: return
        if (existing.isDeleted || existing.isBanned) return
        LiveTrackingCoordinator.markStopped(payload.sessionId, payload.reason)
    }

    private fun handleLocationResponse(data: Map<String, String>) {
        val payload = LocationResponsePayload.fromFcmDataMap(data) ?: return
        val db = TrovaliDatabase.getInstance(applicationContext)
        val dao = db.pairedDeviceDao()
        val historyDao = db.locationHistoryDao()
        val now = System.currentTimeMillis()

        runBlocking {
            val existing = dao.getById(payload.responderId) ?: return@runBlocking
            if (existing.isDeleted || existing.isBanned) return@runBlocking
            if (payload.requestId.isNotBlank() &&
                !existing.activeRequestId.isNullOrBlank() &&
                existing.activeRequestId != payload.requestId
            ) {
                return@runBlocking
            }

            val matchesOnlineWatch = existing.onlineWatchRequestId == payload.requestId &&
                existing.isOnlineWatchActive(now)
            val resolvedRequestId = payload.requestId.ifBlank {
                existing.activeRequestId?.takeIf { it.isNotBlank() } ?: "fix-$now"
            }

            when (payload.stage) {
                LocationProtocol.STAGE_FAST, LocationProtocol.STAGE_FAST_CACHED -> {
                    val lat = payload.latitude ?: return@runBlocking
                    val lon = payload.longitude ?: return@runBlocking
                    val acc = payload.accuracyMeters ?: 0f
                    val ts = payload.fixTimestampMillis ?: now
                    dao.applyLocationFix(
                        id = existing.installationId,
                        latitude = lat,
                        longitude = lon,
                        accuracyMeters = acc,
                        satellitesUsed = payload.satellitesUsed,
                        stage = payload.stage,
                        fixTimestampMillis = ts,
                        status = RequestStatus.FAST_RECEIVED.name,
                        stage2Running = !payload.isFinal,
                        responderToken = payload.responderToken,
                        updatedAt = now
                    )
                    historyDao.recordFixAndPrune(
                        deviceId = existing.installationId,
                        requestId = resolvedRequestId,
                        latitude = lat,
                        longitude = lon,
                        accuracyMeters = acc,
                        satellitesUsed = payload.satellitesUsed,
                        stage = payload.stage,
                        fixTimestampMillis = ts,
                        isLiveSession = false,
                        updatedAtMillis = now
                    )
                    if (matchesOnlineWatch) {
                        showOnlineReturnNotification(existing.installationId, existing.name, acc)
                    }
                }

                LocationProtocol.STAGE_PRECISE, LocationProtocol.STAGE_PRECISE_TIMEOUT -> {
                    val lat = payload.latitude ?: return@runBlocking
                    val lon = payload.longitude ?: return@runBlocking
                    val acc = payload.accuracyMeters ?: 0f
                    val ts = payload.fixTimestampMillis ?: now
                    dao.applyLocationFix(
                        id = existing.installationId,
                        latitude = lat,
                        longitude = lon,
                        accuracyMeters = acc,
                        satellitesUsed = payload.satellitesUsed,
                        stage = payload.stage,
                        fixTimestampMillis = ts,
                        status = RequestStatus.PRECISE_RECEIVED.name,
                        stage2Running = false,
                        responderToken = payload.responderToken,
                        updatedAt = now
                    )
                    historyDao.recordFixAndPrune(
                        deviceId = existing.installationId,
                        requestId = resolvedRequestId,
                        latitude = lat,
                        longitude = lon,
                        accuracyMeters = acc,
                        satellitesUsed = payload.satellitesUsed,
                        stage = payload.stage,
                        fixTimestampMillis = ts,
                        isLiveSession = false,
                        updatedAtMillis = now
                    )
                    if (matchesOnlineWatch) {
                        showOnlineReturnNotification(existing.installationId, existing.name, acc)
                    }
                }

                LocationProtocol.STAGE_FAST_TIMEOUT, LocationProtocol.STAGE_FAST_CACHED_TIMEOUT -> {
                    dao.finishStage2AsFastTimeout(
                        id = existing.installationId,
                        stage = payload.stage,
                        responderToken = payload.responderToken,
                        updatedAt = now
                    )
                    historyDao.updateStageIfPresent(
                        deviceId = existing.installationId,
                        requestId = resolvedRequestId,
                        stage = payload.stage,
                        updatedAtMillis = now
                    )
                }

                LocationProtocol.STAGE_SKIPPED -> {
                    dao.finishStage2WithoutOverwrite(
                        id = existing.installationId,
                        responderToken = payload.responderToken,
                        updatedAt = now
                    )
                }

                LocationProtocol.STAGE_ERROR -> {
                    if (matchesOnlineWatch) {
                        dao.clearOnlineWatch(existing.installationId)
                    }
                    val msg = if (payload.errorCode == LocationProtocol.ERROR_CODE_ACCESS_DENIED) {
                        payload.errorMessage?.takeIf { it.isNotBlank() }
                            ?: "Accesso negato: ${existing.name} non consente la localizzazione da questo telefono."
                    } else {
                        payload.errorMessage?.takeIf { it.isNotBlank() }
                            ?: "Errore durante l'acquisizione della posizione."
                    }
                    dao.markError(
                        id = existing.installationId,
                        errorMessage = msg,
                        updatedAt = now
                    )
                }
            }
        }
    }

    private fun handleLegacyOrUnauthorizedBroadcast(data: Map<String, String>) {
        val senderId = (data[LocationProtocol.KEY_ORIGIN_ID]
            ?: data[LocationProtocol.KEY_REQUESTER_ID]).orEmpty().trim()
        val senderName = (data[LocationProtocol.KEY_ORIGIN_NAME]
            ?: data[LocationProtocol.KEY_REQUESTER_NAME]).orEmpty().trim()
        val senderToken = (data[LocationProtocol.KEY_ORIGIN_TOKEN]
            ?: data[LocationProtocol.KEY_REPLY_TO_TOKEN]).orEmpty().trim()
        if (senderId.isBlank()) return

        runBlocking {
            val localSettings = LocalPreferencesDataStore(applicationContext).getSnapshot()
            if (senderId == localSettings.installationId) return@runBlocking
            // If sender is already an active non-banned peer, ignore legacy sync noise silently
            val existing = TrovaliDatabase.getInstance(applicationContext)
                .pairedDeviceDao()
                .getById(senderId)
            if (existing != null && !existing.isDeleted && !existing.isBanned) {
                return@runBlocking
            }
            val shouldNotify = SyncEngine.recordBlockedIntrusionAttempt(
                context = applicationContext,
                senderId = senderId,
                senderName = senderName,
                senderToken = senderToken
            )
            if (shouldNotify) {
                showIntrusionAlertNotification(
                    senderId = senderId,
                    senderName = senderName.ifBlank { "Dispositivo sconosciuto" },
                    senderToken = senderToken,
                    detail = "Rilevato messaggio non autorizzato (possibile nuovo dispositivo o intruso)."
                )
            }
        }
    }

    private suspend fun sendAccessDeniedLocationResponse(
        requestId: String,
        replyToToken: String
    ) {
        sendErrorLocationResponse(
            requestId = requestId,
            replyToToken = replyToToken,
            errorCode = LocationProtocol.ERROR_CODE_ACCESS_DENIED,
            errorMessage = "Accesso negato: questo dispositivo non consente la localizzazione."
        )
    }

    private suspend fun sendErrorLocationResponse(
        requestId: String,
        replyToToken: String,
        errorCode: String,
        errorMessage: String
    ) {
        if (requestId.isBlank() || replyToToken.isBlank()) return
        val settings = LocalPreferencesDataStore(applicationContext).getSnapshot()
        val serviceAccount = KeystoreCipherStore(applicationContext).loadServiceAccountConfig() ?: return
        val payload = LocationResponsePayload(
            requestId = requestId,
            responderId = settings.installationId,
            responderToken = settings.fcmToken,
            stage = LocationProtocol.STAGE_ERROR,
            isFinal = true,
            errorCode = errorCode,
            errorMessage = errorMessage
        )
        FcmV1Client.sendDataMessage(
            serviceAccount = serviceAccount,
            targetFcmToken = replyToToken,
            data = payload.toFcmDataMap(),
            ttlSeconds = 60L
        )
    }

    private suspend fun sendAccessDeniedTrackStopped(
        sessionId: String,
        replyToToken: String
    ) {
        sendTrackStoppedResponse(
            sessionId = sessionId,
            replyToToken = replyToToken,
            reason = LocationProtocol.ERROR_CODE_ACCESS_DENIED
        )
    }

    private suspend fun sendTrackStoppedResponse(
        sessionId: String,
        replyToToken: String,
        reason: String
    ) {
        if (sessionId.isBlank() || replyToToken.isBlank()) return
        val settings = LocalPreferencesDataStore(applicationContext).getSnapshot()
        val serviceAccount = KeystoreCipherStore(applicationContext).loadServiceAccountConfig() ?: return
        val payload = TrackStoppedPayload(
            sessionId = sessionId,
            responderId = settings.installationId,
            responderToken = settings.fcmToken,
            reason = reason
        )
        FcmV1Client.sendDataMessage(
            serviceAccount = serviceAccount,
            targetFcmToken = replyToToken,
            data = payload.toFcmDataMap(),
            ttlSeconds = 30L
        )
    }

    private fun showOnlineReturnNotification(
        deviceId: String,
        deviceName: String,
        accuracyMeters: Float
    ) {
        if (!hasNotificationPermission()) return
        val openIntent = Intent(applicationContext, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra(MainActivity.EXTRA_SELECT_DEVICE_ID, deviceId)
        }
        val pendingIntent = PendingIntent.getActivity(
            applicationContext,
            5500 + (deviceId.hashCode() and 0x0FFF),
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val accText = if (accuracyMeters > 0f) " • ±${accuracyMeters.roundToInt()} m" else ""
        val notification = NotificationCompat.Builder(
            applicationContext,
            TrovaliApplication.NETWORK_CHANNEL_ID
        )
            .setSmallIcon(android.R.drawable.ic_menu_mylocation)
            .setContentTitle("$deviceName è tornato online")
            .setContentText("Posizione aggiornata disponibile$accText. Tocca per vedere sulla mappa.")
            .setAutoCancel(true)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setContentIntent(pendingIntent)
            .build()

        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        runCatching { nm.notify(5500 + (deviceId.hashCode() and 0x0FFF), notification) }
    }

    private fun showNetworkInfoNotification(
        deviceId: String,
        title: String,
        body: String,
        notificationIdBase: Int = 5200
    ) {
        if (!hasNotificationPermission()) return
        val notificationId = notificationIdBase + (deviceId.hashCode() and 0x0FFF)
        val openIntent = Intent(applicationContext, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra(MainActivity.EXTRA_SELECT_DEVICE_ID, deviceId)
        }
        val pendingIntent = PendingIntent.getActivity(
            applicationContext,
            notificationId,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val notification = NotificationCompat.Builder(
            applicationContext,
            TrovaliApplication.NETWORK_CHANNEL_ID
        )
            .setSmallIcon(android.R.drawable.ic_menu_mylocation)
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setAutoCancel(true)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setContentIntent(pendingIntent)
            .build()

        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        runCatching { nm.notify(notificationId, notification) }
    }

    private fun showPairRequestNotification(payload: PairRequestPayload) {
        if (!hasNotificationPermission()) return
        val senderLabel = payload.originName.ifBlank { "Nuovo dispositivo" }
        val openIntent = Intent(applicationContext, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra(MainActivity.EXTRA_OPEN_PAIR_REQUEST, true)
        }
        val pendingIntent = PendingIntent.getActivity(
            applicationContext,
            5400 + (payload.originId.hashCode() and 0x0FFF),
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val body = "$senderLabel ha scansionato il tuo QR. Tocca per aggiungerlo come Famiglia o Ospite."
        val notification = NotificationCompat.Builder(
            applicationContext,
            TrovaliApplication.NETWORK_CHANNEL_ID
        )
            .setSmallIcon(android.R.drawable.ic_menu_mylocation)
            .setContentTitle("Richiesta di associazione Trovali")
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setAutoCancel(true)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setContentIntent(pendingIntent)
            .build()

        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        runCatching { nm.notify(5400 + (payload.originId.hashCode() and 0x0FFF), notification) }
    }

    private fun showIntrusionAlertNotification(
        senderId: String,
        senderName: String,
        senderToken: String,
        detail: String
    ) {
        if (!hasNotificationPermission()) return
        val notificationId = 5600 + (senderId.hashCode() and 0x0FFF)
        val openIntent = Intent(applicationContext, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra(MainActivity.EXTRA_OPEN_SECURITY_TAB, true)
        }
        val openPendingIntent = PendingIntent.getActivity(
            applicationContext,
            notificationId,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val banIntent = Intent(applicationContext, SecurityActionReceiver::class.java).apply {
            action = SecurityActionReceiver.ACTION_BAN_SENDER
            putExtra(SecurityActionReceiver.EXTRA_SENDER_ID, senderId)
            putExtra(SecurityActionReceiver.EXTRA_SENDER_NAME, senderName)
            putExtra(SecurityActionReceiver.EXTRA_SENDER_TOKEN, senderToken)
            putExtra(SecurityActionReceiver.EXTRA_NOTIFICATION_ID, notificationId)
        }
        val banPendingIntent = PendingIntent.getBroadcast(
            applicationContext,
            notificationId + 10_000,
            banIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val fullText = "$senderName ($senderId): $detail"
        val notification = NotificationCompat.Builder(
            applicationContext,
            TrovaliApplication.NETWORK_CHANNEL_ID
        )
            .setSmallIcon(android.R.drawable.ic_dialog_alert)
            .setContentTitle("Tentativo di accesso bloccato")
            .setContentText(fullText)
            .setStyle(NotificationCompat.BigTextStyle().bigText(fullText))
            .setAutoCancel(true)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setContentIntent(openPendingIntent)
            .addAction(0, "Espelli", banPendingIntent)
            .build()

        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        runCatching { nm.notify(notificationId, notification) }
    }

    private fun hasNotificationPermission(): Boolean {
        return Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            ContextCompat.checkSelfPermission(
                applicationContext,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
    }

    private fun inspectIncomingPeerVersion(data: Map<String, String>) {
        val peerVersion = PeerAppVersion.fromFcmDataMap(data) ?: return
        if (peerVersion.versionCode <= BuildConfig.VERSION_CODE) return

        runBlocking {
            val prefs = LocalPreferencesDataStore(applicationContext)
            val localId = prefs.getSnapshot().installationId
            val senderId = data[LocationProtocol.KEY_REQUESTER_ID]
                ?: data[LocationProtocol.KEY_ORIGIN_ID]
                ?: data[LocationProtocol.KEY_RESPONDER_ID]
                ?: ""
            if (senderId.isBlank() || senderId == localId) return@runBlocking

            // Only trust version advertisements from active non-banned peers
            val peer = TrovaliDatabase.getInstance(applicationContext)
                .pairedDeviceDao()
                .getById(senderId) ?: return@runBlocking
            if (peer.isDeleted || peer.isBanned) return@runBlocking

            val resolvedName = peer.name.ifBlank {
                (data[LocationProtocol.KEY_REQUESTER_NAME]
                    ?: data[LocationProtocol.KEY_ORIGIN_NAME]).orEmpty().trim()
            }.ifBlank { "Altro dispositivo Trovali" }

            val shouldNotify = prefs.recordRemoteAppVersion(
                installedVersionCode = BuildConfig.VERSION_CODE,
                remoteVersionCode = peerVersion.versionCode,
                remoteVersionName = peerVersion.versionName,
                sourceDeviceName = resolvedName
            )
            if (shouldNotify) {
                showUpdateAvailableNotification(
                    versionCode = peerVersion.versionCode,
                    versionName = peerVersion.versionName,
                    sourceDeviceName = resolvedName
                )
            }
        }
    }

    private fun showUpdateAvailableNotification(
        versionCode: Int,
        versionName: String,
        sourceDeviceName: String
    ) {
        if (!hasNotificationPermission()) return
        val openIntent = Intent(applicationContext, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra(MainActivity.EXTRA_SHOW_UPDATE_DETAILS, true)
        }
        val pendingIntent = PendingIntent.getActivity(
            applicationContext,
            5300,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val startUpdateIntent = Intent(applicationContext, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra(MainActivity.EXTRA_START_APP_UPDATE, true)
        }
        val startUpdatePendingIntent = PendingIntent.getActivity(
            applicationContext,
            5301,
            startUpdateIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val versionLabel = if (versionName.startsWith("build ")) versionName else "v$versionName"
        val notification = NotificationCompat.Builder(
            applicationContext,
            TrovaliApplication.UPDATE_CHANNEL_ID
        )
            .setSmallIcon(android.R.drawable.ic_menu_mylocation)
            .setContentTitle("Aggiornamento Trovali disponibile")
            .setContentText("$versionLabel rilevata da $sourceDeviceName (installata: v${BuildConfig.VERSION_NAME}).")
            .setAutoCancel(true)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setContentIntent(pendingIntent)
            .addAction(0, "Avvia aggiornamento", startUpdatePendingIntent)
            .build()

        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        runCatching { nm.notify(5300, notification) }
    }
}
