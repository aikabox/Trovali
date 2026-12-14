package com.example

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.BackupLocalProfile
import com.example.data.local.BackupPreferences
import com.example.data.local.DeviceBackupManager
import com.example.data.local.TrovaliConfigBackup
import com.example.data.local.TrovaliDatabase
import com.example.data.model.DeviceAnnouncePayload
import com.example.data.model.DeviceRole
import com.example.data.model.FamilySnapshotPayload
import com.example.data.model.FirebaseClientConfig
import com.example.data.model.LocalSettings
import com.example.data.model.LocationHistoryEntryEntity
import com.example.data.model.LocationProtocol
import com.example.data.model.LocationRequestLogEntity
import com.example.data.model.LocationRequestLogKind
import com.example.data.model.LocationRequestLogOutcome
import com.example.data.model.LocationRequestPayload
import com.example.data.model.LocationResponsePayload
import com.example.data.model.MapLayerMode
import com.example.data.model.PairRequestPayload
import com.example.data.model.PairedDeviceEntity
import com.example.data.model.PeerAppVersion
import com.example.data.model.QrRegistrationPayload
import com.example.data.model.RequestStatus
import com.example.data.model.SelfMembershipMode
import com.example.data.model.ServiceAccountConfig
import com.example.data.model.SyncDeletePayload
import com.example.data.model.SyncDeviceRecord
import com.example.data.model.SyncRequestPayload
import com.example.data.model.SyncSettingsPayload
import com.example.data.model.SyncSnapshotChunker
import com.example.data.model.SyncSnapshotPayload
import com.example.data.model.SyncUpsertPayload
import com.example.data.model.TrackStartPayload
import com.example.data.model.TrackStopPayload
import com.example.data.model.TrackStoppedPayload
import com.example.data.model.TrackUpdatePayload
import com.example.fcm.SyncEngine
import com.example.location.LiveTrackingCoordinator
import com.example.location.isLocationAgeFresh
import com.example.permissions.PermissionChecker
import com.example.permissions.RequiredPermissionType
import com.example.permissions.RequiredPermissionsStatus
import com.example.qr.QrCodeGenerator
import com.example.qr.QrYuvDecoder
import com.example.ui.components.TrovaliIcons
import com.example.ui.computePendingTimeoutMillis
import com.example.ui.computeStage2TimeoutMillis
import com.example.ui.formatElapsedOrDateTime
import com.example.update.AppUpdateManager
import com.example.update.normalizeGitHubRepoSlug
import com.example.update.parseGitHubReleaseJson
import java.nio.ByteBuffer
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class TrovaliProtocolTest {

    @Test
    fun qrPayloadRoundTripAndPrivateKeyRejection() {
        val original = QrRegistrationPayload(
            version = 2,
            installationId = "inst-123",
            name = "Pixel Casa",
            fcmToken = "fcm-tok-abc",
            qrSecret = "sec-xyz-123"
        )
        val json = original.toJson()
        val parsed = QrRegistrationPayload.fromJson(json).getOrThrow()
        assertEquals(original, parsed)

        val v1Raw = """{"v":1,"id":"inst-t1","name":"T1","token":"tok-1"}"""
        val parsedV1 = QrRegistrationPayload.fromJson(v1Raw).getOrThrow()
        assertEquals(1, parsedV1.version)
        assertEquals("", parsedV1.qrSecret)

        val malicious = """{"v":1,"id":"1","name":"X","token":"T","private_key":"secret"}"""
        assertTrue(QrRegistrationPayload.fromJson(malicious).isFailure)
    }

    @Test
    fun locationRequestAndResponseRoundTrip() {
        val req = LocationRequestPayload(
            requestId = "req-1",
            requesterId = "dev-a",
            requesterName = "Telefono A",
            replyToToken = "tok-a",
            sentAtMillis = 123456789L,
            fastTimeoutSec = 15,
            preciseTimeoutSec = 30,
            maxAccuracyMeters = 10,
            minSatellites = 8,
            stage2GpsOnly = true
        )
        val reqMap = req.toFcmDataMap()
        assertEquals(LocationProtocol.TYPE_REQUEST, reqMap[LocationProtocol.KEY_TYPE])
        assertEquals("req-1", reqMap[LocationProtocol.KEY_REQUEST_ID])
        val parsedReq = LocationRequestPayload.fromFcmDataMap(reqMap)
        assertEquals(req, parsedReq)

        val resp = LocationResponsePayload(
            requestId = "req-1",
            responderId = "dev-b",
            responderToken = "tok-b-new",
            stage = LocationProtocol.STAGE_PRECISE_TIMEOUT,
            isFinal = true,
            latitude = 45.4642,
            longitude = 9.1900,
            accuracyMeters = 22.0f,
            satellitesUsed = 22,
            fixTimestampMillis = 999999L
        )
        val parsed = LocationResponsePayload.fromFcmDataMap(resp.toFcmDataMap())
        assertNotNull(parsed)
        assertEquals(LocationProtocol.STAGE_PRECISE_TIMEOUT, parsed?.stage)
        assertEquals(45.4642, parsed?.latitude ?: 0.0, 0.0001)
        assertEquals(22, parsed?.satellitesUsed)
    }

    @Test
    fun syncSettingsPayloadRoundTrip() {
        val settingsSync = SyncSettingsPayload(
            opId = "op-settings-1",
            originId = "dev-a",
            originName = "Pixel A",
            originToken = "tok-a",
            originVersion = 3L,
            fastTimeoutSec = 15,
            preciseTimeoutSec = 40,
            maxAccuracyMeters = 10,
            minSatellites = 8,
            stage2GpsOnly = true,
            updatedAtMillis = 987654321L
        )
        val parsed = SyncSettingsPayload.fromFcmDataMap(settingsSync.toFcmDataMap())
        assertEquals(settingsSync, parsed)
    }

    @Test
    fun deviceBackupSerializeAndDeserialize() {
        val backup = TrovaliConfigBackup(
            exportedAtMillis = 1_765_000_000_000L,
            localProfile = BackupLocalProfile(
                installationId = "self-id-01",
                deviceName = "Pixel Casa",
                qrSecret = "qr-sec-99",
                selfMembershipMode = SelfMembershipMode.FAMILY,
                localProfileVersion = 4L
            ),
            firebaseConfig = FirebaseClientConfig(
                projectId = "trovali-proj",
                projectNumber = "987654321",
                applicationId = "1:987654321:android:abcd1234",
                apiKey = "AIzaTestKey123",
                packageName = "com.aistudio.trovali.fcm",
                importedAtMillis = 1_764_000_000_000L
            ),
            serviceAccountConfig = ServiceAccountConfig(
                projectId = "trovali-proj",
                clientEmail = "sa@trovali-proj.iam.gserviceaccount.com",
                privateKeyPem = "-----BEGIN PRIVATE KEY-----\nMIIB\n-----END PRIVATE KEY-----\n",
                tokenUri = "https://oauth2.googleapis.com/token",
                privateKeyId = "kid-1",
                importedAtMillis = 1_764_000_000_000L
            ),
            preferences = BackupPreferences(
                fastTimeoutSec = 12,
                preciseTimeoutSec = 35,
                maxAccuracyMeters = 20,
                minSatellites = 9,
                stage2GpsOnly = true,
                settingsUpdatedAtMillis = 1_764_500_000_000L,
                mapLayerMode = MapLayerMode.HYBRID,
                customUpdateRepo = "utente/Trovali-Download",
                selectedDeviceId = "id-1",
                lastRequestLogViewedAtMillis = 1_764_900_000_000L
            ),
            devices = listOf(
                PairedDeviceEntity(
                    installationId = "id-1",
                    name = "Auto",
                    fcmToken = "token-1",
                    role = DeviceRole.FAMILY.storageValue,
                    allowLocateMe = true,
                    lastLatitude = 45.4642,
                    lastLongitude = 9.1900,
                    lastAccuracyMeters = 8f,
                    lastSatellitesUsed = 12,
                    lastStage = LocationProtocol.STAGE_PRECISE,
                    lastFixTimestampMillis = 1_764_800_000_000L
                ),
                PairedDeviceEntity(
                    installationId = "id-2",
                    name = "Zaino",
                    fcmToken = "token-2",
                    role = DeviceRole.GUEST.storageValue,
                    allowLocateMe = false,
                    isBanned = true,
                    blockedAttemptCount = 3
                )
            ),
            locationHistory = listOf(
                LocationHistoryEntryEntity(
                    deviceId = "id-1",
                    requestId = "req-1",
                    latitude = 45.4642,
                    longitude = 9.1900,
                    accuracyMeters = 8f,
                    satellitesUsed = 12,
                    stage = LocationProtocol.STAGE_PRECISE,
                    fixTimestampMillis = 1_764_800_000_000L,
                    isLiveSession = false,
                    updatedAtMillis = 1_764_800_001_000L
                )
            ),
            requestLogs = listOf(
                LocationRequestLogEntity(
                    requesterId = "id-1",
                    requesterName = "Auto",
                    requestKind = LocationRequestLogKind.SINGLE.storageValue,
                    outcome = LocationRequestLogOutcome.AUTHORIZED.storageValue,
                    requestedAtMillis = 1_764_850_000_000L
                )
            )
        )

        val encryptedBytes = DeviceBackupManager.encodeEncryptedBackup(backup)
        assertTrue(encryptedBytes.size > 36)
        assertTrue(String(encryptedBytes.copyOfRange(0, 7), Charsets.US_ASCII) == "TRVBKP3")

        val restored = DeviceBackupManager.decodeEncryptedBackup(encryptedBytes).getOrThrow()
        assertEquals(backup.localProfile, restored.localProfile)
        assertEquals(backup.firebaseConfig, restored.firebaseConfig)
        assertEquals(backup.serviceAccountConfig, restored.serviceAccountConfig)
        assertEquals(backup.preferences, restored.preferences)
        assertEquals(2, restored.devices.size)
        assertEquals("Auto", restored.devices[0].name)
        assertEquals(45.4642, restored.devices[0].lastLatitude!!, 0.0001)
        assertEquals(DeviceRole.GUEST.storageValue, restored.devices[1].role)
        assertTrue(restored.devices[1].isBanned)
        assertFalse(restored.devices[1].allowLocateMe)
        assertEquals(1, restored.locationHistory.size)
        assertEquals("req-1", restored.locationHistory[0].requestId)
        assertEquals(1, restored.requestLogs.size)
        assertEquals(LocationRequestLogOutcome.AUTHORIZED.storageValue, restored.requestLogs[0].outcome)

        // Tampered payload must fail GCM authentication
        val tampered = encryptedBytes.copyOf()
        tampered[tampered.lastIndex] = (tampered.last().toInt() xor 0xFF).toByte()
        assertTrue(DeviceBackupManager.decodeEncryptedBackup(tampered).isFailure)
    }

    @Test
    fun pairRequestJsonAndFamilySnapshotRoundTrip() {
        val pairReq = PairRequestPayload(
            opId = "op-2",
            originId = "t4",
            originName = "T4",
            originToken = "tok-4",
            originVersion = 1L,
            originQrSecret = "sec-4",
            targetId = "t1",
            targetQrSecret = "sec-1",
            updatedAtMillis = 23456L
        )
        assertEquals(pairReq, PairRequestPayload.fromJson(pairReq.toJson()))

        val snap = FamilySnapshotPayload(
            opId = "op-3",
            snapshotId = "snap-1",
            chunkIndex = 0,
            chunkTotal = 1,
            originId = "t1",
            originName = "T1",
            originToken = "tok-1",
            originVersion = 3L,
            targetQrSecret = "sec-5",
            items = listOf(
                SyncDeviceRecord(
                    installationId = "t2",
                    name = "T2",
                    fcmToken = "tok-2",
                    version = 4L,
                    isDeleted = false,
                    updatedAtMillis = 3000L,
                    role = DeviceRole.FAMILY.storageValue,
                    isBanned = false
                ),
                SyncDeviceRecord(
                    installationId = "bad-1",
                    name = "Intruso",
                    fcmToken = "",
                    version = 1L,
                    isDeleted = true,
                    updatedAtMillis = 4000L,
                    role = DeviceRole.GUEST.storageValue,
                    isBanned = true
                )
            )
        )
        assertEquals(snap, FamilySnapshotPayload.fromFcmDataMap(snap.toFcmDataMap()))
    }

    @Test
    fun syncPayloadsAndSnapshotChunkingStayUnderFcmLimit() {
        val upsert = SyncUpsertPayload(
            opId = "op-1",
            originId = "dev-a",
            originName = "Pixel A",
            originToken = "tok-a",
            originVersion = 2L,
            targetId = "dev-b",
            targetName = "Pixel B",
            targetToken = "tok-b",
            targetVersion = 3L,
            updatedAtMillis = 5000L
        )
        val parsedUpsert = SyncUpsertPayload.fromFcmDataMap(upsert.toFcmDataMap())
        assertEquals(upsert, parsedUpsert)

        val delete = SyncDeletePayload(
            opId = "op-2",
            originId = "dev-a",
            originName = "Pixel A",
            originToken = "tok-a",
            originVersion = 2L,
            targetId = "dev-c",
            targetVersion = 4L,
            updatedAtMillis = 6000L
        )
        assertEquals(delete, SyncDeletePayload.fromFcmDataMap(delete.toFcmDataMap()))

        val request = SyncRequestPayload(
            opId = "op-3",
            requesterId = "dev-b",
            requesterName = "Pixel B",
            requesterToken = "tok-b",
            requesterVersion = 2L,
            sentAtMillis = 7000L
        )
        assertEquals(request, SyncRequestPayload.fromFcmDataMap(request.toFcmDataMap()))

        val manyRecords = (1..25).map { idx ->
            SyncDeviceRecord(
                installationId = "device-uuid-$idx-000000000000",
                name = "Telefono Numero $idx",
                fcmToken = "fcm_token_sample_${idx}_" + "x".repeat(130),
                version = idx.toLong(),
                isDeleted = idx % 7 == 0,
                updatedAtMillis = 1_700_000_000_000L + idx
            )
        }
        val chunks = SyncSnapshotChunker.chunkRecords(manyRecords)
        assertTrue(chunks.size > 1)
        chunks.forEachIndexed { index, chunk ->
            val snap = SyncSnapshotPayload(
                opId = "snap-op-$index",
                snapshotId = "snap-1",
                chunkIndex = index,
                chunkTotal = chunks.size,
                originId = "dev-a",
                originName = "Pixel A",
                originToken = "tok-a",
                originVersion = 2L,
                items = chunk
            )
            val dataMap = snap.toFcmDataMap()
            val itemsSize = dataMap[LocationProtocol.KEY_ITEMS]?.toByteArray(Charsets.UTF_8)?.size ?: 0
            assertTrue(itemsSize <= 2700)
            val parsedSnap = SyncSnapshotPayload.fromFcmDataMap(dataMap)
            assertEquals(chunk.size, parsedSnap?.items?.size)
        }
    }

    @Test
    fun pairedDeviceDaoRolesTombstonesBansAndIntrusionsWorkCorrectly() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, TrovaliDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        try {
            val dao = db.pairedDeviceDao()

            // Active Family & Guest devices
            dao.upsert(
                PairedDeviceEntity(
                    installationId = "dev-fam",
                    name = "Famiglia 2",
                    fcmToken = "tok-f2",
                    role = com.example.data.model.DeviceRole.FAMILY.storageValue,
                    allowLocateMe = true,
                    version = 1L,
                    updatedAtMillis = 1000L
                )
            )
            dao.upsert(
                PairedDeviceEntity(
                    installationId = "dev-guest",
                    name = "Ospite 4",
                    fcmToken = "tok-g4",
                    role = com.example.data.model.DeviceRole.GUEST.storageValue,
                    allowLocateMe = false,
                    version = 1L,
                    updatedAtMillis = 1500L
                )
            )
            assertEquals(2, dao.getAllOnce().size)
            assertEquals(1, dao.getActiveFamilyDevices().size)
            assertEquals("dev-fam", dao.getActiveFamilyDevices().first().installationId)

            // Deleting sets tombstone and clears allowLocateMe
            dao.markDeletedTombstone("dev-fam", newVersion = 2L, updatedAt = 2000L)
            assertEquals(1, dao.getAllOnce().size)
            val deletedFam = dao.getById("dev-fam")!!
            assertTrue(deletedFam.isDeleted)
            assertFalse(deletedFam.allowLocateMe)

            // Recording blocked intrusion attempts increments counter & keeps banned false
            dao.recordBlockedAttempt("dev-fam", "Famiglia 2", "tok-f2", nowMillis = 3000L)
            val attempted = dao.getById("dev-fam")!!
            assertEquals(1, attempted.blockedAttemptCount)
            assertFalse(attempted.isBanned)

            // Banning marks isBanned & isDeleted & disables allowLocateMe
            dao.setBanned("dev-guest", banned = true, updatedAt = 4000L)
            assertEquals(0, dao.getAllOnce().size)
            assertEquals(1, dao.getAllBannedOnce().size)
            val bannedGuest = dao.getById("dev-guest")!!
            assertTrue(bannedGuest.isBanned)
            assertTrue(bannedGuest.isDeleted)
            assertFalse(bannedGuest.allowLocateMe)
        } finally {
            db.close()
        }
    }

    @Test
    fun deviceAnnouncePayloadRoundTrip() {
        val announce = DeviceAnnouncePayload(
            opId = "op-announce-1",
            originId = "dev-new",
            originName = "Pixel Nuovo",
            originToken = "tok-new",
            originVersion = 1L,
            updatedAtMillis = 1_750_000_000_000L
        )
        val parsed = DeviceAnnouncePayload.fromFcmDataMap(announce.toFcmDataMap())
        assertEquals(announce, parsed)
    }

    @Test
    fun elapsedOrDateTimeFormatsCorrectly() {
        val base = 1_750_000_000_000L
        assertEquals("Adesso", formatElapsedOrDateTime(base - 20_000L, base))
        assertEquals("5 min fa", formatElapsedOrDateTime(base - 5 * 60_000L, base))
        assertEquals("1 ora fa", formatElapsedOrDateTime(base - 60 * 60_000L, base))
        assertEquals("3 ore fa", formatElapsedOrDateTime(base - 3 * 3_600_000L, base))
        assertEquals("1 giorno fa", formatElapsedOrDateTime(base - 24 * 3_600_000L, base))
        assertEquals("4 giorni fa", formatElapsedOrDateTime(base - 4 * 86_400_000L, base))
        val eightDaysAgo = base - 8 * 86_400_000L
        val formatted = formatElapsedOrDateTime(eightDaysAgo, base)
        assertTrue(formatted.contains("/") && formatted.contains(":"))
    }

    @Test
    fun peerAppVersionParsesAndValidatesCorrectly() {
        val valid = PeerAppVersion.fromFcmDataMap(
            mapOf(
                LocationProtocol.KEY_APP_VERSION_CODE to "7",
                LocationProtocol.KEY_APP_VERSION_NAME to "1.4.0"
            )
        )
        assertEquals(PeerAppVersion(versionCode = 7, versionName = "1.4.0"), valid)

        val blankNameFallback = PeerAppVersion.fromFcmDataMap(
            mapOf(
                LocationProtocol.KEY_APP_VERSION_CODE to "6",
                LocationProtocol.KEY_APP_VERSION_NAME to "   "
            )
        )
        assertEquals(PeerAppVersion(versionCode = 6, versionName = "build 6"), blankNameFallback)

        assertNull(PeerAppVersion.fromFcmDataMap(emptyMap()))
        assertNull(PeerAppVersion.fromFcmDataMap(mapOf(LocationProtocol.KEY_APP_VERSION_CODE to "0")))
        assertNull(PeerAppVersion.fromFcmDataMap(mapOf(LocationProtocol.KEY_APP_VERSION_CODE to "-2")))
        assertNull(PeerAppVersion.fromFcmDataMap(mapOf(LocationProtocol.KEY_APP_VERSION_CODE to "abc")))
    }

    @Test
    fun localSettingsDefaultsMatchRequestedProfile() {
        val defaults = LocalSettings()
        assertEquals(15, defaults.fastTimeoutSec)
        assertEquals(30, defaults.preciseTimeoutSec)
        assertEquals(15, defaults.maxAccuracyMeters)
        assertEquals(10, defaults.minSatellites)
        assertFalse(defaults.stage2GpsOnly)
    }

    @Test
    fun locationFreshnessAndCachedStageRoundTrip() {
        assertTrue(isLocationAgeFresh(elapsedAgeMs = 0L, wallAgeMs = null))
        assertTrue(isLocationAgeFresh(elapsedAgeMs = 120_000L, wallAgeMs = 999_999L))
        assertFalse(isLocationAgeFresh(elapsedAgeMs = 120_001L, wallAgeMs = 0L))
        assertFalse(isLocationAgeFresh(elapsedAgeMs = 3 * 3_600_000L, wallAgeMs = null))
        assertTrue(isLocationAgeFresh(elapsedAgeMs = null, wallAgeMs = 45_000L))
        assertFalse(isLocationAgeFresh(elapsedAgeMs = null, wallAgeMs = 180_000L))
        assertFalse(isLocationAgeFresh(elapsedAgeMs = null, wallAgeMs = null))

        val cachedResp = LocationResponsePayload(
            requestId = "req-stale",
            responderId = "dev-t2",
            responderToken = "tok-t2",
            stage = LocationProtocol.STAGE_FAST_CACHED,
            isFinal = false,
            latitude = 45.4,
            longitude = 9.1,
            accuracyMeters = 35f,
            fixTimestampMillis = 1_750_000_000_000L
        )
        val parsedCached = LocationResponsePayload.fromFcmDataMap(cachedResp.toFcmDataMap())
        assertEquals(LocationProtocol.STAGE_FAST_CACHED, parsedCached?.stage)

        val cachedTimeout = LocationResponsePayload(
            requestId = "req-stale",
            responderId = "dev-t2",
            responderToken = "tok-t2",
            stage = LocationProtocol.STAGE_FAST_CACHED_TIMEOUT,
            isFinal = true
        )
        val parsedTimeout = LocationResponsePayload.fromFcmDataMap(cachedTimeout.toFcmDataMap())
        assertEquals(LocationProtocol.STAGE_FAST_CACHED_TIMEOUT, parsedTimeout?.stage)
    }

    @Test
    fun normalizeGitHubRepoSlugHandlesUrlsAndRejectsInvalid() {
        assertEquals("mario/Trovali-Download", normalizeGitHubRepoSlug("mario/Trovali-Download"))
        assertEquals("mario/Trovali-Download", normalizeGitHubRepoSlug("https://github.com/mario/Trovali-Download"))
        assertEquals("mario/Trovali-Download", normalizeGitHubRepoSlug("https://github.com/mario/Trovali-Download.git"))
        assertEquals("mario/Trovali-Download", normalizeGitHubRepoSlug("https://github.com/mario/Trovali-Download/releases/latest"))
        assertNull(normalizeGitHubRepoSlug(""))
        assertNull(normalizeGitHubRepoSlug("solo-repo"))
        assertNull(normalizeGitHubRepoSlug("owner/repo/extra"))
        assertNull(normalizeGitHubRepoSlug("owner/bad repo"))
    }

    @Test
    fun parseGitHubReleaseJsonExtractsApkMetadataAndSha256() {
        val fakeSha = "a1b2c3d4e5f60718293a4b5c6d7e8f901234567890abcdef1234567890abcdef"
        val jsonFromDigest = """
            {
              "tag_name": "v1.4.0-b7",
              "name": "Trovali v1.4.0 (build 7)",
              "body": "Versione: `v1.4.0`\nversionCode: `7`\nSHA-256 APK: `$fakeSha`",
              "published_at": "2026-11-23T12:00:00Z",
              "html_url": "https://github.com/mario/Trovali-Download/releases/tag/v1.4.0-b7",
              "assets": [
                {
                  "name": "source.zip",
                  "size": 1000,
                  "browser_download_url": "https://example.com/source.zip"
                },
                {
                  "name": "Trovali-v1.4.0-b7.apk",
                  "size": 14500000,
                  "digest": "sha256:$fakeSha",
                  "browser_download_url": "https://github.com/mario/Trovali-Download/releases/download/v1.4.0-b7/Trovali-v1.4.0-b7.apk"
                }
              ]
            }
        """.trimIndent()

        val release = parseGitHubReleaseJson(jsonFromDigest).getOrThrow()
        assertEquals(7, release.versionCode)
        assertEquals("1.4.0", release.versionName)
        assertEquals("Trovali-v1.4.0-b7.apk", release.apkFileName)
        assertTrue(release.apkDownloadUrl.endsWith(".apk"))
        assertEquals(fakeSha, release.expectedSha256)

        // Fallback to SHA-256 from body when asset digest is absent
        val jsonFromBodySha = """
            {
              "tag_name": "v1.5.0-b8",
              "name": "Trovali v1.5.0 (build 8)",
              "body": "versionCode: `8`\nSHA-256 APK: `${fakeSha.uppercase()}`",
              "assets": [
                {
                  "name": "Trovali-v1.5.0-b8.apk",
                  "size": 15000000,
                  "browser_download_url": "https://example.com/Trovali-v1.5.0-b8.apk"
                }
              ]
            }
        """.trimIndent()
        val fromBody = parseGitHubReleaseJson(jsonFromBodySha).getOrThrow()
        assertEquals(8, fromBody.versionCode)
        assertEquals("1.5.0", fromBody.versionName)
        assertEquals(fakeSha, fromBody.expectedSha256)

        // Missing APK must fail
        val noApkJson = """
            {
              "tag_name": "v1.4.0-b7",
              "body": "versionCode: `7`\nSHA-256 APK: `$fakeSha`",
              "assets": [
                { "name": "Trovali.zip", "browser_download_url": "https://example.com/Trovali.zip" }
              ]
            }
        """.trimIndent()
        assertTrue(parseGitHubReleaseJson(noApkJson).isFailure)

        // Missing SHA-256 must fail
        val noShaJson = """
            {
              "tag_name": "v1.4.0-b7",
              "body": "versionCode: `7`",
              "assets": [
                { "name": "Trovali.apk", "browser_download_url": "https://example.com/Trovali.apk" }
              ]
            }
        """.trimIndent()
        assertTrue(parseGitHubReleaseJson(noShaJson).isFailure)
    }

    @Test
    fun defaultUpdateRepoMatchesConfiguredRepository() {
        assertEquals("aikabox/Trovali", BuildConfig.DEFAULT_UPDATE_REPO)
        assertEquals("aikabox/Trovali", AppUpdateManager.resolveEffectiveRepo(""))
    }

    @Test
    fun requiredPermissionsStatusTracksMissingInOrderAndDailyCooldown() {
        val allOk = RequiredPermissionsStatus(
            fineLocation = true,
            backgroundLocation = true,
            notifications = true,
            batteryUnrestricted = true,
            unusedAppRestrictionsDisabled = true
        )
        assertTrue(allOk.allGranted)
        assertEquals(5, allOk.grantedCount)
        assertEquals(5, allOk.totalCount)
        assertNull(allOk.nextMissing)
        assertFalse(
            PermissionChecker.shouldSendDailyPermissionAlert(
                status = allOk,
                lastAlertAtMillis = 0L,
                nowMillis = 1_750_000_000_000L
            )
        )

        val missingBgAndBattery = RequiredPermissionsStatus(
            fineLocation = true,
            backgroundLocation = false,
            notifications = true,
            batteryUnrestricted = false,
            unusedAppRestrictionsDisabled = false
        )
        assertFalse(missingBgAndBattery.allGranted)
        assertEquals(2, missingBgAndBattery.grantedCount)
        assertEquals(RequiredPermissionType.BACKGROUND_LOCATION, missingBgAndBattery.nextMissing)
        assertEquals(
            "Posizione in background, Batteria senza restrizioni, Nessuna pausa se inutilizzata",
            PermissionChecker.formatMissingPermissionsSummary(missingBgAndBattery)
        )

        val onlyUnusedMissing = allOk.copy(unusedAppRestrictionsDisabled = false)
        assertFalse(onlyUnusedMissing.allGranted)
        assertEquals(4, onlyUnusedMissing.grantedCount)
        assertEquals(RequiredPermissionType.UNUSED_APP_EXEMPT, onlyUnusedMissing.nextMissing)

        val now = 1_750_100_000_000L
        assertTrue(
            PermissionChecker.shouldSendDailyPermissionAlert(
                status = missingBgAndBattery,
                lastAlertAtMillis = 0L,
                nowMillis = now
            )
        )
        // Same day (12h later) must be suppressed
        assertFalse(
            PermissionChecker.shouldSendDailyPermissionAlert(
                status = missingBgAndBattery,
                lastAlertAtMillis = now - 12L * 3_600_000L,
                nowMillis = now
            )
        )
        // After 24h cooldown must allow again
        assertTrue(
            PermissionChecker.shouldSendDailyPermissionAlert(
                status = missingBgAndBattery,
                lastAlertAtMillis = now - PermissionChecker.DAILY_ALERT_COOLDOWN_MS,
                nowMillis = now
            )
        )

        // Cannot send notification if POST_NOTIFICATIONS is denied
        val noNotifs = missingBgAndBattery.copy(notifications = false)
        assertFalse(
            PermissionChecker.shouldSendDailyPermissionAlert(
                status = noNotifs,
                lastAlertAtMillis = 0L,
                nowMillis = now
            )
        )
    }

    @Test
    fun pendingAndStage2TimeoutsExpireStaleRequestsSafely() = runTest {
        assertEquals(30_000L, computePendingTimeoutMillis(15))
        assertEquals(25_000L, computePendingTimeoutMillis(5))
        assertEquals(45_000L, computeStage2TimeoutMillis(30))

        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, TrovaliDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        try {
            val dao = db.pairedDeviceDao()
            dao.upsert(
                PairedDeviceEntity(
                    installationId = "dev-t2",
                    name = "T2",
                    fcmToken = "tok-t2"
                )
            )

            // 1. Mark PENDING for req-1, then verify wrong requestId does NOT expire it
            dao.markPending("dev-t2", "req-1", updatedAt = 1_000L)
            val wrongIdCount = dao.markTimeoutIfPending(
                id = "dev-t2",
                requestId = "req-other",
                errorMessage = "Should not apply",
                updatedAt = 35_000L
            )
            assertEquals(0, wrongIdCount)
            assertEquals(RequestStatus.PENDING, dao.getById("dev-t2")?.statusEnum)
            assertTrue(dao.getById("dev-t2")?.isStage2Running == true)

            // 2. Matching requestId expires PENDING cleanly into ERROR
            val expiredCount = dao.markTimeoutIfPending(
                id = "dev-t2",
                requestId = "req-1",
                errorMessage = "Nessuna risposta da T2 entro 30s",
                updatedAt = 35_000L
            )
            assertEquals(1, expiredCount)
            val afterPendingTimeout = dao.getById("dev-t2")!!
            assertEquals(RequestStatus.ERROR, afterPendingTimeout.statusEnum)
            assertFalse(afterPendingTimeout.isStage2Running)
            assertEquals("Nessuna risposta da T2 entro 30s", afterPendingTimeout.lastErrorMessage)

            // 3. Stage 1 received (Stage 2 running), then Stage 2 times out locally without losing coords
            dao.markPending("dev-t2", "req-2", updatedAt = 40_000L)
            dao.applyLocationFix(
                id = "dev-t2",
                latitude = 45.4642,
                longitude = 9.1900,
                accuracyMeters = 30f,
                satellitesUsed = null,
                stage = LocationProtocol.STAGE_FAST,
                fixTimestampMillis = 41_000L,
                status = RequestStatus.FAST_RECEIVED.name,
                stage2Running = true,
                responderToken = "tok-t2",
                updatedAt = 42_000L
            )
            val stage2Expired = dao.finishStage2AsLocalTimeout(
                id = "dev-t2",
                requestId = "req-2",
                updatedAt = 90_000L
            )
            assertEquals(1, stage2Expired)
            val afterStage2Timeout = dao.getById("dev-t2")!!
            assertEquals(RequestStatus.FAST_RECEIVED, afterStage2Timeout.statusEnum)
            assertFalse(afterStage2Timeout.isStage2Running)
            assertEquals(LocationProtocol.STAGE_FAST_TIMEOUT, afterStage2Timeout.lastStage)
            assertEquals(45.4642, afterStage2Timeout.lastLatitude ?: 0.0, 0.0001)
        } finally {
            db.close()
        }
    }

    @Test
    fun zxingYuvDecoderReadsGeneratedQrWithRowStridePadding() {
        val payload = QrRegistrationPayload(
            version = 1,
            installationId = "inst-zxing-1",
            name = "Pixel Test",
            fcmToken = "fcm-token-sample-1234567890"
        )
        val bitmap = QrCodeGenerator.generateBitmap(payload.toJson(), sizePx = 360)
        assertNotNull(bitmap)
        val bmp = bitmap!!

        val frameWidth = 640
        val frameHeight = 480
        val rowStride = 704 // simulate padded YUV rowStride > width
        val offsetX = (frameWidth - bmp.width) / 2
        val offsetY = (frameHeight - bmp.height) / 2
        val yBytes = ByteArray(frameHeight * rowStride) { 240.toByte() }

        for (y in 0 until bmp.height) {
            for (x in 0 until bmp.width) {
                val pixel = bmp.getPixel(x, y)
                val r = (pixel shr 16) and 0xFF
                val luma = if (r < 128) 16 else 235
                yBytes[(offsetY + y) * rowStride + (offsetX + x)] = luma.toByte()
            }
        }

        val decoder = QrYuvDecoder()
        val decodedJson = decoder.decodeYuvPlane(
            yBuffer = ByteBuffer.wrap(yBytes),
            width = frameWidth,
            height = frameHeight,
            rowStride = rowStride,
            pixelStride = 1
        )
        assertNotNull(decodedJson)
        val parsed = QrRegistrationPayload.fromJson(decodedJson!!).getOrThrow()
        assertEquals(payload, parsed)
    }

    @Test
    fun trovaliIconsBuildWithoutError() {
        val vectors = listOf(
            TrovaliIcons.BatteryChargingFull,
            TrovaliIcons.ChevronRight,
            TrovaliIcons.CloudUpload,
            TrovaliIcons.ContentCopy,
            TrovaliIcons.Download,
            TrovaliIcons.ErrorOutline,
            TrovaliIcons.ExpandLess,
            TrovaliIcons.ExpandMore,
            TrovaliIcons.FlashOff,
            TrovaliIcons.FlashOn,
            TrovaliIcons.History,
            TrovaliIcons.Key,
            TrovaliIcons.LocationSearching,
            TrovaliIcons.MyLocation,
            TrovaliIcons.NotificationsActive,
            TrovaliIcons.OpenInNew,
            TrovaliIcons.PauseCircle,
            TrovaliIcons.PhoneAndroid,
            TrovaliIcons.QrCode2,
            TrovaliIcons.QrCodeScanner,
            TrovaliIcons.Remove,
            TrovaliIcons.Security,
            TrovaliIcons.Stop,
            TrovaliIcons.Sync,
            TrovaliIcons.SystemUpdate,
            TrovaliIcons.Timeline,
            TrovaliIcons.UploadFile,
            TrovaliIcons.WarningAmber
        )
        assertEquals(28, vectors.size)
        vectors.forEach { vector ->
            assertTrue(vector.defaultWidth.value > 0f)
        }
    }

    @Test
    fun onlineWatchProtocolAndDaoLifecycleWorkCorrectly() = runTest {
        val expiresAt = 1_800_000_000_000L
        val watchReq = LocationRequestPayload(
            requestId = "watch-1",
            requesterId = "dev-a",
            requesterName = "Telefono A",
            replyToToken = "tok-a",
            sentAtMillis = 1_799_913_600_000L,
            fastTimeoutSec = 15,
            preciseTimeoutSec = 30,
            maxAccuracyMeters = 15,
            minSatellites = 10,
            stage2GpsOnly = true,
            onlineWatch = true,
            expiresAtMillis = expiresAt
        )
        val reqMap = watchReq.toFcmDataMap(LocationProtocol.TYPE_ONLINE_WATCH)
        assertEquals(LocationProtocol.TYPE_ONLINE_WATCH, reqMap[LocationProtocol.KEY_TYPE])
        assertEquals(watchReq, LocationRequestPayload.fromFcmDataMap(reqMap))

        val watchResp = LocationResponsePayload(
            requestId = "watch-1",
            responderId = "dev-b",
            responderToken = "tok-b",
            stage = LocationProtocol.STAGE_FAST,
            isFinal = false,
            latitude = 45.4642,
            longitude = 9.1900,
            accuracyMeters = 18f,
            fixTimestampMillis = 1_799_920_000_000L,
            onlineWatch = true
        )
        val parsedResp = LocationResponsePayload.fromFcmDataMap(watchResp.toFcmDataMap())
        assertEquals(watchResp, parsedResp)

        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, TrovaliDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        try {
            val dao = db.pairedDeviceDao()
            dao.upsert(PairedDeviceEntity(installationId = "dev-b", name = "T2", fcmToken = "tok-b"))
            dao.setOnlineWatch("dev-b", "watch-1", expiresAtMillis = expiresAt, updatedAt = 1_799_913_600_000L)

            val watched = dao.getById("dev-b")!!
            assertEquals("watch-1", watched.onlineWatchRequestId)
            assertTrue(watched.isOnlineWatchActive(nowMillis = expiresAt - 10_000L))
            assertFalse(watched.isOnlineWatchActive(nowMillis = expiresAt))

            // When location fix arrives, online watch metadata is cleared so Stage 2 doesn't notify twice
            dao.applyLocationFix(
                id = "dev-b",
                latitude = 45.4642,
                longitude = 9.1900,
                accuracyMeters = 18f,
                satellitesUsed = null,
                stage = LocationProtocol.STAGE_FAST,
                fixTimestampMillis = 1_799_920_000_000L,
                status = RequestStatus.FAST_RECEIVED.name,
                stage2Running = true,
                responderToken = "tok-b",
                updatedAt = 1_799_920_000_000L
            )
            val afterFix = dao.getById("dev-b")!!
            assertNull(afterFix.onlineWatchRequestId)
            assertEquals(0L, afterFix.onlineWatchExpiresAtMillis)

            // Expired watches get pruned
            dao.setOnlineWatch("dev-b", "watch-old", expiresAtMillis = 1_000L, updatedAt = 500L)
            dao.clearExpiredOnlineWatches(nowMillis = 2_000L)
            assertNull(dao.getById("dev-b")?.onlineWatchRequestId)
        } finally {
            db.close()
        }
    }

    @Test
    fun liveTrackingPayloadsAndCoordinatorLifecycle() {
        LiveTrackingCoordinator.clearAllForTests()
        try {
            val start = TrackStartPayload(
                sessionId = "sess-1",
                requesterId = "dev-a",
                requesterName = "T1",
                replyToToken = "tok-a",
                sentAtMillis = 10_000L,
                durationSec = 60,
                intervalSec = 12
            )
            assertEquals(start, TrackStartPayload.fromFcmDataMap(start.toFcmDataMap()))

            val update1 = TrackUpdatePayload(
                sessionId = "sess-1",
                responderId = "dev-b",
                responderToken = "tok-b",
                latitude = 45.4642,
                longitude = 9.1900,
                accuracyMeters = 8.5f,
                satellitesUsed = 14,
                fixTimestampMillis = 20_000L,
                remainingSec = 48
            )
            assertEquals(update1, TrackUpdatePayload.fromFcmDataMap(update1.toFcmDataMap()))

            val stop = TrackStopPayload(sessionId = "sess-1", originId = "dev-a")
            assertEquals(stop, TrackStopPayload.fromFcmDataMap(stop.toFcmDataMap()))

            val stopped = TrackStoppedPayload(
                sessionId = "sess-1",
                responderId = "dev-b",
                responderToken = "tok-b",
                reason = "AUTO_STOP"
            )
            assertEquals(stopped, TrackStoppedPayload.fromFcmDataMap(stopped.toFcmDataMap()))

            LiveTrackingCoordinator.startSession(
                deviceId = "dev-b",
                sessionId = "sess-1",
                durationSec = 60,
                nowMillis = 10_000L
            )
            assertTrue(LiveTrackingCoordinator.isSessionActive("sess-1"))

            // Matching point appended, duplicate ignored, mismatched session ignored
            LiveTrackingCoordinator.appendPoint(update1)
            LiveTrackingCoordinator.appendPoint(update1)
            LiveTrackingCoordinator.appendPoint(update1.copy(sessionId = "other-sess", fixTimestampMillis = 21_000L))
            LiveTrackingCoordinator.appendPoint(
                update1.copy(latitude = 45.4650, longitude = 9.1910, fixTimestampMillis = 32_000L, remainingSec = 36)
            )
            val active = LiveTrackingCoordinator.state.value!!
            assertEquals(2, active.points.size)
            assertEquals(36, active.lastRemainingSec)

            // Remote stop ends session while keeping trail visible on the selected device
            LiveTrackingCoordinator.markStopped("sess-1", "AUTO_STOP")
            assertFalse(LiveTrackingCoordinator.isSessionActive("sess-1"))
            assertEquals(2, LiveTrackingCoordinator.state.value?.points?.size)

            // Selecting another device clears inactive trail
            LiveTrackingCoordinator.clearTrailIfInactiveForOtherDevice("dev-c")
            assertNull(LiveTrackingCoordinator.state.value)
        } finally {
            LiveTrackingCoordinator.clearAllForTests()
        }
    }

    @Test
    fun locationHistoryConsolidatesStagesAndLiveAndKeepsLastThree() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, TrovaliDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        try {
            val historyDao = db.locationHistoryDao()
            val dev = "dev-t2"

            // Request 1: Stage 1 followed by Stage 2 -> single entry replaced
            historyDao.recordFixAndPrune(
                deviceId = dev,
                requestId = "req-1",
                latitude = 45.10,
                longitude = 9.10,
                accuracyMeters = 30f,
                satellitesUsed = null,
                stage = LocationProtocol.STAGE_FAST,
                fixTimestampMillis = 1_000L,
                isLiveSession = false,
                updatedAtMillis = 1_000L
            )
            historyDao.recordFixAndPrune(
                deviceId = dev,
                requestId = "req-1",
                latitude = 45.11,
                longitude = 9.11,
                accuracyMeters = 6f,
                satellitesUsed = 14,
                stage = LocationProtocol.STAGE_PRECISE,
                fixTimestampMillis = 5_000L,
                isLiveSession = false,
                updatedAtMillis = 5_000L
            )

            // Request 2: Stage 1 + Stage 2 local timeout
            historyDao.recordFixAndPrune(
                deviceId = dev,
                requestId = "req-2",
                latitude = 45.20,
                longitude = 9.20,
                accuracyMeters = 40f,
                satellitesUsed = null,
                stage = LocationProtocol.STAGE_FAST_CACHED,
                fixTimestampMillis = 10_000L,
                isLiveSession = false,
                updatedAtMillis = 10_000L
            )
            historyDao.markStage2TimeoutForRequest(dev, "req-2", updatedAtMillis = 12_000L)

            // Request 3: Live session with 2 updates -> single consolidated Live entry
            historyDao.recordFixAndPrune(
                deviceId = dev,
                requestId = "live-1",
                latitude = 45.30,
                longitude = 9.30,
                accuracyMeters = 12f,
                satellitesUsed = 9,
                stage = LocationProtocol.STAGE_PRECISE,
                fixTimestampMillis = 20_000L,
                isLiveSession = true,
                updatedAtMillis = 20_000L
            )
            historyDao.recordFixAndPrune(
                deviceId = dev,
                requestId = "live-1",
                latitude = 45.31,
                longitude = 9.31,
                accuracyMeters = 8f,
                satellitesUsed = 12,
                stage = LocationProtocol.STAGE_PRECISE,
                fixTimestampMillis = 32_000L,
                isLiveSession = true,
                updatedAtMillis = 32_000L
            )

            // Request 4: Newer locate pushes Request 1 out (max 3 entries kept)
            historyDao.recordFixAndPrune(
                deviceId = dev,
                requestId = "req-4",
                latitude = 45.40,
                longitude = 9.40,
                accuracyMeters = 9f,
                satellitesUsed = 15,
                stage = LocationProtocol.STAGE_PRECISE,
                fixTimestampMillis = 40_000L,
                isLiveSession = false,
                updatedAtMillis = 40_000L
            )

            val recent = historyDao.getRecentForDeviceOnce(dev)
            assertEquals(3, recent.size)
            assertEquals("req-4", recent[0].requestId)
            assertFalse(recent[0].isLiveSession)

            assertEquals("live-1", recent[1].requestId)
            assertTrue(recent[1].isLiveSession)
            assertEquals(45.31, recent[1].latitude, 0.0001)

            assertEquals("req-2", recent[2].requestId)
            assertEquals(LocationProtocol.STAGE_FAST_CACHED_TIMEOUT, recent[2].stage)
        } finally {
            db.close()
        }
    }
}
