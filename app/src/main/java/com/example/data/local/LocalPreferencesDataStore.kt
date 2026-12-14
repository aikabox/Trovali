package com.example.data.local

import android.content.Context
import android.os.Build
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.doublePreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.data.model.LocalSettings
import com.example.data.model.MapLayerMode
import com.example.data.model.SelfMembershipMode
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import java.util.UUID

private val Context.trovaliDataStore: DataStore<Preferences> by preferencesDataStore(name = "trovali_prefs")

class LocalPreferencesDataStore(private val context: Context) {

    private object Keys {
        val INSTALLATION_ID = stringPreferencesKey("installation_id")
        val DEVICE_NAME = stringPreferencesKey("device_name")
        val FCM_TOKEN = stringPreferencesKey("fcm_token")
        val FCM_TOKEN_UPDATED_AT = longPreferencesKey("fcm_token_updated_at")
        val LOCAL_PROFILE_VERSION = longPreferencesKey("local_profile_version")
        val LAST_SYNC_AT = longPreferencesKey("last_sync_at")
        val LAST_AUTO_SYNC_REQUEST_AT = longPreferencesKey("last_auto_sync_request_at")
        val NEEDS_SYNC_RECOVERY = booleanPreferencesKey("needs_sync_recovery")
        val FAST_TIMEOUT_SEC = intPreferencesKey("fast_timeout_sec")
        val PRECISE_TIMEOUT_SEC = intPreferencesKey("precise_timeout_sec")
        val MAX_ACCURACY_METERS = intPreferencesKey("max_accuracy_meters")
        val MIN_SATELLITES = intPreferencesKey("min_satellites")
        val STAGE2_GPS_ONLY = booleanPreferencesKey("stage2_gps_only")
        val SETTINGS_UPDATED_AT = longPreferencesKey("settings_updated_at")
        val LAST_LOCAL_LAT = doublePreferencesKey("last_local_lat")
        val LAST_LOCAL_LON = doublePreferencesKey("last_local_lon")
        val LAST_LOCAL_ACC = floatPreferencesKey("last_local_acc")
        val LAST_LOCAL_SATS = intPreferencesKey("last_local_sats")
        val LAST_LOCAL_TS = longPreferencesKey("last_local_ts")
        val LAST_LOCAL_REQUESTER_ID = stringPreferencesKey("last_local_requester_id")
        val LAST_LOCAL_REQUESTER_NAME = stringPreferencesKey("last_local_requester_name")
        val SELECTED_DEVICE_ID = stringPreferencesKey("selected_device_id")
        val MAP_LAYER_MODE = stringPreferencesKey("map_layer_mode")
        val SETUP_WIZARD_COMPLETED = booleanPreferencesKey("setup_wizard_completed")
        val LATEST_KNOWN_VERSION_CODE = intPreferencesKey("latest_known_version_code")
        val LATEST_KNOWN_VERSION_NAME = stringPreferencesKey("latest_known_version_name")
        val LATEST_VERSION_SOURCE_NAME = stringPreferencesKey("latest_version_source_name")
        val LATEST_VERSION_DETECTED_AT = longPreferencesKey("latest_version_detected_at")
        val LAST_NOTIFIED_VERSION_CODE = intPreferencesKey("last_notified_version_code")
        val DISMISSED_UPDATE_VERSION_CODE = intPreferencesKey("dismissed_update_version_code")
        val CUSTOM_UPDATE_REPO = stringPreferencesKey("custom_update_repo")
        val LAST_PERMISSION_ALERT_AT = longPreferencesKey("last_permission_alert_at")
        val QR_SECRET = stringPreferencesKey("qr_secret")
        val SELF_MEMBERSHIP_MODE = stringPreferencesKey("self_membership_mode")
        val PENDING_PAIR_REQUEST_JSON = stringPreferencesKey("pending_pair_request_json")
        val LAST_REQUEST_LOG_VIEWED_AT = longPreferencesKey("last_request_log_viewed_at")
    }

