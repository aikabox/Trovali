package com.example.data.local

import com.example.data.model.DeviceRole
import com.example.data.model.FirebaseClientConfig
import com.example.data.model.LocationHistoryEntryEntity
import com.example.data.model.LocationRequestLogEntity
import com.example.data.model.LocationRequestLogKind
import com.example.data.model.LocationRequestLogOutcome
import com.example.data.model.MapLayerMode
import com.example.data.model.PairedDeviceEntity
import com.example.data.model.RequestStatus
import com.example.data.model.SelfMembershipMode
import com.example.data.model.ServiceAccountConfig
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.security.MessageDigest
import java.security.SecureRandom
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.zip.Deflater
import java.util.zip.Inflater
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

data class BackupLocalProfile(
    val installationId: String,
    val deviceName: String,
    val qrSecret: String,
    val selfMembershipMode: SelfMembershipMode,
    val localProfileVersion: Long
)

data class BackupPreferences(
    val fastTimeoutSec: Int,
    val preciseTimeoutSec: Int,
    val maxAccuracyMeters: Int,
    val minSatellites: Int,
    val stage2GpsOnly: Boolean,
    val settingsUpdatedAtMillis: Long,
    val mapLayerMode: MapLayerMode,
    val customUpdateRepo: String,
    val selectedDeviceId: String?,
    val lastRequestLogViewedAtMillis: Long
)

data class TrovaliConfigBackup(
    val version: Int = DeviceBackupManager.BACKUP_VERSION,
    val exportedAtMillis: Long = System.currentTimeMillis(),
    val localProfile: BackupLocalProfile,
    val firebaseConfig: FirebaseClientConfig?,
    val serviceAccountConfig: ServiceAccountConfig?,
    val preferences: BackupPreferences,
    val devices: List<PairedDeviceEntity>,
    val locationHistory: List<LocationHistoryEntryEntity>,
    val requestLogs: List<LocationRequestLogEntity>
)

object DeviceBackupManager {
    const val BACKUP_VERSION = 3
    private const val GCM_IV_BYTES = 12
    private const val GCM_TAG_BITS = 128
    private const val MAX_DECOMPRESSED_BYTES = 2 * 1024 * 1024
    private val MAGIC_HEADER = "TRVBKP3\u0000".toByteArray(Charsets.US_ASCII)
    private const val APP_BACKUP_KEY_MATERIAL = "Trovali::ConfigBackup::v3::AppManagedKey::2026"

    private val appSecretKeySpec: SecretKeySpec by lazy {
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(APP_BACKUP_KEY_MATERIAL.toByteArray(Charsets.UTF_8))
        SecretKeySpec(digest, "AES")
    }

    fun buildDefaultBackupFileName(
        timestampMillis: Long = System.currentTimeMillis(),
        timeZone: TimeZone = TimeZone.getDefault()
    ): String {
        val formatter = SimpleDateFormat("yyyy-MM-dd-HH-mm", Locale.US).apply {
            this.timeZone = timeZone
        }
        return "${formatter.format(Date(timestampMillis))}.aika"
    }

    fun encodeEncryptedBackup(backup: TrovaliConfigBackup): ByteArray {
        val jsonBytes = serializeToJson(backup).toByteArray(Charsets.UTF_8)
        val compressed = deflateBytes(jsonBytes)

        val iv = ByteArray(GCM_IV_BYTES).also { SecureRandom().nextBytes(it) }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, appSecretKeySpec, GCMParameterSpec(GCM_TAG_BITS, iv))
        cipher.updateAAD(MAGIC_HEADER)
        val ciphertext = cipher.doFinal(compressed)

