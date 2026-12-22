package com.example.fcm

import android.content.Context
import com.example.data.local.KeystoreCipherStore
import com.example.data.local.LocalPreferencesDataStore
import com.example.data.local.TrovaliDatabase
import com.example.data.model.AppliedSyncOpEntity
import com.example.data.model.DeviceRole
import com.example.data.model.FamilyIntroducePayload
import com.example.data.model.FamilySnapshotPayload
import com.example.data.model.NetworkBanPayload
import com.example.data.model.PairRequestPayload
import com.example.data.model.PairedDeviceEntity
import com.example.data.model.QrPairLinkPayload
import com.example.data.model.QrRegistrationPayload
import com.example.data.model.SelfMembershipMode
import com.example.data.model.SelfProfileUpdatePayload
import com.example.data.model.resolveEffectiveSelfMembershipMode
import com.example.data.model.ServiceAccountConfig
import com.example.data.model.SyncDeviceRecord
import com.example.data.model.SyncSettingsPayload
import com.example.data.model.SyncSnapshotChunker
import com.example.nfc.NfcProvisionedBundle
import com.example.nfc.NfcProvisioningSessionManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.UUID

data class SyncBroadcastSummary(
    val attemptedPeers: Int,
    val succeededPeers: Int,
    val failedPeers: Int,
    val snapshotSentToNewDevice: Boolean = false
)

data class AppliedLocationSettings(
    val senderId: String,
    val senderName: String,
    val payload: SyncSettingsPayload
)

sealed class SenderAuthResult {
    data class Authorized(val device: PairedDeviceEntity) : SenderAuthResult()
    data object DeniedBanned : SenderAuthResult()
    data class DeniedDisabledOrRemoved(
        val device: PairedDeviceEntity,
        val wasDeleted: Boolean
    ) : SenderAuthResult()
    data class DeniedUnknown(val senderId: String) : SenderAuthResult()
}

sealed class QrPairLinkOutcome {
    data class Accepted(
        val peerName: String,
        val assignedRole: DeviceRole,
        val isNewAssociation: Boolean
    ) : QrPairLinkOutcome()
    data object IgnoredDuplicateOrMismatch : QrPairLinkOutcome()
    data object RejectedBanned : QrPairLinkOutcome()
    data object RejectedInvalidSecret : QrPairLinkOutcome()
}

object SyncEngine {

    private const val SYNC_TTL_SECONDS = 2_419_200L // 28 days (FCM max)
    private const val OP_RETENTION_MS = 35L * 24L * 60L * 60L * 1000L

    suspend fun authorizeLocationSender(
        context: Context,
        senderId: String
    ): SenderAuthResult = withContext(Dispatchers.IO) {
        if (senderId.isBlank()) {
            return@withContext SenderAuthResult.DeniedUnknown("")
        }
        val existing = TrovaliDatabase.getInstance(context).pairedDeviceDao().getById(senderId)
            ?: return@withContext SenderAuthResult.DeniedUnknown(senderId)
        when {
            existing.isBanned -> SenderAuthResult.DeniedBanned
            existing.isDeleted ->
                SenderAuthResult.DeniedDisabledOrRemoved(existing, wasDeleted = true)
            else -> SenderAuthResult.Authorized(existing)
        }
    }

    /**
     * Records a blocked intrusion/unauthorized attempt in Room.
     * Returns true if the caller should display an alert notification (i.e. NOT already banned).
     */
    suspend fun recordBlockedIntrusionAttempt(
        context: Context,
        senderId: String,
        senderName: String,
        senderToken: String
    ): Boolean = withContext(Dispatchers.IO) {
        if (senderId.isBlank()) return@withContext false
        val localId = LocalPreferencesDataStore(context).getSnapshot().installationId
        if (senderId == localId) return@withContext false

        val dao = TrovaliDatabase.getInstance(context).pairedDeviceDao()
        val now = System.currentTimeMillis()
        val existing = dao.getById(senderId)
        val cleanName = senderName.trim()
        val cleanToken = senderToken.trim()

        if (existing == null) {
            dao.upsert(
                PairedDeviceEntity(
                    installationId = senderId,
                    name = cleanName.ifBlank { "Dispositivo sconosciuto" },
                    fcmToken = cleanToken,
                    role = DeviceRole.GUEST.storageValue,
                    allowLocateMe = false,
                    isBanned = false,
                    isDeleted = true,
                    lastBlockedAttemptAtMillis = now,
                    blockedAttemptCount = 1,
                    version = 1L,
                    updatedAtMillis = now
                )
            )
            return@withContext true
        }

        dao.recordBlockedAttempt(
            id = senderId,
            name = cleanName,
            token = cleanToken,
            nowMillis = now
        )
        !existing.isBanned
    }