    val settingsFlow: Flow<LocalSettings> = context.trovaliDataStore.data.map { prefs ->
        LocalSettings(
            installationId = prefs[Keys.INSTALLATION_ID].orEmpty(),
            deviceName = prefs[Keys.DEVICE_NAME].orEmpty(),
            fcmToken = prefs[Keys.FCM_TOKEN].orEmpty(),
            fcmTokenUpdatedAtMillis = prefs[Keys.FCM_TOKEN_UPDATED_AT] ?: 0L,
            qrSecret = prefs[Keys.QR_SECRET].orEmpty(),
            selfMembershipMode = SelfMembershipMode.fromStorage(prefs[Keys.SELF_MEMBERSHIP_MODE]),
            localProfileVersion = prefs[Keys.LOCAL_PROFILE_VERSION] ?: 1L,
            lastSyncAtMillis = prefs[Keys.LAST_SYNC_AT] ?: 0L,
            lastAutoSyncRequestAtMillis = prefs[Keys.LAST_AUTO_SYNC_REQUEST_AT] ?: 0L,
            needsSyncRecovery = prefs[Keys.NEEDS_SYNC_RECOVERY] ?: false,
            fastTimeoutSec = prefs[Keys.FAST_TIMEOUT_SEC] ?: LocalSettings.DEFAULT_FAST_TIMEOUT_SEC,
            preciseTimeoutSec = prefs[Keys.PRECISE_TIMEOUT_SEC] ?: LocalSettings.DEFAULT_PRECISE_TIMEOUT_SEC,
            maxAccuracyMeters = prefs[Keys.MAX_ACCURACY_METERS] ?: LocalSettings.DEFAULT_MAX_ACCURACY_METERS,
            minSatellites = prefs[Keys.MIN_SATELLITES] ?: LocalSettings.DEFAULT_MIN_SATELLITES,
            stage2GpsOnly = prefs[Keys.STAGE2_GPS_ONLY] ?: LocalSettings.DEFAULT_STAGE2_GPS_ONLY,
            settingsUpdatedAtMillis = prefs[Keys.SETTINGS_UPDATED_AT] ?: 0L,
            lastLocalLatitude = prefs[Keys.LAST_LOCAL_LAT],
            lastLocalLongitude = prefs[Keys.LAST_LOCAL_LON],
            lastLocalAccuracyMeters = prefs[Keys.LAST_LOCAL_ACC],
            lastLocalSatellites = prefs[Keys.LAST_LOCAL_SATS],
            lastLocalTimestampMillis = prefs[Keys.LAST_LOCAL_TS],
            lastLocalRequesterId = prefs[Keys.LAST_LOCAL_REQUESTER_ID],
            lastLocalRequesterName = prefs[Keys.LAST_LOCAL_REQUESTER_NAME],
            selectedDeviceId = prefs[Keys.SELECTED_DEVICE_ID],
            mapLayerMode = MapLayerMode.fromStorage(prefs[Keys.MAP_LAYER_MODE]),
            setupWizardCompleted = prefs[Keys.SETUP_WIZARD_COMPLETED] ?: false,
            latestKnownVersionCode = prefs[Keys.LATEST_KNOWN_VERSION_CODE] ?: 0,
            latestKnownVersionName = prefs[Keys.LATEST_KNOWN_VERSION_NAME].orEmpty(),
            latestVersionSourceName = prefs[Keys.LATEST_VERSION_SOURCE_NAME].orEmpty(),
            latestVersionDetectedAtMillis = prefs[Keys.LATEST_VERSION_DETECTED_AT] ?: 0L,
            lastNotifiedVersionCode = prefs[Keys.LAST_NOTIFIED_VERSION_CODE] ?: 0,
            dismissedUpdateVersionCode = prefs[Keys.DISMISSED_UPDATE_VERSION_CODE] ?: 0,
            customUpdateRepo = prefs[Keys.CUSTOM_UPDATE_REPO].orEmpty(),
            lastPermissionAlertAtMillis = prefs[Keys.LAST_PERMISSION_ALERT_AT] ?: 0L,
            pendingPairRequestJson = prefs[Keys.PENDING_PAIR_REQUEST_JSON].orEmpty(),
            lastRequestLogViewedAtMillis = prefs[Keys.LAST_REQUEST_LOG_VIEWED_AT] ?: 0L
        )
    }

