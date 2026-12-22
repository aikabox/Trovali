package com.example

import com.example.data.local.DeviceBackupManager
import com.example.data.model.DeviceRole
import com.example.data.model.FamilyIntroducePayload
import com.example.data.model.FirebaseClientConfig
import com.example.data.model.LocalSettings
import com.example.data.model.LocationProtocol
import com.example.data.model.LocationRequestLogEntity
import com.example.data.model.LocationRequestLogKind
import com.example.data.model.LocationRequestLogOutcome
import com.example.data.model.MapLayerMode
import com.example.data.model.NetworkBanPayload
import com.example.data.model.PairRequestPayload
import com.example.data.model.PairedDeviceEntity
import com.example.data.model.QrPairLinkPayload
import com.example.data.model.SelfMembershipMode
import com.example.data.model.SelfProfileUpdatePayload
import com.example.data.model.resolveEffectiveSelfMembershipMode
import com.example.data.model.ServiceAccountConfig
import com.example.data.model.TrackUpdatePayload
import com.example.ui.TrovaliUiState
import com.example.ui.formatRequestLogTime
import com.example.ui.groupRequestLogsByDate
import com.example.location.CandidateQuality
import com.example.location.LiveTrackingCoordinator
import com.example.location.isLocationAgeAnchoredFresh
import com.example.location.shouldPreferStage1OverUncertainStage2
import com.example.location.shouldReplaceBestCandidate
import com.example.location.shouldReplaceLivePoint
import com.example.nfc.NfcProvisionedBundle
import com.example.nfc.NfcProvisioningCodec
import com.example.notifications.RequestLogNotifier
import com.example.permissions.PermissionChecker
import com.example.permissions.RequiredPermissionType
import com.example.permissions.RequiredPermissionsStatus
import com.example.ui.components.TrovaliIcons
import com.example.ui.components.buildShareLocationText
import com.example.ui.components.computeZoomForAccuracy
import com.example.ui.components.formatMapPillLabels
import org.junit.Assert.*
import org.junit.Test
import java.security.KeyPairGenerator
import java.util.Base64
import javax.crypto.AEADBadTagException

/**
 * Example local unit test, which will execute on the development machine (host).
 *
 * See [testing documentation](http://d.android.com/tools/testing).
 */
class ExampleUnitTest {
  @Test
  fun addition_isCorrect() {
    assertEquals(4, 2 + 2)
  }

  @Test
  fun liveTrackingCoordinatorStateTransitions() {
    LiveTrackingCoordinator.clearAllForTests()
    try {
      LiveTrackingCoordinator.startSession(
        deviceId = "dev-t2",
        sessionId = "s-1",
        durationSec = 60,
        nowMillis = 1_000L
      )
      assertTrue(LiveTrackingCoordinator.isSessionActive("s-1"))
      assertEquals(60, LiveTrackingCoordinator.state.value?.remainingSeconds(1_000L))
      assertEquals(48, LiveTrackingCoordinator.state.value?.remainingSeconds(13_000L))

      val p1 = TrackUpdatePayload(
        sessionId = "s-1",
        responderId = "dev-t2",
        responderToken = "tok",
        latitude = 45.4642,
        longitude = 9.1900,
        accuracyMeters = 10f,
        fixTimestampMillis = 5_000L,
        remainingSec = 55
      )
      LiveTrackingCoordinator.appendPoint(p1)
      LiveTrackingCoordinator.appendPoint(p1) // duplicate ignored
      LiveTrackingCoordinator.appendPoint(p1.copy(latitude = 45.4650, fixTimestampMillis = 17_000L, remainingSec = 43))
      assertEquals(2, LiveTrackingCoordinator.state.value?.points?.size)

      val stopped = LiveTrackingCoordinator.stopCurrentLocally("LOCAL_STOP")
      assertNotNull(stopped)
      assertFalse(LiveTrackingCoordinator.isSessionActive("s-1"))
      assertEquals(2, LiveTrackingCoordinator.state.value?.points?.size)

      LiveTrackingCoordinator.clearTrailIfInactiveForDevice("dev-t2")
      assertNull(LiveTrackingCoordinator.state.value)
    } finally {
      LiveTrackingCoordinator.clearAllForTests()
    }
  }