    suspend fun pairDeviceFromQr(
        context: Context,
        targetDevice: PairedDeviceEntity,
        role: DeviceRole,
        targetQrSecret: String
    ): SyncBroadcastSummary = withContext(Dispatchers.IO) {
        val prefs = LocalPreferencesDataStore(context)
        var settings = prefs.getSnapshot()

        val effectiveRole = if (settings.selfMembershipMode == SelfMembershipMode.GUEST_ONLY) {
            DeviceRole.GUEST
        } else {
            role
        }

        // If this device was UNASSIGNED and initiates a pairing, assign its mode
        // from the chosen role instead of promoting Guest-only pairings to FAMILY.
        if (settings.selfMembershipMode == SelfMembershipMode.UNASSIGNED) {
            val initialMode = if (effectiveRole == DeviceRole.FAMILY) {
                SelfMembershipMode.FAMILY
            } else {
                SelfMembershipMode.GUEST_ONLY
            }
            prefs.updateSelfMembershipMode(initialMode)
            FirebaseBootstrap.syncTopicSubscription(context, initialMode)
            settings = prefs.getSnapshot()
        }

        val serviceAccount = KeystoreCipherStore(context).loadServiceAccountConfig()
            ?: return@withContext SyncBroadcastSummary(0, 0, 0)
        if (settings.installationId.isBlank() || settings.fcmToken.isBlank() || targetDevice.fcmToken.isBlank()) {
            return@withContext SyncBroadcastSummary(0, 0, 0)
        }

        val now = System.currentTimeMillis()
        var attempted = 0
        var succeeded = 0
        var failed = 0
        var snapshotSent = false

        // 1) Send direct QR_PAIR_LINK to targetDevice
        val linkPayload = QrPairLinkPayload(
            opId = UUID.randomUUID().toString(),
            originId = settings.installationId,
            originName = settings.deviceName.ifBlank { "Dispositivo Trovali" },
            originToken = settings.fcmToken,
            originVersion = settings.localProfileVersion,
            targetId = targetDevice.installationId,
            targetQrSecret = targetQrSecret,
            assignedRole = effectiveRole.storageValue,
            updatedAtMillis = now
        )
        attempted++
        val linkRes = FcmV1Client.sendDataMessage(
            serviceAccount = serviceAccount,
            targetFcmToken = targetDevice.fcmToken,
            data = linkPayload.toFcmDataMap(),
            ttlSeconds = SYNC_TTL_SECONDS
        )
        if (linkRes.isSuccess) succeeded++ else failed++

        // 2) Only if FAMILY, share Family snapshot (excluding Guests) & introduce to other Family peers
        if (effectiveRole == DeviceRole.FAMILY) {
            val db = TrovaliDatabase.getInstance(context)
            val dao = db.pairedDeviceDao()

            attempted++
            val snapOk = sendFamilySnapshotToToken(
                context = context,
                serviceAccount = serviceAccount,
                targetToken = targetDevice.fcmToken,
                targetQrSecret = targetQrSecret,
                excludeDeviceId = targetDevice.installationId
            )
            if (snapOk) {
                snapshotSent = true
                succeeded++
            } else {
                failed++
            }

            val familyPeers = dao.getActiveFamilyDevices().filter {
                it.installationId != targetDevice.installationId &&
                    it.installationId != settings.installationId &&
                    it.fcmToken.isNotBlank()
            }
            if (familyPeers.isNotEmpty()) {
                val introducePayload = FamilyIntroducePayload(
                    opId = UUID.randomUUID().toString(),
                    originId = settings.installationId,
                    originName = settings.deviceName.ifBlank { "Dispositivo Trovali" },
                    originToken = settings.fcmToken,
                    originVersion = settings.localProfileVersion,
                    targetId = targetDevice.installationId,
                    targetName = targetDevice.name,
                    targetToken = targetDevice.fcmToken,
                    targetVersion = targetDevice.version,
                    updatedAtMillis = now
                )
                familyPeers.forEach { peer ->
                    attempted++
                    val res = FcmV1Client.sendDataMessage(
                        serviceAccount = serviceAccount,
                        targetFcmToken = peer.fcmToken,
                        data = introducePayload.toFcmDataMap(),
                        ttlSeconds = SYNC_TTL_SECONDS
                    )
                    if (res.isSuccess) succeeded++ else failed++
                }
            }
        }

        if (succeeded > 0) {
            prefs.markSyncCompleted(now)
        }
        SyncBroadcastSummary(
            attemptedPeers = attempted,
            succeededPeers = succeeded,
            failedPeers = failed,
            snapshotSentToNewDevice = snapshotSent
        )
    }