    suspend fun ensureIdentityInitialized(): LocalSettings {
        context.trovaliDataStore.edit { prefs ->
            if (prefs[Keys.INSTALLATION_ID].isNullOrBlank()) {
                prefs[Keys.INSTALLATION_ID] = UUID.randomUUID().toString()
            }
            if (prefs[Keys.QR_SECRET].isNullOrBlank()) {
                prefs[Keys.QR_SECRET] = UUID.randomUUID().toString()
            }
            if (prefs[Keys.DEVICE_NAME].isNullOrBlank()) {
                val defaultModel = listOfNotNull(
                    Build.MANUFACTURER?.takeIf { it.isNotBlank() },
                    Build.MODEL?.takeIf { it.isNotBlank() }
                ).joinToString(" ").ifBlank { "Dispositivo Android" }
                prefs[Keys.DEVICE_NAME] = defaultModel
            }
            if (prefs[Keys.LOCAL_PROFILE_VERSION] == null) {
                prefs[Keys.LOCAL_PROFILE_VERSION] = 1L
            }
            if (prefs[Keys.SELF_MEMBERSHIP_MODE].isNullOrBlank() &&
                (prefs[Keys.SETUP_WIZARD_COMPLETED] == true)
            ) {
                prefs[Keys.SELF_MEMBERSHIP_MODE] = SelfMembershipMode.FAMILY.storageValue
            }
        }
        return settingsFlow.first()
    }

    suspend fun getSnapshot(): LocalSettings = ensureIdentityInitialized()

    suspend fun updateDeviceName(name: String): Long {
        val cleaned = name.trim()
        if (cleaned.isEmpty()) return getSnapshot().localProfileVersion
        var newVersion = 1L
        context.trovaliDataStore.edit { prefs ->
            val current = prefs[Keys.LOCAL_PROFILE_VERSION] ?: 1L
            newVersion = current + 1L
            prefs[Keys.DEVICE_NAME] = cleaned
            prefs[Keys.LOCAL_PROFILE_VERSION] = newVersion
        }
        return newVersion
    }

    suspend fun updateFcmToken(token: String): Boolean {
        val cleaned = token.trim()
        if (cleaned.isEmpty()) return false
        var changed = false
        context.trovaliDataStore.edit { prefs ->
            val prev = prefs[Keys.FCM_TOKEN].orEmpty()
            if (prev != cleaned) {
                changed = prev.isNotBlank()
                val currentVer = prefs[Keys.LOCAL_PROFILE_VERSION] ?: 1L
                prefs[Keys.FCM_TOKEN] = cleaned
                prefs[Keys.FCM_TOKEN_UPDATED_AT] = System.currentTimeMillis()
                prefs[Keys.LOCAL_PROFILE_VERSION] = currentVer + 1L
            }
        }
        return changed
    }

    suspend fun clearFcmToken() {
        context.trovaliDataStore.edit { prefs ->
            prefs.remove(Keys.FCM_TOKEN)
            prefs.remove(Keys.FCM_TOKEN_UPDATED_AT)
        }
    }

    suspend fun markAutoSyncRequested(timestampMillis: Long) {
        context.trovaliDataStore.edit { prefs ->
            prefs[Keys.LAST_AUTO_SYNC_REQUEST_AT] = timestampMillis
        }
    }

    suspend fun markSyncCompleted(timestampMillis: Long) {
        context.trovaliDataStore.edit { prefs ->
            prefs[Keys.LAST_SYNC_AT] = timestampMillis
            prefs[Keys.NEEDS_SYNC_RECOVERY] = false
        }
    }

    suspend fun setNeedsSyncRecovery(needed: Boolean) {
        context.trovaliDataStore.edit { prefs ->
            prefs[Keys.NEEDS_SYNC_RECOVERY] = needed
        }
    }