  @Test
  fun onlineWatchExpiryCheckRespects24HourWindow() {
    val active = PairedDeviceEntity(
      installationId = "dev-t2",
      name = "T2",
      fcmToken = "tok",
      onlineWatchRequestId = "watch-1",
      onlineWatchExpiresAtMillis = 100_000L
    )
    assertTrue(active.isOnlineWatchActive(nowMillis = 50_000L))
    assertFalse(active.isOnlineWatchActive(nowMillis = 100_000L))
    assertFalse(active.copy(onlineWatchRequestId = null).isOnlineWatchActive(nowMillis = 50_000L))
  }

  @Test
  fun trovaliIconsBuildWithoutAndroidContext() {
    val vectors = listOf(
      TrovaliIcons.Stop,
      TrovaliIcons.Timeline,
      TrovaliIcons.NotificationsActive,
      TrovaliIcons.MyLocation,
      TrovaliIcons.History,
      TrovaliIcons.ExpandMore,
      TrovaliIcons.ExpandLess,
      TrovaliIcons.Layers,
      TrovaliIcons.Satellite,
      TrovaliIcons.Block,
      TrovaliIcons.ContentPaste,
      TrovaliIcons.Group,
      TrovaliIcons.Person,
      TrovaliIcons.PhotoLibrary,
      TrovaliIcons.Nfc,
      TrovaliIcons.ReceiptLong,
      TrovaliIcons.Notifications,
      TrovaliIcons.NotificationsOff
    )
    vectors.forEach { assertTrue(it.defaultWidth.value > 0f) }
  }

  @Test
  fun mapPillLabelsMatchStagesAndUncertainNetworkAndLivePrefix() {
    val precise = formatMapPillLabels(
      stage = LocationProtocol.STAGE_PRECISE,
      isLiveSession = false,
      accuracyMeters = 8.4f,
      satellitesUsed = 14,
      fixTimestampMillis = 1_750_000_000_000L
    )
    assertEquals("Posizione precisa", precise.stageText)
    assertFalse(precise.isCachedStale)
    assertTrue(precise.metricsText.startsWith("±8 m • 14 sat. • "))

    val uncertainNetwork = formatMapPillLabels(
      stage = LocationProtocol.STAGE_PRECISE_TIMEOUT,
      isLiveSession = false,
      accuracyMeters = 122f,
      satellitesUsed = 0,
      fixTimestampMillis = 1_750_000_000_000L
    )
    assertEquals("Posizione incerta (solo rete)", uncertainNetwork.stageText)
    assertTrue(uncertainNetwork.isCachedStale)

    val accurateWifi = formatMapPillLabels(
      stage = LocationProtocol.STAGE_PRECISE_TIMEOUT,
      isLiveSession = false,
      accuracyMeters = 28f,
      satellitesUsed = 0,
      fixTimestampMillis = 1_750_000_000_000L
    )
    assertEquals("Posizione stimata (Wi-Fi/rete)", accurateWifi.stageText)
    assertFalse(accurateWifi.isCachedStale)

    val poorGps = formatMapPillLabels(
      stage = LocationProtocol.STAGE_PRECISE_TIMEOUT,
      isLiveSession = false,
      accuracyMeters = 135f,
      satellitesUsed = 5,
      fixTimestampMillis = 1_750_000_000_000L
    )
    assertEquals("Posizione GPS imprecisa", poorGps.stageText)
    assertTrue(poorGps.isCachedStale)

    val live = formatMapPillLabels(
      stage = LocationProtocol.STAGE_PRECISE,
      isLiveSession = true,
      accuracyMeters = 12.2f,
      satellitesUsed = 11,
      fixTimestampMillis = 1_750_000_000_000L
    )
    assertEquals("Live — Posizione precisa", live.stageText)
    assertTrue(live.metricsText.startsWith("±12 m • 11 sat. • "))

    val cachedTimeout = formatMapPillLabels(
      stage = LocationProtocol.STAGE_FAST_CACHED_TIMEOUT,
      isLiveSession = false,
      accuracyMeters = 35f,
      satellitesUsed = null,
      fixTimestampMillis = 1_750_000_000_000L
    )
    assertEquals("Posizione obsoleta (cache • timeout Fase 2)", cachedTimeout.stageText)
    assertTrue(cachedTimeout.isCachedStale)

    assertEquals(19.5, computeZoomForAccuracy(10.0), 0.01)
    assertTrue(computeZoomForAccuracy(10.0) > computeZoomForAccuracy(100.0))
  }