        return ByteArray(MAGIC_HEADER.size + iv.size + ciphertext.size).apply {
            System.arraycopy(MAGIC_HEADER, 0, this, 0, MAGIC_HEADER.size)
            System.arraycopy(iv, 0, this, MAGIC_HEADER.size, iv.size)
            System.arraycopy(ciphertext, 0, this, MAGIC_HEADER.size + iv.size, ciphertext.size)
        }
    }

    fun decodeEncryptedBackup(rawBytes: ByteArray): Result<TrovaliConfigBackup> = runCatching {
        require(rawBytes.size > MAGIC_HEADER.size + GCM_IV_BYTES + 16) {
            "File di backup Trovali non valido o danneggiato."
        }
        val header = rawBytes.copyOfRange(0, MAGIC_HEADER.size)
        require(header.contentEquals(MAGIC_HEADER)) {
            "Formato backup non riconosciuto. Seleziona un file esportato da Trovali."
        }
        val iv = rawBytes.copyOfRange(MAGIC_HEADER.size, MAGIC_HEADER.size + GCM_IV_BYTES)
        val ciphertext = rawBytes.copyOfRange(MAGIC_HEADER.size + GCM_IV_BYTES, rawBytes.size)

        val compressed = try {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, appSecretKeySpec, GCMParameterSpec(GCM_TAG_BITS, iv))
            cipher.updateAAD(MAGIC_HEADER)
            cipher.doFinal(ciphertext)
        } catch (_: Exception) {
            throw IllegalArgumentException("Impossibile decifrare il file di backup (file alterato o non valido).")
        }

        val jsonStr = String(inflateBytes(compressed), Charsets.UTF_8)
        deserializeFromJson(jsonStr).getOrThrow()
    }

    internal fun serializeToJson(backup: TrovaliConfigBackup): String {
        val profileObj = JSONObject().apply {
            put("installationId", backup.localProfile.installationId)
            put("deviceName", backup.localProfile.deviceName)
            put("qrSecret", backup.localProfile.qrSecret)
            put("selfMembershipMode", backup.localProfile.selfMembershipMode.storageValue)
            put("localProfileVersion", backup.localProfile.localProfileVersion)
        }

        val firebaseObj = backup.firebaseConfig?.let { fb ->
            JSONObject().apply {
                put("projectId", fb.projectId)
                put("projectNumber", fb.projectNumber)
                put("applicationId", fb.applicationId)
                put("apiKey", fb.apiKey)
                put("packageName", fb.packageName)
                put("importedAtMillis", fb.importedAtMillis)
            }
        }

        val saObj = backup.serviceAccountConfig?.let { sa ->
            JSONObject().apply {
                put("projectId", sa.projectId)
                put("clientEmail", sa.clientEmail)
                put("privateKeyPem", sa.privateKeyPem)
                put("tokenUri", sa.tokenUri)
                put("privateKeyId", sa.privateKeyId)
                put("importedAtMillis", sa.importedAtMillis)
            }
        }

        val prefsObj = JSONObject().apply {
            put("fastTimeoutSec", backup.preferences.fastTimeoutSec)
            put("preciseTimeoutSec", backup.preferences.preciseTimeoutSec)
            put("maxAccuracyMeters", backup.preferences.maxAccuracyMeters)
            put("minSatellites", backup.preferences.minSatellites)
            put("stage2GpsOnly", backup.preferences.stage2GpsOnly)
            put("settingsUpdatedAtMillis", backup.preferences.settingsUpdatedAtMillis)
            put("mapLayerMode", backup.preferences.mapLayerMode.storageValue)
            put("customUpdateRepo", backup.preferences.customUpdateRepo)
            put("selectedDeviceId", backup.preferences.selectedDeviceId ?: JSONObject.NULL)
            put("lastRequestLogViewedAtMillis", backup.preferences.lastRequestLogViewedAtMillis)
        }

        val devicesArr = JSONArray()
        backup.devices.forEach { d ->
            devicesArr.put(
                JSONObject().apply {
                    put("installationId", d.installationId)
                    put("name", d.name)
                    put("fcmToken", d.fcmToken)
                    put("role", d.role)
                    put("allowLocateMe", d.allowLocateMe)
                    put("notifyOnRequest", d.notifyOnRequest)
                    put("isBanned", d.isBanned)
                    put("isDeleted", d.isDeleted)
                    put("lastBlockedAttemptAtMillis", d.lastBlockedAttemptAtMillis)
                    put("blockedAttemptCount", d.blockedAttemptCount)
                    if (d.lastLatitude != null && d.lastLongitude != null) {
                        put("lastLatitude", d.lastLatitude)
                        put("lastLongitude", d.lastLongitude)
                    }
                    d.lastAccuracyMeters?.let { put("lastAccuracyMeters", it.toDouble()) }
                    d.lastSatellitesUsed?.let { put("lastSatellitesUsed", it) }
                    d.lastStage?.let { put("lastStage", it) }
                    d.lastFixTimestampMillis?.let { put("lastFixTimestampMillis", it) }
                    put("version", d.version)
                    put("updatedAtMillis", d.updatedAtMillis)
                    put("lastSyncedAtMillis", d.lastSyncedAtMillis)
                }
            )
        }

        val historyArr = JSONArray()
        backup.locationHistory.forEach { h ->
            historyArr.put(
                JSONObject().apply {
                    put("deviceId", h.deviceId)
                    put("requestId", h.requestId)
                    put("latitude", h.latitude)
                    put("longitude", h.longitude)
                    put("accuracyMeters", h.accuracyMeters.toDouble())
                    h.satellitesUsed?.let { put("satellitesUsed", it) }
                    put("stage", h.stage)
                    put("fixTimestampMillis", h.fixTimestampMillis)
                    put("isLiveSession", h.isLiveSession)
                    put("updatedAtMillis", h.updatedAtMillis)
                }
            )
        }

        val logsArr = JSONArray()
        backup.requestLogs.forEach { entry ->
            logsArr.put(
                JSONObject().apply {
                    put("requesterId", entry.requesterId)
                    put("requesterName", entry.requesterName)
                    put("requestKind", entry.requestKind)
                    put("outcome", entry.outcome)
                    put("requestedAtMillis", entry.requestedAtMillis)
                }
            )
        }

        return JSONObject().apply {
            put("app", "Trovali")
            put("version", backup.version)
            put("exportedAtMillis", backup.exportedAtMillis)
            put("localProfile", profileObj)
            if (firebaseObj != null) put("firebaseConfig", firebaseObj)
            if (saObj != null) put("serviceAccountConfig", saObj)
            put("preferences", prefsObj)
            put("devices", devicesArr)
            put("locationHistory", historyArr)
            put("requestLogs", logsArr)
        }.toString()
    }

    internal fun deserializeFromJson(rawJson: String): Result<TrovaliConfigBackup> = runCatching {
        val root = JSONObject(rawJson)
        require(root.optString("app") == "Trovali") {
            "File di configurazione non appartenente a Trovali."
        }
        val version = root.optInt("version", 0)
        require(version == BACKUP_VERSION) {
            "Versione backup non supportata ($version)."
        }

        val profileObj = root.optJSONObject("localProfile")
            ?: throw IllegalArgumentException("Profilo dispositivo mancante nel backup.")
        val localId = profileObj.optString("installationId", "").trim()
        val deviceName = profileObj.optString("deviceName", "").trim()
        val qrSecret = profileObj.optString("qrSecret", "").trim()
        require(localId.isNotEmpty() && qrSecret.isNotEmpty()) {
            "Identità locale incompleta nel backup."
        }
        val profile = BackupLocalProfile(
            installationId = localId,
            deviceName = deviceName.ifBlank { "Dispositivo Trovali" },
            qrSecret = qrSecret,
            selfMembershipMode = SelfMembershipMode.fromStorage(profileObj.optString("selfMembershipMode")),
            localProfileVersion = maxOf(1L, profileObj.optLong("localProfileVersion", 1L))
        )

        val firebaseConfig = root.optJSONObject("firebaseConfig")?.let { fb ->
            val projectId = fb.optString("projectId", "").trim()
            val projectNumber = fb.optString("projectNumber", "").trim()
            val applicationId = fb.optString("applicationId", "").trim()
            val apiKey = fb.optString("apiKey", "").trim()
            if (projectId.isNotEmpty() && projectNumber.isNotEmpty() && applicationId.isNotEmpty() && apiKey.isNotEmpty()) {
                FirebaseClientConfig(
                    projectId = projectId,
                    projectNumber = projectNumber,
                    applicationId = applicationId,
                    apiKey = apiKey,
                    packageName = fb.optString("packageName", ""),
                    importedAtMillis = fb.optLong("importedAtMillis", System.currentTimeMillis())
                )
            } else {
                null
            }
        }

        val serviceAccountConfig = root.optJSONObject("serviceAccountConfig")?.let { sa ->
            val projectId = sa.optString("projectId", "").trim()
            val clientEmail = sa.optString("clientEmail", "").trim()
            val privateKeyPem = sa.optString("privateKeyPem", "").trim()
            if (projectId.isNotEmpty() && clientEmail.isNotEmpty() && privateKeyPem.contains("PRIVATE KEY")) {
                ServiceAccountConfig(
                    projectId = projectId,
                    clientEmail = clientEmail,
                    privateKeyPem = privateKeyPem,
                    tokenUri = sa.optString("tokenUri", "https://oauth2.googleapis.com/token")
                        .trim().ifEmpty { "https://oauth2.googleapis.com/token" },
                    privateKeyId = sa.optString("privateKeyId", "").trim(),
                    importedAtMillis = sa.optLong("importedAtMillis", System.currentTimeMillis())
                )
            } else {
                null
            }
        }

        val prefsObj = root.optJSONObject("preferences") ?: JSONObject()
        val preferences = BackupPreferences(
            fastTimeoutSec = prefsObj.optInt("fastTimeoutSec", 15).coerceIn(5, 45),
            preciseTimeoutSec = prefsObj.optInt("preciseTimeoutSec", 30).coerceIn(10, 90),
            maxAccuracyMeters = prefsObj.optInt("maxAccuracyMeters", 15).coerceIn(5, 200),
            minSatellites = prefsObj.optInt("minSatellites", 10).coerceIn(0, 15),
            stage2GpsOnly = prefsObj.optBoolean("stage2GpsOnly", false),
            settingsUpdatedAtMillis = prefsObj.optLong("settingsUpdatedAtMillis", 0L),
            mapLayerMode = MapLayerMode.fromStorage(prefsObj.optString("mapLayerMode")),
            customUpdateRepo = prefsObj.optString("customUpdateRepo", "").trim(),
            selectedDeviceId = prefsObj.optString("selectedDeviceId", "").trim().ifBlank { null },
            lastRequestLogViewedAtMillis = prefsObj.optLong("lastRequestLogViewedAtMillis", 0L)
        )

        val devicesArr = root.optJSONArray("devices") ?: JSONArray()
        val devices = mutableListOf<PairedDeviceEntity>()
        for (i in 0 until devicesArr.length()) {
            val item = devicesArr.optJSONObject(i) ?: continue
            val id = item.optString("installationId", "").trim()
            val name = item.optString("name", "").trim()
            if (id.isEmpty() || id == localId || name.isEmpty()) continue
            val lat = if (item.has("lastLatitude") && !item.isNull("lastLatitude")) item.optDouble("lastLatitude") else null
            val lon = if (item.has("lastLongitude") && !item.isNull("lastLongitude")) item.optDouble("lastLongitude") else null
            val hasCoords = lat != null && lon != null && !lat.isNaN() && !lon.isNaN()
            val restoredStatus = if (hasCoords) RequestStatus.PRECISE_RECEIVED.name else RequestStatus.IDLE.name
            devices += PairedDeviceEntity(
                installationId = id,
                name = name,
                fcmToken = item.optString("fcmToken", "").trim(),
                role = DeviceRole.fromStorage(item.optString("role")).storageValue,
                allowLocateMe = item.optBoolean("allowLocateMe", true),
                notifyOnRequest = item.optBoolean("notifyOnRequest", false),
                isBanned = item.optBoolean("isBanned", false),
                lastBlockedAttemptAtMillis = item.optLong("lastBlockedAttemptAtMillis", 0L),
                blockedAttemptCount = item.optInt("blockedAttemptCount", 0),
                lastLatitude = if (hasCoords) lat else null,
                lastLongitude = if (hasCoords) lon else null,
                lastAccuracyMeters = if (hasCoords && item.has("lastAccuracyMeters") && !item.isNull("lastAccuracyMeters")) {
                    item.optDouble("lastAccuracyMeters").toFloat()
                } else {
                    null
                },
                lastSatellitesUsed = if (hasCoords && item.has("lastSatellitesUsed") && !item.isNull("lastSatellitesUsed")) {
                    item.optInt("lastSatellitesUsed")
                } else {
                    null
                },
                lastStage = if (hasCoords && item.has("lastStage") && !item.isNull("lastStage")) {
                    item.optString("lastStage", "").ifBlank { null }
                } else {
                    null
                },
                lastFixTimestampMillis = if (hasCoords && item.has("lastFixTimestampMillis") && !item.isNull("lastFixTimestampMillis")) {
                    item.optLong("lastFixTimestampMillis")
                } else {
                    null
                },
                lastRequestStatus = restoredStatus,
                version = maxOf(1L, item.optLong("version", 1L)),
                isDeleted = item.optBoolean("isDeleted", false),
                updatedAtMillis = item.optLong("updatedAtMillis", System.currentTimeMillis()),
                lastSyncedAtMillis = item.optLong("lastSyncedAtMillis", 0L)
            )
        }

        val historyArr = root.optJSONArray("locationHistory") ?: JSONArray()
        val history = mutableListOf<LocationHistoryEntryEntity>()
        for (i in 0 until historyArr.length()) {
            val item = historyArr.optJSONObject(i) ?: continue
            val deviceId = item.optString("deviceId", "").trim()
            val requestId = item.optString("requestId", "").trim()
            if (deviceId.isEmpty() || requestId.isEmpty()) continue
            history += LocationHistoryEntryEntity(
                deviceId = deviceId,
                requestId = requestId,
                latitude = item.optDouble("latitude"),
                longitude = item.optDouble("longitude"),
                accuracyMeters = item.optDouble("accuracyMeters", 0.0).toFloat(),
                satellitesUsed = if (item.has("satellitesUsed") && !item.isNull("satellitesUsed")) {
                    item.optInt("satellitesUsed")
                } else {
                    null
                },
                stage = item.optString("stage", "PRECISE"),
                fixTimestampMillis = item.optLong("fixTimestampMillis", 0L),
                isLiveSession = item.optBoolean("isLiveSession", false),
                updatedAtMillis = item.optLong("updatedAtMillis", 0L)
            )
        }

        val logsArr = root.optJSONArray("requestLogs") ?: JSONArray()
        val requestLogs = mutableListOf<LocationRequestLogEntity>()
        for (i in 0 until logsArr.length()) {
            val item = logsArr.optJSONObject(i) ?: continue
            val reqName = item.optString("requesterName", "").trim().ifBlank { "Dispositivo" }
            requestLogs += LocationRequestLogEntity(
                requesterId = item.optString("requesterId", "").trim(),
                requesterName = reqName,
                requestKind = LocationRequestLogKind.fromStorage(item.optString("requestKind")).storageValue,
                outcome = LocationRequestLogOutcome.fromStorage(item.optString("outcome")).storageValue,
                requestedAtMillis = item.optLong("requestedAtMillis", 0L)
            )
        }

        TrovaliConfigBackup(
            version = version,
            exportedAtMillis = root.optLong("exportedAtMillis", System.currentTimeMillis()),
            localProfile = profile,
            firebaseConfig = firebaseConfig,
            serviceAccountConfig = serviceAccountConfig,
            preferences = preferences,
            devices = devices,
            locationHistory = history,
            requestLogs = requestLogs.sortedByDescending { it.requestedAtMillis }.take(20)
        )
    }

    private fun deflateBytes(input: ByteArray): ByteArray {
        val deflater = Deflater(Deflater.BEST_COMPRESSION)
        deflater.setInput(input)
        deflater.finish()
        val out = ByteArrayOutputStream(input.size)
        val buffer = ByteArray(1024)
        while (!deflater.finished()) {
            val count = deflater.deflate(buffer)
            if (count > 0) out.write(buffer, 0, count)
        }
        deflater.end()
        return out.toByteArray()
    }

    private fun inflateBytes(input: ByteArray): ByteArray {
        val inflater = Inflater()
        inflater.setInput(input)
        val out = ByteArrayOutputStream(input.size * 2)
        val buffer = ByteArray(1024)
        var total = 0
        while (!inflater.finished()) {
            val count = inflater.inflate(buffer)
            if (count > 0) {
                total += count
                require(total <= MAX_DECOMPRESSED_BYTES) {
                    "Backup troppo grande o non valido."
                }
                out.write(buffer, 0, count)
            } else if (inflater.needsInput() || inflater.needsDictionary()) {
                break
            }
        }
        inflater.end()
        return out.toByteArray()
    }
}