    suspend fun sendReversePairRequest(
        context: Context,
        targetPayload: QrRegistrationPayload
    ): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val serviceAccount = KeystoreCipherStore(context).loadServiceAccountConfig()
                ?: error("Service Account non configurato.")
            val settings = LocalPreferencesDataStore(context).getSnapshot()
            require(settings.installationId.isNotBlank() && settings.fcmToken.isNotBlank()) {
                "Token FCM locale non disponibile."
            }
            val reqPayload = PairRequestPayload(
                opId = UUID.randomUUID().toString(),
                originId = settings.installationId,
                originName = settings.deviceName.ifBlank { "Dispositivo Trovali" },
                originToken = settings.fcmToken,
                originVersion = settings.localProfileVersion,
                originQrSecret = settings.qrSecret,
                targetId = targetPayload.installationId,
                targetQrSecret = targetPayload.qrSecret,
                updatedAtMillis = System.currentTimeMillis()
            )
            FcmV1Client.sendDataMessage(
                serviceAccount = serviceAccount,
                targetFcmToken = targetPayload.fcmToken,
                data = reqPayload.toFcmDataMap(),
                ttlSeconds = SYNC_TTL_SECONDS
            ).getOrThrow()
            Unit
        }
    }

    suspend fun applyIncomingQrPairLink(
        context: Context,
        payload: QrPairLinkPayload
    ): QrPairLinkOutcome = withContext(Dispatchers.IO) {
        val db = TrovaliDatabase.getInstance(context)
        val prefs = LocalPreferencesDataStore(context)
        val settings = prefs.getSnapshot()
        val localId = settings.installationId

        if (localId.isBlank() || payload.originId == localId || payload.targetId != localId) {
            return@withContext QrPairLinkOutcome.IgnoredDuplicateOrMismatch
        }
        if (!recordOpIfNew(db, payload.opId)) {
            return@withContext QrPairLinkOutcome.IgnoredDuplicateOrMismatch
        }

        // Verify QR secret if configured locally
        if (settings.qrSecret.isNotBlank() && payload.targetQrSecret != settings.qrSecret) {
            recordBlockedIntrusionAttempt(
                context = context,
                senderId = payload.originId,
                senderName = payload.originName,
                senderToken = payload.originToken
            )
            return@withContext QrPairLinkOutcome.RejectedInvalidSecret
        }

        val dao = db.pairedDeviceDao()
        val existing = dao.getById(payload.originId)
        if (existing?.isBanned == true) {
            recordBlockedIntrusionAttempt(
                context = context,
                senderId = payload.originId,
                senderName = payload.originName,
                senderToken = payload.originToken
            )
            return@withContext QrPairLinkOutcome.RejectedBanned
        }

        val assignedRole = DeviceRole.fromStorage(payload.assignedRole)
        val now = System.currentTimeMillis()
        val isNewOrReadded = existing == null || existing.isDeleted

        val nextEntity = if (existing == null || existing.isDeleted) {
            PairedDeviceEntity(
                installationId = payload.originId,
                name = payload.originName.ifBlank { existing?.name ?: "Dispositivo Trovali" },
                fcmToken = payload.originToken,
                role = assignedRole.storageValue,
                allowLocateMe = true,
                isBanned = false,
                isDeleted = false,
                blockedAttemptCount = 0,
                lastBlockedAttemptAtMillis = 0L,
                version = maxOf((existing?.version ?: 0L) + 1L, payload.originVersion),
                updatedAtMillis = now,
                lastSyncedAtMillis = now
            )
        } else {
            // Preserve local name & local allowLocateMe if already active
            existing.copy(
                fcmToken = payload.originToken,
                role = assignedRole.storageValue,
                version = maxOf(existing.version, payload.originVersion),
                updatedAtMillis = now,
                lastSyncedAtMillis = now
            )
        }
        dao.upsert(nextEntity)

        // Realign self membership mode from active paired devices so devices
        // paired exclusively as GUEST stay GUEST_ONLY (and FAMILY upgrades cleanly).
        val targetMode = resolveEffectiveSelfMembershipMode(
            currentMode = settings.selfMembershipMode,
            activeDevices = dao.getAllOnce()
        )
        if (targetMode != settings.selfMembershipMode) {
            prefs.updateSelfMembershipMode(targetMode)
            FirebaseBootstrap.syncTopicSubscription(context, targetMode)
        }

        prefs.setSetupWizardCompleted(true)
        prefs.markSyncCompleted(now)

        QrPairLinkOutcome.Accepted(
            peerName = nextEntity.name,
            assignedRole = assignedRole,
            isNewAssociation = isNewOrReadded
        )
    }

    /**
     * Handles an incoming reverse PAIR_REQUEST (e.g. a new device scanned our QR).
     * Returns true if valid and persisted for user decision; false if rejected/intrusion.
     */
    suspend fun applyIncomingPairRequest(
        context: Context,
        payload: PairRequestPayload
    ): Boolean = withContext(Dispatchers.IO) {
        val db = TrovaliDatabase.getInstance(context)
        val prefs = LocalPreferencesDataStore(context)
        val settings = prefs.getSnapshot()
        val localId = settings.installationId

        if (localId.isBlank() || payload.originId == localId || payload.targetId != localId) {
            return@withContext false
        }
        if (!recordOpIfNew(db, payload.opId)) {
            return@withContext false
        }

        if (settings.qrSecret.isNotBlank() && payload.targetQrSecret != settings.qrSecret) {
            recordBlockedIntrusionAttempt(
                context = context,
                senderId = payload.originId,
                senderName = payload.originName,
                senderToken = payload.originToken
            )
            return@withContext false
        }

        val existing = db.pairedDeviceDao().getById(payload.originId)
        if (existing?.isBanned == true) {
            recordBlockedIntrusionAttempt(
                context = context,
                senderId = payload.originId,
                senderName = payload.originName,
                senderToken = payload.originToken
            )
            return@withContext false
        }

        prefs.setPendingPairRequestJson(payload.toJson())
        true
    }

    suspend fun sendNfcAutoPairRequest(
        context: Context,
        bundle: NfcProvisionedBundle
    ): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val serviceAccount = KeystoreCipherStore(context).loadServiceAccountConfig()
                ?: error("Service Account non configurato.")
            val settings = LocalPreferencesDataStore(context).getSnapshot()
            require(settings.installationId.isNotBlank() && settings.fcmToken.isNotBlank()) {
                "Token FCM locale non disponibile."
            }
            val reqPayload = PairRequestPayload(
                opId = UUID.randomUUID().toString(),
                originId = settings.installationId,
                originName = settings.deviceName.ifBlank { "Dispositivo Trovali" },
                originToken = settings.fcmToken,
                originVersion = settings.localProfileVersion,
                originQrSecret = settings.qrSecret,
                targetId = bundle.senderId,
                targetQrSecret = bundle.senderQrSecret,
                updatedAtMillis = System.currentTimeMillis(),
                nfcToken = bundle.nfcProvisioningToken
            )
            FcmV1Client.sendDataMessage(
                serviceAccount = serviceAccount,
                targetFcmToken = bundle.senderToken,
                data = reqPayload.toFcmDataMap(),
                ttlSeconds = SYNC_TTL_SECONDS
            ).getOrThrow()
            Unit
        }
    }

    suspend fun applyIncomingNfcAutoPairRequest(
        context: Context,
        payload: PairRequestPayload,
        assignedRole: DeviceRole
    ): String? = withContext(Dispatchers.IO) {
        val db = TrovaliDatabase.getInstance(context)
        val prefs = LocalPreferencesDataStore(context)
        val settings = prefs.getSnapshot()
        val localId = settings.installationId

        if (localId.isBlank() || payload.originId == localId || payload.targetId != localId) {
            return@withContext null
        }
        if (!recordOpIfNew(db, payload.opId)) {
            return@withContext null
        }

        val dao = db.pairedDeviceDao()
        val existing = dao.getById(payload.originId)
        if (existing?.isBanned == true) {
            return@withContext null
        }

        val effectiveRole = if (settings.selfMembershipMode == SelfMembershipMode.GUEST_ONLY) {
            DeviceRole.GUEST
        } else {
            assignedRole
        }

        val now = System.currentTimeMillis()
        val resolvedName = payload.originName.ifBlank { existing?.name ?: "Dispositivo Trovali" }
        val entity = PairedDeviceEntity(
            installationId = payload.originId,
            name = resolvedName,
            fcmToken = payload.originToken,
            role = effectiveRole.storageValue,
            allowLocateMe = true,
            notifyOnRequest = existing?.takeIf { !it.isDeleted && !it.isBanned }?.notifyOnRequest ?: false,
            isBanned = false,
            isDeleted = false,
            blockedAttemptCount = 0,
            lastBlockedAttemptAtMillis = 0L,
            version = maxOf((existing?.version ?: 0L) + 1L, payload.originVersion),
            updatedAtMillis = now,
            lastSyncedAtMillis = now
        )
        dao.upsert(entity)
        prefs.updateSelectedDeviceId(entity.installationId)

        pairDeviceFromQr(
            context = context,
            targetDevice = entity,
            role = effectiveRole,
            targetQrSecret = payload.originQrSecret
        )
        NfcProvisioningSessionManager.markPaired(
            receiverId = entity.installationId,
            receiverName = entity.name,
            role = effectiveRole
        )
        entity.name
    }

    suspend fun applyIncomingFamilySnapshot(
        context: Context,
        payload: FamilySnapshotPayload
    ) = withContext(Dispatchers.IO) {
        val db = TrovaliDatabase.getInstance(context)
        if (!recordOpIfNew(db, payload.opId)) return@withContext

        val prefs = LocalPreferencesDataStore(context)
        val settings = prefs.getSnapshot()
        val localId = settings.installationId
        if (localId.isBlank() || payload.originId == localId) return@withContext

        val dao = db.pairedDeviceDao()
        val originExisting = dao.getById(payload.originId)
        if (originExisting?.isBanned == true) {
            recordBlockedIntrusionAttempt(
                context = context,
                senderId = payload.originId,
                senderName = payload.originName,
                senderToken = payload.originToken
            )
            return@withContext
        }

        val originIsActiveFamily = originExisting != null &&
            !originExisting.isDeleted &&
            !originExisting.isBanned &&
            originExisting.isFamily
        val hasValidSecret = settings.qrSecret.isNotBlank() && payload.targetQrSecret == settings.qrSecret

        if (!originIsActiveFamily && !hasValidSecret) {
            recordBlockedIntrusionAttempt(
                context = context,
                senderId = payload.originId,
                senderName = payload.originName,
                senderToken = payload.originToken
            )
            return@withContext
        }

        val now = System.currentTimeMillis()
        if (originExisting == null || originExisting.isDeleted) {
            if (payload.originToken.isNotBlank()) {
                dao.upsert(
                    PairedDeviceEntity(
                        installationId = payload.originId,
                        name = payload.originName.ifBlank { originExisting?.name ?: "Dispositivo Trovali" },
                        fcmToken = payload.originToken,
                        role = DeviceRole.FAMILY.storageValue,
                        allowLocateMe = true,
                        isBanned = false,
                        isDeleted = false,
                        version = maxOf((originExisting?.version ?: 0L) + 1L, payload.originVersion),
                        updatedAtMillis = now,
                        lastSyncedAtMillis = now
                    )
                )
            }
        }

        if (settings.selfMembershipMode != SelfMembershipMode.FAMILY) {
            prefs.updateSelfMembershipMode(SelfMembershipMode.FAMILY)
            FirebaseBootstrap.syncTopicSubscription(context, SelfMembershipMode.FAMILY)
        }

        for (record in payload.items) {
            if (record.installationId.isBlank() || record.installationId == localId) continue
            val existing = dao.getById(record.installationId)

            if (record.isBanned) {
                if (existing == null) {
                    dao.upsert(
                        PairedDeviceEntity(
                            installationId = record.installationId,
                            name = record.name.ifBlank { "Dispositivo bloccato" },
                            fcmToken = record.fcmToken,
                            role = DeviceRole.GUEST.storageValue,
                            allowLocateMe = false,
                            isBanned = true,
                            isDeleted = true,
                            version = record.version,
                            updatedAtMillis = now,
                            lastSyncedAtMillis = now
                        )
                    )
                } else if (!existing.isBanned) {
                    dao.setBanned(record.installationId, banned = true, updatedAt = now)
                }
                continue
            }

            // Guests and non-banned deletions are NEVER propagated via family snapshot
            if (record.isDeleted || DeviceRole.fromStorage(record.role) != DeviceRole.FAMILY) {
                continue
            }
            if (record.fcmToken.isBlank() || record.name.isBlank()) continue
            if (existing?.isBanned == true) continue

            if (existing == null || existing.isDeleted) {
                dao.upsert(
                    PairedDeviceEntity(
                        installationId = record.installationId,
                        name = record.name,
                        fcmToken = record.fcmToken,
                        role = DeviceRole.FAMILY.storageValue,
                        allowLocateMe = true,
                        isBanned = false,
                        isDeleted = false,
                        blockedAttemptCount = 0,
                        lastBlockedAttemptAtMillis = 0L,
                        version = maxOf((existing?.version ?: 0L) + 1L, record.version),
                        updatedAtMillis = now,
                        lastSyncedAtMillis = now
                    )
                )
            } else if (record.version >= existing.version) {
                // Keep local allowLocateMe and local custom name intact
                dao.upsert(
                    existing.copy(
                        fcmToken = record.fcmToken,
                        role = DeviceRole.FAMILY.storageValue,
                        version = maxOf(existing.version, record.version),
                        updatedAtMillis = now,
                        lastSyncedAtMillis = now
                    )
                )
            }
        }
        prefs.markSyncCompleted(now)
    }

    /**
     * Accepts a new FAMILY peer introduced by an already-trusted active FAMILY peer.
     * Returns the newly added/updated device name if a new device was added, or null.
     */
    suspend fun applyIncomingFamilyIntroduce(
        context: Context,
        payload: FamilyIntroducePayload
    ): String? = withContext(Dispatchers.IO) {
        val db = TrovaliDatabase.getInstance(context)
        if (!recordOpIfNew(db, payload.opId)) return@withContext null

        val prefs = LocalPreferencesDataStore(context)
        val settings = prefs.getSnapshot()
        val localId = settings.installationId
        if (localId.isBlank() || payload.originId == localId || payload.targetId == localId) {
            return@withContext null
        }

        // Only FAMILY devices accept family introductions
        if (settings.selfMembershipMode == SelfMembershipMode.GUEST_ONLY) {
            return@withContext null
        }

        val dao = db.pairedDeviceDao()
        val originExisting = dao.getById(payload.originId)
        val originAuthorized = originExisting != null &&
            !originExisting.isDeleted &&
            !originExisting.isBanned &&
            originExisting.isFamily

        if (!originAuthorized) {
            recordBlockedIntrusionAttempt(
                context = context,
                senderId = payload.originId,
                senderName = payload.originName,
                senderToken = payload.originToken
            )
            return@withContext null
        }

        val now = System.currentTimeMillis()
        // Update origin token if changed
        if (payload.originToken.isNotBlank() && payload.originToken != originExisting!!.fcmToken) {
            dao.updateToken(payload.originId, payload.originToken, now)
        }

        val existingTarget = dao.getById(payload.targetId)
        if (existingTarget?.isBanned == true) {
            return@withContext null
        }

        val isNewOrReadded = existingTarget == null || existingTarget.isDeleted
        val entity = if (existingTarget == null || existingTarget.isDeleted) {
            PairedDeviceEntity(
                installationId = payload.targetId,
                name = payload.targetName,
                fcmToken = payload.targetToken,
                role = DeviceRole.FAMILY.storageValue,
                allowLocateMe = true,
                isBanned = false,
                isDeleted = false,
                blockedAttemptCount = 0,
                lastBlockedAttemptAtMillis = 0L,
                version = maxOf((existingTarget?.version ?: 0L) + 1L, payload.targetVersion),
                updatedAtMillis = now,
                lastSyncedAtMillis = now
            )
        } else {
            // Preserve existing allowLocateMe and local custom name
            existingTarget.copy(
                fcmToken = payload.targetToken,
                role = DeviceRole.FAMILY.storageValue,
                version = maxOf(existingTarget.version, payload.targetVersion),
                updatedAtMillis = now,
                lastSyncedAtMillis = now
            )
        }
        dao.upsert(entity)
        prefs.markSyncCompleted(now)

        if (isNewOrReadded) entity.name else null
    }

    /**
     * Point-to-point update of THIS device's own FCM token & display name to active approved peers.
     * Never propagates the device list.
     */
    suspend fun propagateSelfProfileToPeers(context: Context): SyncBroadcastSummary =
        withContext(Dispatchers.IO) {
            val serviceAccount = KeystoreCipherStore(context).loadServiceAccountConfig()
                ?: return@withContext SyncBroadcastSummary(0, 0, 0)
            val prefs = LocalPreferencesDataStore(context)
            val settings = prefs.getSnapshot()
            if (settings.installationId.isBlank() || settings.fcmToken.isBlank()) {
                return@withContext SyncBroadcastSummary(0, 0, 0)
            }

            val peers = TrovaliDatabase.getInstance(context).pairedDeviceDao().getAllOnce().filter {
                it.installationId != settings.installationId && it.fcmToken.isNotBlank()
            }
            if (peers.isEmpty()) {
                return@withContext SyncBroadcastSummary(0, 0, 0)
            }

            val now = System.currentTimeMillis()
            val payload = SelfProfileUpdatePayload(
                opId = UUID.randomUUID().toString(),
                originId = settings.installationId,
                originName = settings.deviceName.ifBlank { "Dispositivo Trovali" },
                originToken = settings.fcmToken,
                originVersion = settings.localProfileVersion,
                updatedAtMillis = now
            )

            var succeeded = 0
            var failed = 0
            peers.forEach { peer ->
                val res = FcmV1Client.sendDataMessage(
                    serviceAccount = serviceAccount,
                    targetFcmToken = peer.fcmToken,
                    data = payload.toFcmDataMap(),
                    ttlSeconds = SYNC_TTL_SECONDS
                )
                if (res.isSuccess) succeeded++ else failed++
            }
            if (succeeded > 0) {
                prefs.markSyncCompleted(now)
            }
            SyncBroadcastSummary(
                attemptedPeers = peers.size,
                succeededPeers = succeeded,
                failedPeers = failed
            )
        }

    /**
     * Applies an incoming SELF_PROFILE_UPDATE ONLY if the sender is already an active,
     * non-deleted, non-banned peer. Never adds new devices, un-deletes, or changes role/allowLocateMe.
     */
    suspend fun applyIncomingSelfProfileUpdate(
        context: Context,
        payload: SelfProfileUpdatePayload
    ) = withContext(Dispatchers.IO) {
        val db = TrovaliDatabase.getInstance(context)
        if (!recordOpIfNew(db, payload.opId)) return@withContext

        val prefs = LocalPreferencesDataStore(context)
        val localId = prefs.getSnapshot().installationId
        if (localId.isBlank() || payload.originId == localId) return@withContext

        val dao = db.pairedDeviceDao()
        val existing = dao.getById(payload.originId)
        if (existing == null || existing.isDeleted || existing.isBanned) {
            if (existing?.isBanned == true) {
                recordBlockedIntrusionAttempt(
                    context = context,
                    senderId = payload.originId,
                    senderName = payload.originName,
                    senderToken = payload.originToken
                )
            }
            return@withContext
        }

        val now = System.currentTimeMillis()
        dao.upsert(
            existing.copy(
                name = payload.originName.ifBlank { existing.name },
                fcmToken = payload.originToken.ifBlank { existing.fcmToken },
                version = maxOf(existing.version, payload.originVersion),
                updatedAtMillis = now,
                lastSyncedAtMillis = now
            )
        )
        prefs.markSyncCompleted(now)
    }

    suspend fun banDeviceAndPropagate(
        context: Context,
        targetId: String,
        targetName: String = "",
        targetToken: String = ""
    ): SyncBroadcastSummary = withContext(Dispatchers.IO) {
        if (targetId.isBlank()) return@withContext SyncBroadcastSummary(0, 0, 0)
        val prefs = LocalPreferencesDataStore(context)
        val settings = prefs.getSnapshot()
        if (targetId == settings.installationId) return@withContext SyncBroadcastSummary(0, 0, 0)

        val db = TrovaliDatabase.getInstance(context)
        val dao = db.pairedDeviceDao()
        val now = System.currentTimeMillis()
        val existing = dao.getById(targetId)
        val isPrivateActiveGuest = existing != null && !existing.isDeleted && existing.isGuest

        if (existing == null) {
            dao.upsert(
                PairedDeviceEntity(
                    installationId = targetId,
                    name = targetName.ifBlank { "Dispositivo bloccato" },
                    fcmToken = targetToken,
                    role = DeviceRole.GUEST.storageValue,
                    allowLocateMe = false,
                    isBanned = true,
                    isDeleted = true,
                    updatedAtMillis = now
                )
            )
        } else {
            dao.setBanned(targetId, banned = true, updatedAt = now)
        }
        db.locationHistoryDao().deleteForDevice(targetId)

        if (isPrivateActiveGuest || settings.selfMembershipMode != SelfMembershipMode.FAMILY) {
            return@withContext SyncBroadcastSummary(0, 0, 0)
        }

        val serviceAccount = KeystoreCipherStore(context).loadServiceAccountConfig()
            ?: return@withContext SyncBroadcastSummary(0, 0, 0)
        if (settings.fcmToken.isBlank()) return@withContext SyncBroadcastSummary(0, 0, 0)

        val familyPeers = dao.getActiveFamilyDevices().filter {
            it.installationId != settings.installationId &&
                it.installationId != targetId &&
                it.fcmToken.isNotBlank()
        }
        if (familyPeers.isEmpty()) return@withContext SyncBroadcastSummary(0, 0, 0)

        val payload = NetworkBanPayload(
            opId = UUID.randomUUID().toString(),
            originId = settings.installationId,
            originName = settings.deviceName.ifBlank { "Dispositivo Trovali" },
            originToken = settings.fcmToken,
            originVersion = settings.localProfileVersion,
            targetId = targetId,
            targetName = existing?.name ?: targetName,
            updatedAtMillis = now
        )

        var succeeded = 0
        var failed = 0
        familyPeers.forEach { peer ->
            val res = FcmV1Client.sendDataMessage(
                serviceAccount = serviceAccount,
                targetFcmToken = peer.fcmToken,
                data = payload.toFcmDataMap(),
                ttlSeconds = SYNC_TTL_SECONDS
            )
            if (res.isSuccess) succeeded++ else failed++
        }
        SyncBroadcastSummary(
            attemptedPeers = familyPeers.size,
            succeededPeers = succeeded,
            failedPeers = failed
        )
    }

    suspend fun applyIncomingNetworkBan(
        context: Context,
        payload: NetworkBanPayload
    ): Boolean = withContext(Dispatchers.IO) {
        val db = TrovaliDatabase.getInstance(context)
        if (!recordOpIfNew(db, payload.opId)) return@withContext false

        val prefs = LocalPreferencesDataStore(context)
        val settings = prefs.getSnapshot()
        val localId = settings.installationId
        if (localId.isBlank() || payload.originId == localId || payload.targetId == localId) {
            return@withContext false
        }
        if (settings.selfMembershipMode != SelfMembershipMode.FAMILY) return@withContext false

        val dao = db.pairedDeviceDao()
        val originExisting = dao.getById(payload.originId)
        val originAuthorized = originExisting != null &&
            !originExisting.isDeleted &&
            !originExisting.isBanned &&
            originExisting.isFamily
        if (!originAuthorized) {
            recordBlockedIntrusionAttempt(
                context = context,
                senderId = payload.originId,
                senderName = payload.originName,
                senderToken = payload.originToken
            )
            return@withContext false
        }

        val now = System.currentTimeMillis()
        val existingTarget = dao.getById(payload.targetId)
        if (existingTarget == null) {
            dao.upsert(
                PairedDeviceEntity(
                    installationId = payload.targetId,
                    name = payload.targetName.ifBlank { "Dispositivo bloccato" },
                    fcmToken = "",
                    role = DeviceRole.GUEST.storageValue,
                    allowLocateMe = false,
                    isBanned = true,
                    isDeleted = true,
                    updatedAtMillis = now
                )
            )
        } else {
            dao.setBanned(payload.targetId, banned = true, updatedAt = now)
        }
        db.locationHistoryDao().deleteForDevice(payload.targetId)
        true
    }

    suspend fun propagateLocationSettingsToPeers(context: Context): SyncBroadcastSummary =
        withContext(Dispatchers.IO) {
            val serviceAccount = KeystoreCipherStore(context).loadServiceAccountConfig()
                ?: return@withContext SyncBroadcastSummary(0, 0, 0)
            val prefs = LocalPreferencesDataStore(context)
            val settings = prefs.getSnapshot()
            if (settings.installationId.isBlank() ||
                settings.fcmToken.isBlank() ||
                settings.selfMembershipMode == SelfMembershipMode.GUEST_ONLY
            ) {
                return@withContext SyncBroadcastSummary(0, 0, 0)
            }

            val peers = TrovaliDatabase.getInstance(context).pairedDeviceDao().getActiveFamilyDevices().filter {
                it.installationId != settings.installationId && it.fcmToken.isNotBlank()
            }
            if (peers.isEmpty()) {
                return@withContext SyncBroadcastSummary(0, 0, 0)
            }

            val now = System.currentTimeMillis()
            val effectiveUpdatedAt = maxOf(now, settings.settingsUpdatedAtMillis)
            val payload = com.example.data.model.SyncSettingsPayload(
                opId = UUID.randomUUID().toString(),
                originId = settings.installationId,
                originName = settings.deviceName,
                originToken = settings.fcmToken,
                originVersion = settings.localProfileVersion,
                fastTimeoutSec = settings.fastTimeoutSec,
                preciseTimeoutSec = settings.preciseTimeoutSec,
                maxAccuracyMeters = settings.maxAccuracyMeters,
                minSatellites = settings.minSatellites,
                stage2GpsOnly = settings.stage2GpsOnly,
                updatedAtMillis = effectiveUpdatedAt
            )

            var succeeded = 0
            var failed = 0
            peers.forEach { peer ->
                val res = FcmV1Client.sendDataMessage(
                    serviceAccount = serviceAccount,
                    targetFcmToken = peer.fcmToken,
                    data = payload.toFcmDataMap(),
                    ttlSeconds = SYNC_TTL_SECONDS
                )
                if (res.isSuccess) succeeded++ else failed++
            }
            if (succeeded > 0) {
                prefs.markSyncCompleted(now)
            }
            SyncBroadcastSummary(
                attemptedPeers = peers.size,
                succeededPeers = succeeded,
                failedPeers = failed
            )
        }

    suspend fun applyIncomingLocationSettings(
        context: Context,
        payload: com.example.data.model.SyncSettingsPayload
    ): AppliedLocationSettings? = withContext(Dispatchers.IO) {
        val db = TrovaliDatabase.getInstance(context)
        if (!recordOpIfNew(db, payload.opId)) return@withContext null

        val prefs = LocalPreferencesDataStore(context)
        val settings = prefs.getSnapshot()
        val localId = settings.installationId
        if (payload.originId.isBlank() || payload.originId == localId) return@withContext null
        if (settings.selfMembershipMode == SelfMembershipMode.GUEST_ONLY) return@withContext null

        val dao = db.pairedDeviceDao()
        val originExisting = dao.getById(payload.originId)
        if (originExisting == null || originExisting.isDeleted || originExisting.isBanned) {
            recordBlockedIntrusionAttempt(
                context = context,
                senderId = payload.originId,
                senderName = payload.originName,
                senderToken = payload.originToken
            )
            return@withContext null
        }
        if (!originExisting.isFamily) {
            // Guests cannot overwrite local location parameters
            return@withContext null
        }

        val applied = prefs.applySyncedLocationSettings(
            fastTimeoutSec = payload.fastTimeoutSec,
            preciseTimeoutSec = payload.preciseTimeoutSec,
            maxAccuracyMeters = payload.maxAccuracyMeters,
            minSatellites = payload.minSatellites,
            stage2GpsOnly = payload.stage2GpsOnly,
            incomingUpdatedAtMillis = payload.updatedAtMillis
        )
        if (!applied) return@withContext null

        prefs.markSyncCompleted(System.currentTimeMillis())
        AppliedLocationSettings(
            senderId = originExisting.installationId,
            senderName = originExisting.name.ifBlank { payload.originName.ifBlank { "Dispositivo Famiglia" } },
            payload = payload
        )
    }

    private suspend fun sendFamilySnapshotToToken(
        context: Context,
        serviceAccount: ServiceAccountConfig,
        targetToken: String,
        targetQrSecret: String,
        excludeDeviceId: String
    ): Boolean {
        val settings = LocalPreferencesDataStore(context).getSnapshot()
        if (settings.fcmToken.isBlank()) return false

        val dao = TrovaliDatabase.getInstance(context).pairedDeviceDao()
        val familyRecords = dao.getActiveFamilyDevices()
            .filter {
                it.installationId != settings.installationId &&
                    it.installationId != excludeDeviceId
            }
            .map { it.toSyncRecord() }
        val bannedRecords = dao.getAllBannedOnce()
            .filter {
                it.installationId != settings.installationId &&
                    it.installationId != excludeDeviceId
            }
            .map { it.toSyncRecord() }

        val records = familyRecords + bannedRecords
        val chunks = SyncSnapshotChunker.chunkRecords(records)
        val snapshotId = UUID.randomUUID().toString()
        var allOk = true

        chunks.forEachIndexed { index, chunkItems ->
            val chunkPayload = FamilySnapshotPayload(
                opId = UUID.randomUUID().toString(),
                snapshotId = snapshotId,
                chunkIndex = index,
                chunkTotal = chunks.size,
                originId = settings.installationId,
                originName = settings.deviceName,
                originToken = settings.fcmToken,
                originVersion = settings.localProfileVersion,
                targetQrSecret = targetQrSecret,
                items = chunkItems
            )
            val res = FcmV1Client.sendDataMessage(
                serviceAccount = serviceAccount,
                targetFcmToken = targetToken,
                data = chunkPayload.toFcmDataMap(),
                ttlSeconds = SYNC_TTL_SECONDS
            )
            if (res.isFailure) allOk = false
        }
        return allOk
    }

    private suspend fun recordOpIfNew(db: TrovaliDatabase, opId: String): Boolean {
        val opDao = db.appliedSyncOpDao()
        if (opDao.exists(opId)) return false
        val now = System.currentTimeMillis()
        opDao.insert(AppliedSyncOpEntity(opId = opId, appliedAtMillis = now))
        opDao.pruneOlderThan(now - OP_RETENTION_MS)
        return true
    }
}