  @Test
  fun anchoredFreshnessAndHybridArbitrationBehaveCorrectly() {
    // Fix stamped 45s BEFORE Stage 2 request started must be rejected even if < 120s old
    assertFalse(
      isLocationAgeAnchoredFresh(
        elapsedAgeMs = 50_000L,
        sinceRequestStartElapsedMs = -45_000L,
        wallAgeMs = null,
        sinceRequestStartWallMs = null,
        maxPreRequestMs = 5_000L
      )
    )
    // Fix stamped 2s AFTER request started is valid
    assertTrue(
      isLocationAgeAnchoredFresh(
        elapsedAgeMs = 1_000L,
        sinceRequestStartElapsedMs = 2_000L,
        wallAgeMs = null,
        sinceRequestStartWallMs = null,
        maxPreRequestMs = 5_000L
      )
    )

    // GNSS always beats 0-satellite Fused candidate even if Fused reports tighter radius
    val networkFix = CandidateQuality(accuracyMeters = 15f, satellitesUsed = 0, isGnssSource = false, elapsedRealtimeNanos = 100L)
    val gnssFix = CandidateQuality(accuracyMeters = 25f, satellitesUsed = 9, isGnssSource = true, elapsedRealtimeNanos = 200L)
    assertTrue(shouldReplaceBestCandidate(networkFix, gnssFix))
    assertFalse(shouldReplaceBestCandidate(gnssFix, networkFix.copy(elapsedRealtimeNanos = 300L, accuracyMeters = 8f)))

    // Live point moves freely with GNSS, blocks Fused takeover within 8s, allows indoor fallback after 8s
    val gnssAt10s = CandidateQuality(accuracyMeters = 10f, satellitesUsed = 11, isGnssSource = true, elapsedRealtimeNanos = 10_000_000_000L)
    val networkAt14s = CandidateQuality(accuracyMeters = 20f, satellitesUsed = 0, isGnssSource = false, elapsedRealtimeNanos = 14_000_000_000L)
    val networkAt19s = CandidateQuality(accuracyMeters = 25f, satellitesUsed = 0, isGnssSource = false, elapsedRealtimeNanos = 19_000_000_000L)
    assertFalse(shouldReplaceLivePoint(gnssAt10s, networkAt14s))
    assertTrue(shouldReplaceLivePoint(gnssAt10s, networkAt19s))

    // Stage 1 fresh 60m should not be overwritten by 300m 0-sat Stage 2 timeout, whereas 122m 0-sat is kept
    assertTrue(
      shouldPreferStage1OverUncertainStage2(
        stage1IsFromCache = false,
        stage1AccuracyMeters = 60f,
        stage2IsGnss = false,
        stage2AccuracyMeters = 300f
      )
    )
    assertFalse(
      shouldPreferStage1OverUncertainStage2(
        stage1IsFromCache = false,
        stage1AccuracyMeters = 60f,
        stage2IsGnss = false,
        stage2AccuracyMeters = 122f
      )
    )
  }