    suspend fun updateSelectedDeviceId(deviceId: String?) {
        context.trovaliDataStore.edit { prefs ->
            if (deviceId.isNullOrBlank()) {
                prefs.remove(Keys.SELECTED_DEVICE_ID)
            } else {
                prefs[Keys.SELECTED_DEVICE_ID] = deviceId
            }
        }
    }

    suspend fun updateMapLayerMode(mode: MapLayerMode) {
        context.trovaliDataStore.edit { prefs ->
            prefs[Keys.MAP_LAYER_MODE] = mode.storageValue
        }
    }

    suspend fun updateLocationThresholds(
        fastTimeoutSec: Int,
        preciseTimeoutSec: Int,
        maxAccuracyMeters: Int,
        minSatellites: Int,
        stage2GpsOnly: Boolean
    ) {
        val now = System.currentTimeMillis()
        context.trovaliDataStore.edit { prefs ->
            prefs[Keys.FAST_TIMEOUT_SEC] = fastTimeoutSec.coerceIn(5, 45)
            prefs[Keys.PRECISE_TIMEOUT_SEC] = preciseTimeoutSec.coerceIn(10, 90)
            prefs[Keys.MAX_ACCURACY_METERS] = maxAccuracyMeters.coerceIn(5, 200)
            prefs[Keys.MIN_SATELLITES] = minSatellites.coerceIn(0, 15)
            prefs[Keys.STAGE2_GPS_ONLY] = stage2GpsOnly
            prefs[Keys.SETTINGS_UPDATED_AT] = now
        }
    }

    suspend fun applySyncedLocationSettings(
        fastTimeoutSec: Int,
        preciseTimeoutSec: Int,
        maxAccuracyMeters: Int,
        minSatellites: Int,
        stage2GpsOnly: Boolean,
        incomingUpdatedAtMillis: Long
    ): Boolean {
        var applied = false
        context.trovaliDataStore.edit { prefs ->
            val currentTs = prefs[Keys.SETTINGS_UPDATED_AT] ?: 0L
            if (incomingUpdatedAtMillis > currentTs) {
                prefs[Keys.FAST_TIMEOUT_SEC] = fastTimeoutSec.coerceIn(5, 45)
                prefs[Keys.PRECISE_TIMEOUT_SEC] = preciseTimeoutSec.coerceIn(10, 90)
                prefs[Keys.MAX_ACCURACY_METERS] = maxAccuracyMeters.coerceIn(5, 200)
                prefs[Keys.MIN_SATELLITES] = minSatellites.coerceIn(0, 15)
                prefs[Keys.STAGE2_GPS_ONLY] = stage2GpsOnly
                prefs[Keys.SETTINGS_UPDATED_AT] = incomingUpdatedAtMillis
                applied = true
            }
        }
        return applied
    }

    suspend fun updateLastLocalLocation(
        latitude: Double,
        longitude: Double,
        accuracyMeters: Float,
        satellitesUsed: Int?,
        timestampMillis: Long,
        requesterId: String? = null,
        requesterName: String? = null
    ) {
        context.trovaliDataStore.edit { prefs ->
            prefs[Keys.LAST_LOCAL_LAT] = latitude
            prefs[Keys.LAST_LOCAL_LON] = longitude
            prefs[Keys.LAST_LOCAL_ACC] = accuracyMeters
            if (satellitesUsed != null) {
                prefs[Keys.LAST_LOCAL_SATS] = satellitesUsed
            } else {
                prefs.remove(Keys.LAST_LOCAL_SATS)
            }
            prefs[Keys.LAST_LOCAL_TS] = timestampMillis
            val cleanRequesterId = requesterId?.trim().orEmpty()
            if (cleanRequesterId.isNotEmpty()) {
                prefs[Keys.LAST_LOCAL_REQUESTER_ID] = cleanRequesterId
            } else {
                prefs.remove(Keys.LAST_LOCAL_REQUESTER_ID)
            }
            val cleanRequesterName = requesterName?.trim().orEmpty()
            if (cleanRequesterName.isNotEmpty()) {
                prefs[Keys.LAST_LOCAL_REQUESTER_NAME] = cleanRequesterName
            } else {
                prefs.remove(Keys.LAST_LOCAL_REQUESTER_NAME)
            }
        }
    }

