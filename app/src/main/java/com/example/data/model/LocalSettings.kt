package com.example.data.model

enum class FcmRegistrationState {
    NOT_CONFIGURED,
    PENDING,
    READY,
    ERROR
}

enum class MapLayerMode(val storageValue: String) {
    MAP("map"),
    HYBRID("hybrid");

    companion object {
        fun fromStorage(value: String?): MapLayerMode =
            entries.firstOrNull { it.storageValue == value } ?: MAP
    }
}

enum class SelfMembershipMode(val storageValue: String) {
    UNASSIGNED("UNASSIGNED"),
    FAMILY("FAMILY"),
    GUEST_ONLY("GUEST_ONLY");

    companion object {
        fun fromStorage(raw: String?): SelfMembershipMode =
            entries.firstOrNull { it.storageValue == raw } ?: UNASSIGNED
    }
}

fun resolveEffectiveSelfMembershipMode(
    currentMode: SelfMembershipMode,
    activeDevices: List<PairedDeviceEntity>
): SelfMembershipMode {
    if (activeDevices.isEmpty()) return currentMode
    val hasActiveFamily = activeDevices.any { it.isFamily }
    val allActiveAreGuests = activeDevices.all { it.isGuest }
    return when {
        hasActiveFamily -> SelfMembershipMode.FAMILY
        allActiveAreGuests -> SelfMembershipMode.GUEST_ONLY
        else -> currentMode
    }
}

data class LocalSettings(
    val installationId: String = "",
    val deviceName: String = "",
    val fcmToken: String = "",
    val fcmTokenUpdatedAtMillis: Long = 0L,
    val qrSecret: String = "",
    val selfMembershipMode: SelfMembershipMode = SelfMembershipMode.UNASSIGNED,
    val localProfileVersion: Long = 1L,
    val lastSyncAtMillis: Long = 0L,
    val lastAutoSyncRequestAtMillis: Long = 0L,
    val needsSyncRecovery: Boolean = false,
    val fastTimeoutSec: Int = DEFAULT_FAST_TIMEOUT_SEC,
    val preciseTimeoutSec: Int = DEFAULT_PRECISE_TIMEOUT_SEC,
    val maxAccuracyMeters: Int = DEFAULT_MAX_ACCURACY_METERS,
    val minSatellites: Int = DEFAULT_MIN_SATELLITES,
    val stage2GpsOnly: Boolean = DEFAULT_STAGE2_GPS_ONLY,
    val settingsUpdatedAtMillis: Long = 0L,
    val lastLocalLatitude: Double? = null,
    val lastLocalLongitude: Double? = null,
    val lastLocalAccuracyMeters: Float? = null,
    val lastLocalSatellites: Int? = null,
    val lastLocalTimestampMillis: Long? = null,
    val lastLocalRequesterId: String? = null,
    val lastLocalRequesterName: String? = null,
    val selectedDeviceId: String? = null,
    val mapLayerMode: MapLayerMode = MapLayerMode.MAP,
    val setupWizardCompleted: Boolean = false,
    val latestKnownVersionCode: Int = 0,
    val latestKnownVersionName: String = "",
    val latestVersionSourceName: String = "",
    val latestVersionDetectedAtMillis: Long = 0L,
    val lastNotifiedVersionCode: Int = 0,
    val dismissedUpdateVersionCode: Int = 0,
    val customUpdateRepo: String = "",
    val pendingPairRequestJson: String = "",
    val lastRequestLogViewedAtMillis: Long = 0L
) {
    companion object {
        const val DEFAULT_FAST_TIMEOUT_SEC = 15
        const val DEFAULT_PRECISE_TIMEOUT_SEC = 30
        const val DEFAULT_MAX_ACCURACY_METERS = 15
        const val DEFAULT_MIN_SATELLITES = 10
        const val DEFAULT_STAGE2_GPS_ONLY = false
    }
}

data class FirebaseClientConfig(
    val projectId: String,
    val projectNumber: String,
    val applicationId: String,
    val apiKey: String,
    val packageName: String,
    val importedAtMillis: Long
)

data class ServiceAccountConfig(
    val projectId: String,
    val clientEmail: String,
    val privateKeyPem: String,
    val tokenUri: String,
    val privateKeyId: String,
    val importedAtMillis: Long
)

data class CloudCredentialsSummary(
    val firebaseConfig: FirebaseClientConfig? = null,
    val serviceAccountConfig: ServiceAccountConfig? = null,
    val bundledFirebaseProjectId: String? = null
) {
    val isFirebaseReady: Boolean get() = firebaseConfig != null || !bundledFirebaseProjectId.isNullOrBlank()
    val isServiceAccountReady: Boolean get() = serviceAccountConfig != null
    val isFullyConfigured: Boolean get() = isFirebaseReady && isServiceAccountReady
}