  @Test
  fun mapLayerModeAndShareLocationTextWorkCorrectly() {
    assertEquals(MapLayerMode.MAP, MapLayerMode.fromStorage(null))
    assertEquals(MapLayerMode.MAP, MapLayerMode.fromStorage("unknown"))
    assertEquals(MapLayerMode.MAP, MapLayerMode.fromStorage("map"))
    assertEquals(MapLayerMode.HYBRID, MapLayerMode.fromStorage("hybrid"))

    val currentShare = buildShareLocationText(
      deviceName = "Pixel 8",
      latitude = 45.464211,
      longitude = 9.190022,
      accuracyMeters = 12.4f,
      fixTimestampMillis = 1_750_000_000_000L,
      isHistoryPreview = false
    )
    assertTrue(currentShare.startsWith("Posizione di Pixel 8 (±12 m • "))
    assertTrue(currentShare.contains("45.464211, 9.190022"))
    assertTrue(currentShare.contains("https://maps.google.com/?q=45.464211,9.190022"))

    val historyShare = buildShareLocationText(
      deviceName = "Galaxy S23",
      latitude = 41.902800,
      longitude = 12.496400,
      accuracyMeters = null,
      fixTimestampMillis = null,
      isHistoryPreview = true
    )
    assertTrue(historyShare.startsWith("Posizione storica di Galaxy S23\n41.902800, 12.496400"))
  }

  @Test
  fun roleEnumsAndPairedDeviceHelpersWork() {
    assertEquals(DeviceRole.FAMILY, DeviceRole.fromStorage(null))
    assertEquals(DeviceRole.FAMILY, DeviceRole.fromStorage("FAMILY"))
    assertEquals(DeviceRole.GUEST, DeviceRole.fromStorage("GUEST"))

    assertEquals(SelfMembershipMode.UNASSIGNED, SelfMembershipMode.fromStorage(null))
    assertEquals(SelfMembershipMode.FAMILY, SelfMembershipMode.fromStorage("FAMILY"))
    assertEquals(SelfMembershipMode.GUEST_ONLY, SelfMembershipMode.fromStorage("GUEST_ONLY"))

    val guestEntity = PairedDeviceEntity(
      installationId = "inst-t4",
      name = "Ospite",
      fcmToken = "tok-4",
      role = DeviceRole.GUEST.storageValue,
      allowLocateMe = false,
      isBanned = true
    )
    assertTrue(guestEntity.isGuest)
    assertFalse(guestEntity.isFamily)
    assertEquals(DeviceRole.GUEST, guestEntity.roleEnum)
    val syncRecord = guestEntity.toSyncRecord()
    assertEquals(DeviceRole.GUEST.storageValue, syncRecord.role)
    assertTrue(syncRecord.isBanned)
  }

  @Test
  fun roleBasedPairingAndSecurityFcmMapsRoundTrip() {
    val pairLink = QrPairLinkPayload(
      opId = "op-1",
      originId = "t1",
      originName = "T1",
      originToken = "tok-1",
      originVersion = 2L,
      targetId = "t4",
      targetQrSecret = "sec-4",
      assignedRole = DeviceRole.GUEST.storageValue,
      updatedAtMillis = 12345L
    )
    assertEquals(pairLink, QrPairLinkPayload.fromFcmDataMap(pairLink.toFcmDataMap()))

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
    assertEquals(pairReq, PairRequestPayload.fromFcmDataMap(pairReq.toFcmDataMap()))

    val intro = FamilyIntroducePayload(
      opId = "op-4",
      originId = "t1",
      originName = "T1",
      originToken = "tok-1",
      originVersion = 3L,
      targetId = "t5",
      targetName = "T5",
      targetToken = "tok-5",
      targetVersion = 1L,
      updatedAtMillis = 5555L
    )
    assertEquals(intro, FamilyIntroducePayload.fromFcmDataMap(intro.toFcmDataMap()))

    val profile = SelfProfileUpdatePayload(
      opId = "op-5",
      originId = "t1",
      originName = "T1 Nuovo",
      originToken = "tok-1-new",
      originVersion = 6L,
      updatedAtMillis = 6666L
    )
    assertEquals(profile, SelfProfileUpdatePayload.fromFcmDataMap(profile.toFcmDataMap()))

    val pairReqWithNfc = pairReq.copy(nfcToken = "nfc-one-time-tok")
    assertEquals(pairReqWithNfc, PairRequestPayload.fromFcmDataMap(pairReqWithNfc.toFcmDataMap()))

    val ban = NetworkBanPayload(
      opId = "op-6",
      originId = "t1",
      originName = "T1",
      originToken = "tok-1",
      originVersion = 3L,
      targetId = "bad-2",
      targetName = "Sconosciuto",
      updatedAtMillis = 7777L
    )
    assertEquals(ban, NetworkBanPayload.fromFcmDataMap(ban.toFcmDataMap()))
  }