    suspend fun setSetupWizardCompleted(completed: Boolean) {
        context.trovaliDataStore.edit { prefs ->
            prefs[Keys.SETUP_WIZARD_COMPLETED] = completed
        }
    }

    suspend fun recordRemoteAppVersion(
        installedVersionCode: Int,
        remoteVersionCode: Int,
        remoteVersionName: String,
        sourceDeviceName: String,
        detectedAtMillis: Long = System.currentTimeMillis()
    ): Boolean {
        if (remoteVersionCode <= installedVersionCode) return false
        var shouldNotify = false
        context.trovaliDataStore.edit { prefs ->
            val currentKnown = prefs[Keys.LATEST_KNOWN_VERSION_CODE] ?: 0
            if (remoteVersionCode >= currentKnown) {
                prefs[Keys.LATEST_KNOWN_VERSION_CODE] = remoteVersionCode
                if (remoteVersionName.isNotBlank()) {
                    prefs[Keys.LATEST_KNOWN_VERSION_NAME] = remoteVersionName
                } else if (remoteVersionCode > currentKnown) {
                    prefs[Keys.LATEST_KNOWN_VERSION_NAME] = "build $remoteVersionCode"
                }
                if (sourceDeviceName.isNotBlank()) {
                    prefs[Keys.LATEST_VERSION_SOURCE_NAME] = sourceDeviceName
                }
                if (remoteVersionCode > currentKnown || (prefs[Keys.LATEST_VERSION_DETECTED_AT] ?: 0L) == 0L) {
                    prefs[Keys.LATEST_VERSION_DETECTED_AT] = detectedAtMillis
                }
            }
            val lastNotified = prefs[Keys.LAST_NOTIFIED_VERSION_CODE] ?: 0
            if (remoteVersionCode > lastNotified) {
                prefs[Keys.LAST_NOTIFIED_VERSION_CODE] = remoteVersionCode
                shouldNotify = true
            }
        }
        return shouldNotify
    }

    suspend fun dismissUpdateBanner(versionCode: Int) {
        context.trovaliDataStore.edit { prefs ->
            val current = prefs[Keys.DISMISSED_UPDATE_VERSION_CODE] ?: 0
            if (versionCode > current) {
                prefs[Keys.DISMISSED_UPDATE_VERSION_CODE] = versionCode
            }
        }
    }

    suspend fun clearStaleUpdateInfoIfCurrent(installedVersionCode: Int) {
        context.trovaliDataStore.edit { prefs ->
            val latestKnown = prefs[Keys.LATEST_KNOWN_VERSION_CODE] ?: 0
            if (latestKnown in 1..installedVersionCode) {
                prefs.remove(Keys.LATEST_KNOWN_VERSION_CODE)
                prefs.remove(Keys.LATEST_KNOWN_VERSION_NAME)
                prefs.remove(Keys.LATEST_VERSION_SOURCE_NAME)
                prefs.remove(Keys.LATEST_VERSION_DETECTED_AT)
                prefs.remove(Keys.DISMISSED_UPDATE_VERSION_CODE)
            }
        }
    }

    suspend fun updateCustomUpdateRepo(repoSlug: String) {
        context.trovaliDataStore.edit { prefs ->
            val trimmed = repoSlug.trim()
            if (trimmed.isEmpty()) {
                prefs.remove(Keys.CUSTOM_UPDATE_REPO)
            } else {
                prefs[Keys.CUSTOM_UPDATE_REPO] = trimmed
            }
        }
    }

    suspend fun tryConsumeDailyPermissionAlertSlot(
        nowMillis: Long = System.currentTimeMillis(),
        cooldownMs: Long = 24L * 60L * 60L * 1000L
    ): Boolean {
        var grantedSlot = false
        context.trovaliDataStore.edit { prefs ->
            val prev = prefs[Keys.LAST_PERMISSION_ALERT_AT] ?: 0L
            val elapsed = nowMillis - prev
            if (prev <= 0L || elapsed < 0L || elapsed >= cooldownMs) {
                prefs[Keys.LAST_PERMISSION_ALERT_AT] = nowMillis
                grantedSlot = true
            }
        }
        return grantedSlot
    }