  @Test
  fun nfcCodecCompressesPkcs8DerAndEncryptsEcdhAesGcmRoundTrip() {
    val rsaGen = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }
    val rsaDer = rsaGen.generateKeyPair().private.encoded
    val b64 = Base64.getEncoder().encodeToString(rsaDer)
    val pem = buildString {
      append("-----BEGIN PRIVATE KEY-----\n")
      var i = 0
      while (i < b64.length) {
        val end = minOf(i + 64, b64.length)
        append(b64, i, end).append('\n')
        i = end
      }
      append("-----END PRIVATE KEY-----\n")
    }

    val bundle = NfcProvisionedBundle(
      firebaseConfig = FirebaseClientConfig(
        projectId = "trovali-famiglia-demo",
        projectNumber = "123456789012",
        applicationId = "1:123456789012:android:abcdef1234567890",
        apiKey = "AIzaSyDemoKeyValueForTestingOnly12345",
        packageName = "com.aistudio.trovali.fcm",
        importedAtMillis = 1_750_000_000_000L
      ),
      serviceAccountConfig = ServiceAccountConfig(
        projectId = "trovali-famiglia-demo",
        clientEmail = "firebase-adminsdk-demo@trovali-famiglia-demo.iam.gserviceaccount.com",
        privateKeyPem = pem,
        tokenUri = "https://oauth2.googleapis.com/token",
        privateKeyId = "key-id-0123456789abcdef",
        importedAtMillis = 1_750_000_000_000L
      ),
      senderId = "inst-sender-01",
      senderName = "Telefono Casa",
      senderToken = "fcm-token-sender-abcdefghijklmnopqrstuvwxyz",
      senderQrSecret = "qr-secret-123",
      assignedRole = DeviceRole.FAMILY,
      nfcProvisioningToken = "nfc-prov-secret-abc"
    )

    // Verify DER stripping + Deflate shrinks well below raw PEM + fields
    val rawPemSize = pem.toByteArray().size + 400
    val compressed = NfcProvisioningCodec.compressBundle(bundle)
    assertTrue("Expected compressed (${compressed.size}) < rawPemSize ($rawPemSize)", compressed.size < rawPemSize)
    assertTrue("Expected compressed (${compressed.size}) <= 1650 bytes", compressed.size <= 1650)

    val senderKp = NfcProvisioningCodec.generateEphemeralKeyPair()
    val receiverKp = NfcProvisioningCodec.generateEphemeralKeyPair()
    val salt = "sess-1|inst-rec-01".toByteArray(Charsets.UTF_8)

    val encrypted = NfcProvisioningCodec.encryptBundle(
      bundle = bundle,
      senderPrivateKey = senderKp.private,
      receiverPublicKeyBytes = receiverKp.public.encoded,
      contextSalt = salt
    )
    val chunks = NfcProvisioningCodec.splitIntoChunks(encrypted)
    assertTrue(chunks.size in 4..10)

    val reassembled = chunks.fold(ByteArray(0)) { acc, part -> acc + part }
    val decoded = NfcProvisioningCodec.decryptBundle(
      encryptedBytes = reassembled,
      receiverPrivateKey = receiverKp.private,
      senderPublicKeyBytes = senderKp.public.encoded,
      contextSalt = salt,
      nowMillis = 1_750_000_000_000L
    )
    assertEquals(bundle, decoded)

    // Wrong receiver key must fail GCM tag verification
    val attackerKp = NfcProvisioningCodec.generateEphemeralKeyPair()
    try {
      NfcProvisioningCodec.decryptBundle(
        encryptedBytes = reassembled,
        receiverPrivateKey = attackerKp.private,
        senderPublicKeyBytes = senderKp.public.encoded,
        contextSalt = salt
      )
      fail("Expected AEADBadTagException with wrong ECDH key")
    } catch (_: AEADBadTagException) {
      // expected
    }
  }

  @Test
  fun nfcApduFramingAndSelectAidParseCorrectly() {
    val select = NfcProvisioningCodec.buildSelectAidApdu()
    assertTrue(NfcProvisioningCodec.isSelectAidApdu(select))
    // Also accept SELECT without trailing Le=00 byte
    assertTrue(NfcProvisioningCodec.isSelectAidApdu(select.copyOfRange(0, select.size - 1)))

    val helloCmd = NfcProvisioningCodec.buildCommandApdu(
      cla = NfcProvisioningCodec.CLA_TROVALI,
      ins = NfcProvisioningCodec.INS_HELLO,
      p1 = 0,
      p2 = 2,
      data = "ciao".toByteArray(),
      includeLeZero = true
    )
    val parsedHello = NfcProvisioningCodec.parseCommandApdu(helloCmd)!!
    assertEquals(NfcProvisioningCodec.CLA_TROVALI, parsedHello.cla)
    assertEquals(NfcProvisioningCodec.INS_HELLO, parsedHello.ins)
    assertEquals(0, parsedHello.p1)
    assertEquals(2, parsedHello.p2)
    assertEquals("ciao", String(parsedHello.data))

    val readCmd = NfcProvisioningCodec.buildCommandApdu(
      cla = NfcProvisioningCodec.CLA_TROVALI,
      ins = NfcProvisioningCodec.INS_READ_CHUNK,
      p1 = 3,
      p2 = 0,
      includeLeZero = true
    )
    val parsedRead = NfcProvisioningCodec.parseCommandApdu(readCmd)!!
    assertEquals(3, parsedRead.p1)
    assertEquals(0, parsedRead.data.size)
  }

  @Test
  fun requestLogUnreadDetectionAndDateGroupingWorkCorrectly() {
    val tz = java.util.TimeZone.getTimeZone("Europe/Rome")
    val cal = java.util.Calendar.getInstance(tz, java.util.Locale.ITALIAN).apply {
      set(2026, java.util.Calendar.DECEMBER, 12, 15, 30, 0)
      set(java.util.Calendar.MILLISECOND, 0)
    }
    val nowMillis = cal.timeInMillis
    val todayMorning = nowMillis - 2 * 3_600_000L
    val yesterdayAfternoon = nowMillis - 24 * 3_600_000L
    val olderDay = nowMillis - 4 * 24 * 3_600_000L

    val logs = listOf(
      LocationRequestLogEntity(
        id = 3L,
        requesterId = "dev-a",
        requesterName = "Pixel Mamma",
        requestKind = LocationRequestLogKind.SINGLE.storageValue,
        outcome = LocationRequestLogOutcome.AUTHORIZED.storageValue,
        requestedAtMillis = todayMorning
      ),
      LocationRequestLogEntity(
        id = 2L,
        requesterId = "dev-b",
        requesterName = "Ospite",
        requestKind = LocationRequestLogKind.LIVE.storageValue,
        outcome = LocationRequestLogOutcome.DENIED_DISABLED.storageValue,
        requestedAtMillis = yesterdayAfternoon
      ),
      LocationRequestLogEntity(
        id = 1L,
        requesterId = "dev-x",
        requesterName = "Sconosciuto",
        requestKind = LocationRequestLogKind.ONLINE_WATCH.storageValue,
        outcome = LocationRequestLogOutcome.DENIED_UNKNOWN.storageValue,
        requestedAtMillis = olderDay
      )
    )

    // Unread detection checks against last viewed timestamp
    val unreadState = TrovaliUiState(
      localSettings = LocalSettings(lastRequestLogViewedAtMillis = yesterdayAfternoon),
      requestLogs = logs
    )
    assertTrue(unreadState.hasUnreadRequestLogs)

    val readState = TrovaliUiState(
      localSettings = LocalSettings(lastRequestLogViewedAtMillis = todayMorning),
      requestLogs = logs
    )
    assertFalse(readState.hasUnreadRequestLogs)

    val emptyState = TrovaliUiState(
      localSettings = LocalSettings(lastRequestLogViewedAtMillis = 0L),
      requestLogs = emptyList()
    )
    assertFalse(emptyState.hasUnreadRequestLogs)

    // Grouping by date
    val groups = groupRequestLogsByDate(
      entries = logs,
      nowMillis = nowMillis,
      timeZone = tz,
      locale = java.util.Locale.ITALIAN
    )
    assertEquals(3, groups.size)
    assertEquals("Oggi", groups[0].dateHeader)
    assertEquals(1, groups[0].entries.size)
    assertEquals("Ieri", groups[1].dateHeader)
    assertEquals(1, groups[1].entries.size)
    assertTrue(groups[2].dateHeader.contains("8"))
    assertTrue(formatRequestLogTime(todayMorning, tz).matches(Regex("\\d{2}:\\d{2}")))
  }

  @Test
  fun configBackupDecoderRejectsInvalidHeaderAndTamperedCiphertext() {
    assertTrue(DeviceBackupManager.decodeEncryptedBackup(ByteArray(12)).isFailure)

    val wrongHeader = ("WRONGHDR" + "A".repeat(48)).toByteArray(Charsets.US_ASCII)
    val wrongHeaderResult = DeviceBackupManager.decodeEncryptedBackup(wrongHeader)
    assertTrue(wrongHeaderResult.isFailure)
    assertTrue(wrongHeaderResult.exceptionOrNull()?.message?.contains("non riconosciuto") == true)

    val magic = "TRVBKP3\u0000".toByteArray(Charsets.US_ASCII)
    val fakeCipher = magic + ByteArray(48) { it.toByte() }
    val tamperedResult = DeviceBackupManager.decodeEncryptedBackup(fakeCipher)
    assertTrue(tamperedResult.isFailure)
    assertTrue(tamperedResult.exceptionOrNull()?.message?.contains("decifrare") == true)

    val tz = java.util.TimeZone.getTimeZone("Europe/Rome")
    val cal = java.util.Calendar.getInstance(tz, java.util.Locale.US).apply {
      set(2026, java.util.Calendar.DECEMBER, 13, 14, 46, 0)
      set(java.util.Calendar.MILLISECOND, 0)
    }
    assertEquals(
      "2026-12-13-14-46.aika",
      DeviceBackupManager.buildDefaultBackupFileName(cal.timeInMillis, tz)
    )
  }

  @Test
  fun requiredPermissionsCheckerNotifiesImmediatelyWithoutCooldown() {
    val allGranted = RequiredPermissionsStatus(
      fineLocation = true,
      backgroundLocation = true,
      notifications = true,
      batteryUnrestricted = true,
      unusedAppRestrictionsDisabled = true
    )
    assertFalse(PermissionChecker.shouldNotifyMissingPermissions(allGranted))
    assertEquals("", PermissionChecker.formatMissingPermissionsSummary(allGranted))

    val missingLocation = allGranted.copy(fineLocation = false)
    assertTrue(PermissionChecker.shouldNotifyMissingPermissions(missingLocation))
    assertEquals(RequiredPermissionType.FINE_LOCATION, missingLocation.nextMissing)
    assertEquals("Posizione precisa (GPS)", PermissionChecker.formatMissingPermissionsSummary(missingLocation))

    val missingNotificationsOnly = allGranted.copy(notifications = false)
    assertFalse(PermissionChecker.shouldNotifyMissingPermissions(missingNotificationsOnly))

    val missingBothBgAndNotifications = allGranted.copy(backgroundLocation = false, notifications = false)
    assertFalse(PermissionChecker.shouldNotifyMissingPermissions(missingBothBgAndNotifications))
  }

  @Test
  fun resolveEffectiveSelfMembershipModeHandlesUnassignedGuestAndFamily() {
    val guestPeer = PairedDeviceEntity(
      installationId = "host-1",
      name = "Telefono Casa",
      fcmToken = "tok-1",
      role = DeviceRole.GUEST.storageValue
    )
    val familyPeer = PairedDeviceEntity(
      installationId = "fam-1",
      name = "Famiglia 1",
      fcmToken = "tok-2",
      role = DeviceRole.FAMILY.storageValue
    )

    // Empty device list preserves current mode (new setup stays UNASSIGNED)
    assertEquals(
      SelfMembershipMode.UNASSIGNED,
      resolveEffectiveSelfMembershipMode(SelfMembershipMode.UNASSIGNED, emptyList())
    )
    assertEquals(
      SelfMembershipMode.GUEST_ONLY,
      resolveEffectiveSelfMembershipMode(SelfMembershipMode.GUEST_ONLY, emptyList())
    )
    assertEquals(
      SelfMembershipMode.FAMILY,
      resolveEffectiveSelfMembershipMode(SelfMembershipMode.FAMILY, emptyList())
    )

    // Devices paired exclusively as GUEST realign from buggy FAMILY or UNASSIGNED to GUEST_ONLY
    assertEquals(
      SelfMembershipMode.GUEST_ONLY,
      resolveEffectiveSelfMembershipMode(SelfMembershipMode.FAMILY, listOf(guestPeer))
    )
    assertEquals(
      SelfMembershipMode.GUEST_ONLY,
      resolveEffectiveSelfMembershipMode(SelfMembershipMode.UNASSIGNED, listOf(guestPeer))
    )

    // Any active FAMILY peer promotes/keeps mode as FAMILY
    assertEquals(
      SelfMembershipMode.FAMILY,
      resolveEffectiveSelfMembershipMode(SelfMembershipMode.GUEST_ONLY, listOf(guestPeer, familyPeer))
    )
    assertEquals(
      SelfMembershipMode.FAMILY,
      resolveEffectiveSelfMembershipMode(SelfMembershipMode.UNASSIGNED, listOf(familyPeer))
    )
  }

  @Test
  fun requestLogNotifierFormatsSingleRepeatedAndGroupedSilentNotifications() {
    val single = RequestLogNotifier.formatRequestNotificationText(
      senderName = "Mario",
      kind = LocationRequestLogKind.SINGLE,
      unreadCountForSender = 1,
      timeFormatted = "14:20"
    )
    assertEquals("Mario ha chiesto la tua posizione", single.title)
    assertEquals("Posizione • 14:20", single.body)

    val repeated = RequestLogNotifier.formatRequestNotificationText(
      senderName = "  Mario  ",
      kind = LocationRequestLogKind.LIVE,
      unreadCountForSender = 3,
      timeFormatted = "14:22"
    )
    assertEquals("Mario ha chiesto la tua posizione", repeated.title)
    assertEquals("3 richieste • ultima: Live alle 14:22", repeated.body)

    val watch = RequestLogNotifier.formatRequestNotificationText(
      senderName = "",
      kind = LocationRequestLogKind.ONLINE_WATCH,
      unreadCountForSender = 1,
      timeFormatted = "09:05"
    )
    assertEquals("Dispositivo ha chiesto la tua posizione", watch.title)
    assertEquals("Attesa online • 09:05", watch.body)

    val summary = RequestLogNotifier.formatRequestSummaryText(
      distinctSenders = 2,
      totalUnread = 5
    )
    assertEquals("2 dispositivi ti hanno cercato", summary.title)
    assertEquals("5 richieste non ancora lette", summary.body)
  }
}