    suspend fun regenerateQrSecret(): String {
        val fresh = UUID.randomUUID().toString()
        context.trovaliDataStore.edit { prefs ->
            prefs[Keys.QR_SECRET] = fresh
        }
        return fresh
    }

    suspend fun updateSelfMembershipMode(mode: SelfMembershipMode) {
        context.trovaliDataStore.edit { prefs ->
            prefs[Keys.SELF_MEMBERSHIP_MODE] = mode.storageValue
        }
    }

    suspend fun setPendingPairRequestJson(json: String?) {
        context.trovaliDataStore.edit { prefs ->
            if (json.isNullOrBlank()) {
                prefs.remove(Keys.PENDING_PAIR_REQUEST_JSON)
            } else {
                prefs[Keys.PENDING_PAIR_REQUEST_JSON] = json
            }
        }
    }

    suspend fun markRequestLogViewed(timestampMillis: Long = System.currentTimeMillis()) {
        context.trovaliDataStore.edit { prefs ->
            val current = prefs[Keys.LAST_REQUEST_LOG_VIEWED_AT] ?: 0L
            if (timestampMillis > current) {
                prefs[Keys.LAST_REQUEST_LOG_VIEWED_AT] = timestampMillis
            }
        }
    }

    suspend fun restoreFromBackup(
        profile: BackupLocalProfile,
        preferences: BackupPreferences
    ) {
        context.trovaliDataStore.edit { prefs ->
            prefs[Keys.INSTALLATION_ID] = profile.installationId
            prefs[Keys.DEVICE_NAME] = profile.deviceName
            prefs[Keys.QR_SECRET] = profile.qrSecret
            prefs[Keys.SELF_MEMBERSHIP_MODE] = profile.selfMembershipMode.storageValue
            prefs[Keys.LOCAL_PROFILE_VERSION] = profile.localProfileVersion + 1L

            // Force fetching a fresh FCM token for this installation and propagating it
            prefs.remove(Keys.FCM_TOKEN)
            prefs.remove(Keys.FCM_TOKEN_UPDATED_AT)
            prefs.remove(Keys.PENDING_PAIR_REQUEST_JSON)

            prefs[Keys.FAST_TIMEOUT_SEC] = preferences.fastTimeoutSec.coerceIn(5, 45)
            prefs[Keys.PRECISE_TIMEOUT_SEC] = preferences.preciseTimeoutSec.coerceIn(10, 90)
            prefs[Keys.MAX_ACCURACY_METERS] = preferences.maxAccuracyMeters.coerceIn(5, 200)
            prefs[Keys.MIN_SATELLITES] = preferences.minSatellites.coerceIn(0, 15)
            prefs[Keys.STAGE2_GPS_ONLY] = preferences.stage2GpsOnly
            prefs[Keys.SETTINGS_UPDATED_AT] = preferences.settingsUpdatedAtMillis
            prefs[Keys.MAP_LAYER_MODE] = preferences.mapLayerMode.storageValue

            if (preferences.customUpdateRepo.isBlank()) {
                prefs.remove(Keys.CUSTOM_UPDATE_REPO)
            } else {
                prefs[Keys.CUSTOM_UPDATE_REPO] = preferences.customUpdateRepo
            }
            if (preferences.selectedDeviceId.isNullOrBlank()) {
                prefs.remove(Keys.SELECTED_DEVICE_ID)
            } else {
                prefs[Keys.SELECTED_DEVICE_ID] = preferences.selectedDeviceId
            }
            prefs[Keys.LAST_REQUEST_LOG_VIEWED_AT] = preferences.lastRequestLogViewedAtMillis
            prefs[Keys.SETUP_WIZARD_COMPLETED] = true
        }
    }
}
