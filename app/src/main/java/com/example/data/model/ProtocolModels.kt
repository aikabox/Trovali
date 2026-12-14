package com.example.data.model

import org.json.JSONArray
import org.json.JSONObject

object LocationProtocol {
    const val VERSION = "1"
    const val TYPE_REQUEST = "LOC_REQUEST"
    const val TYPE_RESPONSE = "LOC_RESPONSE"
    const val TYPE_ONLINE_WATCH = "ONLINE_WATCH"
    const val TYPE_TRACK_START = "TRACK_START"
    const val TYPE_TRACK_UPDATE = "TRACK_UPDATE"
    const val TYPE_TRACK_STOP = "TRACK_STOP"
    const val TYPE_TRACK_STOPPED = "TRACK_STOPPED"

    const val TYPE_SYNC_UPSERT = "SYNC_UPSERT"
    const val TYPE_SYNC_DELETE = "SYNC_DELETE"
    const val TYPE_SYNC_REQUEST = "SYNC_REQUEST"
    const val TYPE_SYNC_SNAPSHOT = "SYNC_SNAPSHOT"
    const val TYPE_SYNC_SETTINGS = "SYNC_SETTINGS"
    const val TYPE_DEVICE_ANNOUNCE = "DEVICE_ANNOUNCE"

    // v1.9.0 role-based pairing & zero-trust sync types
    const val TYPE_QR_PAIR_LINK = "QR_PAIR_LINK"
    const val TYPE_PAIR_REQUEST = "PAIR_REQUEST"
    const val TYPE_FAMILY_SNAPSHOT = "FAMILY_SNAPSHOT"
    const val TYPE_FAMILY_INTRODUCE = "FAMILY_INTRODUCE"
    const val TYPE_SELF_PROFILE_UPDATE = "SELF_PROFILE_UPDATE"
    const val TYPE_NETWORK_BAN_PEER = "NETWORK_BAN_PEER"

    const val ERROR_CODE_ACCESS_DENIED = "ACCESS_DENIED"

    const val STAGE_FAST = "FAST"
    const val STAGE_FAST_CACHED = "FAST_CACHED"
    const val STAGE_FAST_TIMEOUT = "FAST_TIMEOUT"
    const val STAGE_FAST_CACHED_TIMEOUT = "FAST_CACHED_TIMEOUT"
    const val STAGE_PRECISE = "PRECISE"
    const val STAGE_PRECISE_TIMEOUT = "PRECISE_TIMEOUT"
    const val STAGE_SKIPPED = "STAGE2_SKIPPED"
    const val STAGE_ERROR = "ERROR"

    const val KEY_VERSION = "v"
    const val KEY_TYPE = "type"
    const val KEY_REQUEST_ID = "requestId"
    const val KEY_REQUESTER_ID = "requesterId"
    const val KEY_REQUESTER_NAME = "requesterName"
    const val KEY_REPLY_TO_TOKEN = "replyToToken"
    const val KEY_SENT_AT = "sentAt"
    const val KEY_FAST_TIMEOUT_SEC = "fastTimeoutSec"
    const val KEY_PRECISE_TIMEOUT_SEC = "preciseTimeoutSec"
    const val KEY_MAX_ACCURACY_METERS = "maxAccuracyMeters"
    const val KEY_MIN_SATELLITES = "minSatellites"
    const val KEY_STAGE2_GPS_ONLY = "stage2GpsOnly"
    const val KEY_ONLINE_WATCH = "onlineWatch"
    const val KEY_EXPIRES_AT = "expiresAt"
    const val KEY_DURATION_SEC = "durationSec"
    const val KEY_INTERVAL_SEC = "intervalSec"
    const val KEY_REMAINING_SEC = "remainingSec"

    const val KEY_RESPONDER_ID = "responderId"
    const val KEY_RESPONDER_TOKEN = "responderToken"
    const val KEY_STAGE = "stage"
    const val KEY_IS_FINAL = "isFinal"
    const val KEY_LATITUDE = "latitude"
    const val KEY_LONGITUDE = "longitude"
    const val KEY_ACCURACY_METERS = "accuracyMeters"
    const val KEY_SATELLITES_USED = "satellitesUsed"
    const val KEY_FIX_TIMESTAMP = "fixTimestamp"
    const val KEY_ERROR_CODE = "errorCode"
    const val KEY_ERROR_MESSAGE = "errorMessage"

    // Sync keys
    const val KEY_OP_ID = "opId"
    const val KEY_ORIGIN_ID = "originId"
    const val KEY_ORIGIN_NAME = "originName"
    const val KEY_ORIGIN_TOKEN = "originToken"
    const val KEY_ORIGIN_VERSION = "originVersion"
    const val KEY_TARGET_ID = "targetId"
    const val KEY_TARGET_NAME = "targetName"
    const val KEY_TARGET_TOKEN = "targetToken"
    const val KEY_TARGET_VERSION = "targetVersion"
    const val KEY_UPDATED_AT = "updatedAt"
    const val KEY_SNAPSHOT_ID = "snapshotId"
    const val KEY_CHUNK_INDEX = "chunkIndex"
    const val KEY_CHUNK_TOTAL = "chunkTotal"
    const val KEY_ITEMS = "items"
    const val KEY_APP_VERSION_CODE = "appVerCode"
    const val KEY_APP_VERSION_NAME = "appVerName"
    const val KEY_QR_SECRET = "qrSecret"
    const val KEY_TARGET_QR_SECRET = "targetQrSecret"
    const val KEY_ROLE = "role"
    const val KEY_NFC_TOKEN = "nfcToken"
}

enum class RequestStatus {
    IDLE,
    PENDING,
    FAST_RECEIVED,
    PRECISE_RECEIVED,
    ERROR
}

data class QrRegistrationPayload(
    val version: Int = 2,
    val installationId: String,
    val name: String,
    val fcmToken: String,
    val qrSecret: String = ""
) {
    fun toJson(): String = JSONObject().apply {
        put("v", version)
        put("id", installationId)
        put("name", name)
        put("token", fcmToken)
        if (qrSecret.isNotBlank()) {
            put("secret", qrSecret)
        }
    }.toString()

    companion object {
        fun fromJson(raw: String): Result<QrRegistrationPayload> = runCatching {
            val trimmed = raw.trim()
            val obj = JSONObject(trimmed)
            require(!obj.has("private_key") && !obj.has("client_email")) {
                "QR non valido: contiene dati riservati non consentiti."
            }
            val version = obj.optInt("v", 1)
            val id = obj.optString("id", "").trim()
            val name = obj.optString("name", "").trim()
            val token = obj.optString("token", "").trim()
            val secret = obj.optString("secret", "").trim()
            require(id.isNotEmpty()) { "Identificativo dispositivo mancante nel QR." }
            require(name.isNotEmpty()) { "Nome dispositivo mancante nel QR." }
            require(token.isNotEmpty()) { "Token FCM mancante nel QR." }
            QrRegistrationPayload(
                version = version,
                installationId = id,
                name = name,
                fcmToken = token,
                qrSecret = secret
            )
        }
    }
}

data class LocationRequestPayload(
    val requestId: String,
    val requesterId: String,
    val requesterName: String,
    val replyToToken: String,
    val sentAtMillis: Long,
    val fastTimeoutSec: Int? = null,
    val preciseTimeoutSec: Int? = null,
    val maxAccuracyMeters: Int? = null,
    val minSatellites: Int? = null,
    val stage2GpsOnly: Boolean? = null,
    val onlineWatch: Boolean = false,
    val expiresAtMillis: Long? = null
) {
    fun toFcmDataMap(messageType: String = LocationProtocol.TYPE_REQUEST): Map<String, String> = buildMap {
        put(LocationProtocol.KEY_VERSION, LocationProtocol.VERSION)
        put(LocationProtocol.KEY_TYPE, messageType)
        put(LocationProtocol.KEY_REQUEST_ID, requestId)
        put(LocationProtocol.KEY_REQUESTER_ID, requesterId)
        put(LocationProtocol.KEY_REQUESTER_NAME, requesterName)
        put(LocationProtocol.KEY_REPLY_TO_TOKEN, replyToToken)
        put(LocationProtocol.KEY_SENT_AT, sentAtMillis.toString())
        fastTimeoutSec?.let { put(LocationProtocol.KEY_FAST_TIMEOUT_SEC, it.toString()) }
        preciseTimeoutSec?.let { put(LocationProtocol.KEY_PRECISE_TIMEOUT_SEC, it.toString()) }
        maxAccuracyMeters?.let { put(LocationProtocol.KEY_MAX_ACCURACY_METERS, it.toString()) }
        minSatellites?.let { put(LocationProtocol.KEY_MIN_SATELLITES, it.toString()) }
        stage2GpsOnly?.let { put(LocationProtocol.KEY_STAGE2_GPS_ONLY, it.toString()) }
        if (onlineWatch) put(LocationProtocol.KEY_ONLINE_WATCH, "true")
        expiresAtMillis?.let { put(LocationProtocol.KEY_EXPIRES_AT, it.toString()) }
    }

    companion object {
        fun fromFcmDataMap(data: Map<String, String>): LocationRequestPayload? {
            val requestId = data[LocationProtocol.KEY_REQUEST_ID]?.takeIf { it.isNotBlank() } ?: return null
            val replyToToken = data[LocationProtocol.KEY_REPLY_TO_TOKEN]?.takeIf { it.isNotBlank() } ?: return null
            return LocationRequestPayload(
                requestId = requestId,
                requesterId = data[LocationProtocol.KEY_REQUESTER_ID].orEmpty(),
                requesterName = data[LocationProtocol.KEY_REQUESTER_NAME].orEmpty(),
                replyToToken = replyToToken,
                sentAtMillis = data[LocationProtocol.KEY_SENT_AT]?.toLongOrNull() ?: System.currentTimeMillis(),
                fastTimeoutSec = data[LocationProtocol.KEY_FAST_TIMEOUT_SEC]?.toIntOrNull(),
                preciseTimeoutSec = data[LocationProtocol.KEY_PRECISE_TIMEOUT_SEC]?.toIntOrNull(),
                maxAccuracyMeters = data[LocationProtocol.KEY_MAX_ACCURACY_METERS]?.toIntOrNull(),
                minSatellites = data[LocationProtocol.KEY_MIN_SATELLITES]?.toIntOrNull(),
                stage2GpsOnly = data[LocationProtocol.KEY_STAGE2_GPS_ONLY]?.toBooleanStrictOrNull(),
                onlineWatch = data[LocationProtocol.KEY_ONLINE_WATCH]?.toBooleanStrictOrNull() ?: false,
                expiresAtMillis = data[LocationProtocol.KEY_EXPIRES_AT]?.toLongOrNull()
            )
        }
    }
}

data class LocationResponsePayload(
    val requestId: String,
    val responderId: String,
    val responderToken: String,
    val stage: String,
    val isFinal: Boolean,
    val latitude: Double? = null,
    val longitude: Double? = null,
    val accuracyMeters: Float? = null,
    val satellitesUsed: Int? = null,
    val fixTimestampMillis: Long? = null,
    val errorCode: String? = null,
    val errorMessage: String? = null,
    val onlineWatch: Boolean = false
) {
    fun toFcmDataMap(): Map<String, String> = buildMap {
        put(LocationProtocol.KEY_VERSION, LocationProtocol.VERSION)
        put(LocationProtocol.KEY_TYPE, LocationProtocol.TYPE_RESPONSE)
        put(LocationProtocol.KEY_REQUEST_ID, requestId)
        put(LocationProtocol.KEY_RESPONDER_ID, responderId)
        put(LocationProtocol.KEY_RESPONDER_TOKEN, responderToken)
        put(LocationProtocol.KEY_STAGE, stage)
        put(LocationProtocol.KEY_IS_FINAL, isFinal.toString())
        latitude?.let { put(LocationProtocol.KEY_LATITUDE, it.toString()) }
        longitude?.let { put(LocationProtocol.KEY_LONGITUDE, it.toString()) }
        accuracyMeters?.let { put(LocationProtocol.KEY_ACCURACY_METERS, it.toString()) }
        satellitesUsed?.let { put(LocationProtocol.KEY_SATELLITES_USED, it.toString()) }
        fixTimestampMillis?.let { put(LocationProtocol.KEY_FIX_TIMESTAMP, it.toString()) }
        errorCode?.let { put(LocationProtocol.KEY_ERROR_CODE, it) }
        errorMessage?.let { put(LocationProtocol.KEY_ERROR_MESSAGE, it) }
        if (onlineWatch) put(LocationProtocol.KEY_ONLINE_WATCH, "true")
    }

    companion object {
        fun fromFcmDataMap(data: Map<String, String>): LocationResponsePayload? {
            val requestId = data[LocationProtocol.KEY_REQUEST_ID]?.takeIf { it.isNotBlank() } ?: return null
            val responderId = data[LocationProtocol.KEY_RESPONDER_ID]?.takeIf { it.isNotBlank() } ?: return null
            val stage = data[LocationProtocol.KEY_STAGE] ?: LocationProtocol.STAGE_ERROR
            return LocationResponsePayload(
                requestId = requestId,
                responderId = responderId,
                responderToken = data[LocationProtocol.KEY_RESPONDER_TOKEN].orEmpty(),
                stage = stage,
                isFinal = data[LocationProtocol.KEY_IS_FINAL]?.toBooleanStrictOrNull() ?: true,
                latitude = data[LocationProtocol.KEY_LATITUDE]?.toDoubleOrNull(),
                longitude = data[LocationProtocol.KEY_LONGITUDE]?.toDoubleOrNull(),
                accuracyMeters = data[LocationProtocol.KEY_ACCURACY_METERS]?.toFloatOrNull(),
                satellitesUsed = data[LocationProtocol.KEY_SATELLITES_USED]?.toIntOrNull(),
                fixTimestampMillis = data[LocationProtocol.KEY_FIX_TIMESTAMP]?.toLongOrNull(),
                errorCode = data[LocationProtocol.KEY_ERROR_CODE],
                errorMessage = data[LocationProtocol.KEY_ERROR_MESSAGE],
                onlineWatch = data[LocationProtocol.KEY_ONLINE_WATCH]?.toBooleanStrictOrNull() ?: false
            )
        }
    }
}

data class TrackStartPayload(
    val sessionId: String,
    val requesterId: String,
    val requesterName: String,
    val replyToToken: String,
    val sentAtMillis: Long,
    val durationSec: Int = 60,
    val intervalSec: Int = 12
) {
    fun toFcmDataMap(): Map<String, String> = mapOf(
        LocationProtocol.KEY_VERSION to LocationProtocol.VERSION,
        LocationProtocol.KEY_TYPE to LocationProtocol.TYPE_TRACK_START,
        LocationProtocol.KEY_REQUEST_ID to sessionId,
        LocationProtocol.KEY_REQUESTER_ID to requesterId,
        LocationProtocol.KEY_REQUESTER_NAME to requesterName,
        LocationProtocol.KEY_REPLY_TO_TOKEN to replyToToken,
        LocationProtocol.KEY_SENT_AT to sentAtMillis.toString(),
        LocationProtocol.KEY_DURATION_SEC to durationSec.toString(),
        LocationProtocol.KEY_INTERVAL_SEC to intervalSec.toString()
    )

    companion object {
        fun fromFcmDataMap(data: Map<String, String>): TrackStartPayload? {
            val sessionId = data[LocationProtocol.KEY_REQUEST_ID]?.takeIf { it.isNotBlank() } ?: return null
            val replyToToken = data[LocationProtocol.KEY_REPLY_TO_TOKEN]?.takeIf { it.isNotBlank() } ?: return null
            return TrackStartPayload(
                sessionId = sessionId,
                requesterId = data[LocationProtocol.KEY_REQUESTER_ID].orEmpty(),
                requesterName = data[LocationProtocol.KEY_REQUESTER_NAME].orEmpty(),
                replyToToken = replyToToken,
                sentAtMillis = data[LocationProtocol.KEY_SENT_AT]?.toLongOrNull() ?: System.currentTimeMillis(),
                durationSec = (data[LocationProtocol.KEY_DURATION_SEC]?.toIntOrNull() ?: 60).coerceIn(15, 120),
                intervalSec = (data[LocationProtocol.KEY_INTERVAL_SEC]?.toIntOrNull() ?: 12).coerceIn(5, 30)
            )
        }
    }
}

data class TrackUpdatePayload(
    val sessionId: String,
    val responderId: String,
    val responderToken: String,
    val latitude: Double,
    val longitude: Double,
    val accuracyMeters: Float,
    val satellitesUsed: Int? = null,
    val fixTimestampMillis: Long,
    val remainingSec: Int
) {
    fun toFcmDataMap(): Map<String, String> = buildMap {
        put(LocationProtocol.KEY_VERSION, LocationProtocol.VERSION)
        put(LocationProtocol.KEY_TYPE, LocationProtocol.TYPE_TRACK_UPDATE)
        put(LocationProtocol.KEY_REQUEST_ID, sessionId)
        put(LocationProtocol.KEY_RESPONDER_ID, responderId)
        put(LocationProtocol.KEY_RESPONDER_TOKEN, responderToken)
        put(LocationProtocol.KEY_LATITUDE, latitude.toString())
        put(LocationProtocol.KEY_LONGITUDE, longitude.toString())
        put(LocationProtocol.KEY_ACCURACY_METERS, accuracyMeters.toString())
        satellitesUsed?.let { put(LocationProtocol.KEY_SATELLITES_USED, it.toString()) }
        put(LocationProtocol.KEY_FIX_TIMESTAMP, fixTimestampMillis.toString())
        put(LocationProtocol.KEY_REMAINING_SEC, remainingSec.toString())
    }

    companion object {
        fun fromFcmDataMap(data: Map<String, String>): TrackUpdatePayload? {
            val sessionId = data[LocationProtocol.KEY_REQUEST_ID]?.takeIf { it.isNotBlank() } ?: return null
            val responderId = data[LocationProtocol.KEY_RESPONDER_ID]?.takeIf { it.isNotBlank() } ?: return null
            val lat = data[LocationProtocol.KEY_LATITUDE]?.toDoubleOrNull() ?: return null
            val lon = data[LocationProtocol.KEY_LONGITUDE]?.toDoubleOrNull() ?: return null
            return TrackUpdatePayload(
                sessionId = sessionId,
                responderId = responderId,
                responderToken = data[LocationProtocol.KEY_RESPONDER_TOKEN].orEmpty(),
                latitude = lat,
                longitude = lon,
                accuracyMeters = data[LocationProtocol.KEY_ACCURACY_METERS]?.toFloatOrNull() ?: 0f,
                satellitesUsed = data[LocationProtocol.KEY_SATELLITES_USED]?.toIntOrNull(),
                fixTimestampMillis = data[LocationProtocol.KEY_FIX_TIMESTAMP]?.toLongOrNull() ?: System.currentTimeMillis(),
                remainingSec = (data[LocationProtocol.KEY_REMAINING_SEC]?.toIntOrNull() ?: 0).coerceAtLeast(0)
            )
        }
    }
}

data class TrackStopPayload(
    val sessionId: String,
    val originId: String
) {
    fun toFcmDataMap(): Map<String, String> = mapOf(
        LocationProtocol.KEY_VERSION to LocationProtocol.VERSION,
        LocationProtocol.KEY_TYPE to LocationProtocol.TYPE_TRACK_STOP,
        LocationProtocol.KEY_REQUEST_ID to sessionId,
        LocationProtocol.KEY_ORIGIN_ID to originId
    )

    companion object {
        fun fromFcmDataMap(data: Map<String, String>): TrackStopPayload? {
            val sessionId = data[LocationProtocol.KEY_REQUEST_ID]?.takeIf { it.isNotBlank() } ?: return null
            return TrackStopPayload(
                sessionId = sessionId,
                originId = data[LocationProtocol.KEY_ORIGIN_ID].orEmpty()
            )
        }
    }
}

data class TrackStoppedPayload(
    val sessionId: String,
    val responderId: String,
    val responderToken: String,
    val reason: String? = null
) {
    fun toFcmDataMap(): Map<String, String> = buildMap {
        put(LocationProtocol.KEY_VERSION, LocationProtocol.VERSION)
        put(LocationProtocol.KEY_TYPE, LocationProtocol.TYPE_TRACK_STOPPED)
        put(LocationProtocol.KEY_REQUEST_ID, sessionId)
        put(LocationProtocol.KEY_RESPONDER_ID, responderId)
        put(LocationProtocol.KEY_RESPONDER_TOKEN, responderToken)
        reason?.takeIf { it.isNotBlank() }?.let { put(LocationProtocol.KEY_ERROR_CODE, it) }
    }

    companion object {
        fun fromFcmDataMap(data: Map<String, String>): TrackStoppedPayload? {
            val sessionId = data[LocationProtocol.KEY_REQUEST_ID]?.takeIf { it.isNotBlank() } ?: return null
            val responderId = data[LocationProtocol.KEY_RESPONDER_ID]?.takeIf { it.isNotBlank() } ?: return null
            return TrackStoppedPayload(
                sessionId = sessionId,
                responderId = responderId,
                responderToken = data[LocationProtocol.KEY_RESPONDER_TOKEN].orEmpty(),
                reason = data[LocationProtocol.KEY_ERROR_CODE]
            )
        }
    }
}

data class SyncDeviceRecord(
    val installationId: String,
    val name: String,
    val fcmToken: String,
    val version: Long,
    val isDeleted: Boolean,
    val updatedAtMillis: Long,
    val role: String = DeviceRole.FAMILY.storageValue,
    val isBanned: Boolean = false
) {
    fun toCompactJsonObject(): JSONObject = JSONObject().apply {
        put("i", installationId)
        put("n", name)
        put("t", fcmToken)
        put("v", version)
        put("d", if (isDeleted) 1 else 0)
        put("u", updatedAtMillis)
        put("r", role)
        if (isBanned) put("b", 1)
    }

    companion object {
        fun fromCompactJsonObject(obj: JSONObject): SyncDeviceRecord? {
            val id = obj.optString("i", "").trim()
            if (id.isEmpty()) return null
            val rawRole = obj.optString("r", DeviceRole.FAMILY.storageValue)
            return SyncDeviceRecord(
                installationId = id,
                name = obj.optString("n", ""),
                fcmToken = obj.optString("t", ""),
                version = obj.optLong("v", 1L),
                isDeleted = obj.optInt("d", 0) == 1,
                updatedAtMillis = obj.optLong("u", 0L),
                role = DeviceRole.fromStorage(rawRole).storageValue,
                isBanned = obj.optInt("b", 0) == 1
            )
        }
    }
}

data class SyncUpsertPayload(
    val opId: String,
    val originId: String,
    val originName: String,
    val originToken: String,
    val originVersion: Long,
    val targetId: String,
    val targetName: String,
    val targetToken: String,
    val targetVersion: Long,
    val updatedAtMillis: Long
) {
    fun toFcmDataMap(): Map<String, String> = mapOf(
        LocationProtocol.KEY_VERSION to LocationProtocol.VERSION,
        LocationProtocol.KEY_TYPE to LocationProtocol.TYPE_SYNC_UPSERT,
        LocationProtocol.KEY_OP_ID to opId,
        LocationProtocol.KEY_ORIGIN_ID to originId,
        LocationProtocol.KEY_ORIGIN_NAME to originName,
        LocationProtocol.KEY_ORIGIN_TOKEN to originToken,
        LocationProtocol.KEY_ORIGIN_VERSION to originVersion.toString(),
        LocationProtocol.KEY_TARGET_ID to targetId,
        LocationProtocol.KEY_TARGET_NAME to targetName,
        LocationProtocol.KEY_TARGET_TOKEN to targetToken,
        LocationProtocol.KEY_TARGET_VERSION to targetVersion.toString(),
        LocationProtocol.KEY_UPDATED_AT to updatedAtMillis.toString()
    )

    companion object {
        fun fromFcmDataMap(data: Map<String, String>): SyncUpsertPayload? {
            val opId = data[LocationProtocol.KEY_OP_ID]?.takeIf { it.isNotBlank() } ?: return null
            val targetId = data[LocationProtocol.KEY_TARGET_ID]?.takeIf { it.isNotBlank() } ?: return null
            val targetName = data[LocationProtocol.KEY_TARGET_NAME]?.takeIf { it.isNotBlank() } ?: return null
            val targetToken = data[LocationProtocol.KEY_TARGET_TOKEN]?.takeIf { it.isNotBlank() } ?: return null
            return SyncUpsertPayload(
                opId = opId,
                originId = data[LocationProtocol.KEY_ORIGIN_ID].orEmpty(),
                originName = data[LocationProtocol.KEY_ORIGIN_NAME].orEmpty(),
                originToken = data[LocationProtocol.KEY_ORIGIN_TOKEN].orEmpty(),
                originVersion = data[LocationProtocol.KEY_ORIGIN_VERSION]?.toLongOrNull() ?: 1L,
                targetId = targetId,
                targetName = targetName,
                targetToken = targetToken,
                targetVersion = data[LocationProtocol.KEY_TARGET_VERSION]?.toLongOrNull() ?: 1L,
                updatedAtMillis = data[LocationProtocol.KEY_UPDATED_AT]?.toLongOrNull() ?: System.currentTimeMillis()
            )
        }
    }
}

data class SyncDeletePayload(
    val opId: String,
    val originId: String,
    val originName: String,
    val originToken: String,
    val originVersion: Long,
    val targetId: String,
    val targetVersion: Long,
    val updatedAtMillis: Long
) {
    fun toFcmDataMap(): Map<String, String> = mapOf(
        LocationProtocol.KEY_VERSION to LocationProtocol.VERSION,
        LocationProtocol.KEY_TYPE to LocationProtocol.TYPE_SYNC_DELETE,
        LocationProtocol.KEY_OP_ID to opId,
        LocationProtocol.KEY_ORIGIN_ID to originId,
        LocationProtocol.KEY_ORIGIN_NAME to originName,
        LocationProtocol.KEY_ORIGIN_TOKEN to originToken,
        LocationProtocol.KEY_ORIGIN_VERSION to originVersion.toString(),
        LocationProtocol.KEY_TARGET_ID to targetId,
        LocationProtocol.KEY_TARGET_VERSION to targetVersion.toString(),
        LocationProtocol.KEY_UPDATED_AT to updatedAtMillis.toString()
    )

    companion object {
        fun fromFcmDataMap(data: Map<String, String>): SyncDeletePayload? {
            val opId = data[LocationProtocol.KEY_OP_ID]?.takeIf { it.isNotBlank() } ?: return null
            val targetId = data[LocationProtocol.KEY_TARGET_ID]?.takeIf { it.isNotBlank() } ?: return null
            return SyncDeletePayload(
                opId = opId,
                originId = data[LocationProtocol.KEY_ORIGIN_ID].orEmpty(),
                originName = data[LocationProtocol.KEY_ORIGIN_NAME].orEmpty(),
                originToken = data[LocationProtocol.KEY_ORIGIN_TOKEN].orEmpty(),
                originVersion = data[LocationProtocol.KEY_ORIGIN_VERSION]?.toLongOrNull() ?: 1L,
                targetId = targetId,
                targetVersion = data[LocationProtocol.KEY_TARGET_VERSION]?.toLongOrNull() ?: 1L,
                updatedAtMillis = data[LocationProtocol.KEY_UPDATED_AT]?.toLongOrNull() ?: System.currentTimeMillis()
            )
        }
    }
}

data class SyncRequestPayload(
    val opId: String,
    val requesterId: String,
    val requesterName: String,
    val requesterToken: String,
    val requesterVersion: Long,
    val sentAtMillis: Long
) {
    fun toFcmDataMap(): Map<String, String> = mapOf(
        LocationProtocol.KEY_VERSION to LocationProtocol.VERSION,
        LocationProtocol.KEY_TYPE to LocationProtocol.TYPE_SYNC_REQUEST,
        LocationProtocol.KEY_OP_ID to opId,
        LocationProtocol.KEY_REQUESTER_ID to requesterId,
        LocationProtocol.KEY_REQUESTER_NAME to requesterName,
        LocationProtocol.KEY_REPLY_TO_TOKEN to requesterToken,
        LocationProtocol.KEY_ORIGIN_VERSION to requesterVersion.toString(),
        LocationProtocol.KEY_SENT_AT to sentAtMillis.toString()
    )

    companion object {
        fun fromFcmDataMap(data: Map<String, String>): SyncRequestPayload? {
            val opId = data[LocationProtocol.KEY_OP_ID]?.takeIf { it.isNotBlank() } ?: return null
            val requesterId = data[LocationProtocol.KEY_REQUESTER_ID]?.takeIf { it.isNotBlank() } ?: return null
            val requesterToken = data[LocationProtocol.KEY_REPLY_TO_TOKEN]?.takeIf { it.isNotBlank() } ?: return null
            return SyncRequestPayload(
                opId = opId,
                requesterId = requesterId,
                requesterName = data[LocationProtocol.KEY_REQUESTER_NAME].orEmpty(),
                requesterToken = requesterToken,
                requesterVersion = data[LocationProtocol.KEY_ORIGIN_VERSION]?.toLongOrNull() ?: 1L,
                sentAtMillis = data[LocationProtocol.KEY_SENT_AT]?.toLongOrNull() ?: System.currentTimeMillis()
            )
        }
    }
}

data class SyncSnapshotPayload(
    val opId: String,
    val snapshotId: String,
    val chunkIndex: Int,
    val chunkTotal: Int,
    val originId: String,
    val originName: String,
    val originToken: String,
    val originVersion: Long,
    val items: List<SyncDeviceRecord>
) {
    fun toFcmDataMap(): Map<String, String> {
        val array = JSONArray()
        items.forEach { array.put(it.toCompactJsonObject()) }
        return mapOf(
            LocationProtocol.KEY_VERSION to LocationProtocol.VERSION,
            LocationProtocol.KEY_TYPE to LocationProtocol.TYPE_SYNC_SNAPSHOT,
            LocationProtocol.KEY_OP_ID to opId,
            LocationProtocol.KEY_SNAPSHOT_ID to snapshotId,
            LocationProtocol.KEY_CHUNK_INDEX to chunkIndex.toString(),
            LocationProtocol.KEY_CHUNK_TOTAL to chunkTotal.toString(),
            LocationProtocol.KEY_ORIGIN_ID to originId,
            LocationProtocol.KEY_ORIGIN_NAME to originName,
            LocationProtocol.KEY_ORIGIN_TOKEN to originToken,
            LocationProtocol.KEY_ORIGIN_VERSION to originVersion.toString(),
            LocationProtocol.KEY_ITEMS to array.toString()
        )
    }

    companion object {
        fun fromFcmDataMap(data: Map<String, String>): SyncSnapshotPayload? {
            val opId = data[LocationProtocol.KEY_OP_ID]?.takeIf { it.isNotBlank() } ?: return null
            val snapshotId = data[LocationProtocol.KEY_SNAPSHOT_ID]?.takeIf { it.isNotBlank() } ?: return null
            val itemsRaw = data[LocationProtocol.KEY_ITEMS] ?: "[]"
            val parsedItems = runCatching {
                val arr = JSONArray(itemsRaw)
                buildList {
                    for (i in 0 until arr.length()) {
                        arr.optJSONObject(i)?.let { obj ->
                            SyncDeviceRecord.fromCompactJsonObject(obj)?.let { add(it) }
                        }
                    }
                }
            }.getOrDefault(emptyList())

            return SyncSnapshotPayload(
                opId = opId,
                snapshotId = snapshotId,
                chunkIndex = data[LocationProtocol.KEY_CHUNK_INDEX]?.toIntOrNull() ?: 0,
                chunkTotal = data[LocationProtocol.KEY_CHUNK_TOTAL]?.toIntOrNull() ?: 1,
                originId = data[LocationProtocol.KEY_ORIGIN_ID].orEmpty(),
                originName = data[LocationProtocol.KEY_ORIGIN_NAME].orEmpty(),
                originToken = data[LocationProtocol.KEY_ORIGIN_TOKEN].orEmpty(),
                originVersion = data[LocationProtocol.KEY_ORIGIN_VERSION]?.toLongOrNull() ?: 1L,
                items = parsedItems
            )
        }
    }
}

data class SyncSettingsPayload(
    val opId: String,
    val originId: String,
    val originName: String,
    val originToken: String,
    val originVersion: Long,
    val fastTimeoutSec: Int,
    val preciseTimeoutSec: Int,
    val maxAccuracyMeters: Int,
    val minSatellites: Int,
    val stage2GpsOnly: Boolean,
    val updatedAtMillis: Long
) {
    fun toFcmDataMap(): Map<String, String> = mapOf(
        LocationProtocol.KEY_VERSION to LocationProtocol.VERSION,
        LocationProtocol.KEY_TYPE to LocationProtocol.TYPE_SYNC_SETTINGS,
        LocationProtocol.KEY_OP_ID to opId,
        LocationProtocol.KEY_ORIGIN_ID to originId,
        LocationProtocol.KEY_ORIGIN_NAME to originName,
        LocationProtocol.KEY_ORIGIN_TOKEN to originToken,
        LocationProtocol.KEY_ORIGIN_VERSION to originVersion.toString(),
        LocationProtocol.KEY_FAST_TIMEOUT_SEC to fastTimeoutSec.toString(),
        LocationProtocol.KEY_PRECISE_TIMEOUT_SEC to preciseTimeoutSec.toString(),
        LocationProtocol.KEY_MAX_ACCURACY_METERS to maxAccuracyMeters.toString(),
        LocationProtocol.KEY_MIN_SATELLITES to minSatellites.toString(),
        LocationProtocol.KEY_STAGE2_GPS_ONLY to stage2GpsOnly.toString(),
        LocationProtocol.KEY_UPDATED_AT to updatedAtMillis.toString()
    )

    companion object {
        fun fromFcmDataMap(data: Map<String, String>): SyncSettingsPayload? {
            val opId = data[LocationProtocol.KEY_OP_ID]?.takeIf { it.isNotBlank() } ?: return null
            val fast = data[LocationProtocol.KEY_FAST_TIMEOUT_SEC]?.toIntOrNull() ?: return null
            val precise = data[LocationProtocol.KEY_PRECISE_TIMEOUT_SEC]?.toIntOrNull() ?: return null
            val maxAcc = data[LocationProtocol.KEY_MAX_ACCURACY_METERS]?.toIntOrNull() ?: return null
            val minSats = data[LocationProtocol.KEY_MIN_SATELLITES]?.toIntOrNull() ?: return null
            val gpsOnly = data[LocationProtocol.KEY_STAGE2_GPS_ONLY]?.toBooleanStrictOrNull() ?: false
            return SyncSettingsPayload(
                opId = opId,
                originId = data[LocationProtocol.KEY_ORIGIN_ID].orEmpty(),
                originName = data[LocationProtocol.KEY_ORIGIN_NAME].orEmpty(),
                originToken = data[LocationProtocol.KEY_ORIGIN_TOKEN].orEmpty(),
                originVersion = data[LocationProtocol.KEY_ORIGIN_VERSION]?.toLongOrNull() ?: 1L,
                fastTimeoutSec = fast,
                preciseTimeoutSec = precise,
                maxAccuracyMeters = maxAcc,
                minSatellites = minSats,
                stage2GpsOnly = gpsOnly,
                updatedAtMillis = data[LocationProtocol.KEY_UPDATED_AT]?.toLongOrNull() ?: System.currentTimeMillis()
            )
        }
    }
}

data class QrPairLinkPayload(
    val opId: String,
    val originId: String,
    val originName: String,
    val originToken: String,
    val originVersion: Long,
    val targetId: String,
    val targetQrSecret: String,
    val assignedRole: String,
    val updatedAtMillis: Long
) {
    fun toFcmDataMap(): Map<String, String> = mapOf(
        LocationProtocol.KEY_VERSION to LocationProtocol.VERSION,
        LocationProtocol.KEY_TYPE to LocationProtocol.TYPE_QR_PAIR_LINK,
        LocationProtocol.KEY_OP_ID to opId,
        LocationProtocol.KEY_ORIGIN_ID to originId,
        LocationProtocol.KEY_ORIGIN_NAME to originName,
        LocationProtocol.KEY_ORIGIN_TOKEN to originToken,
        LocationProtocol.KEY_ORIGIN_VERSION to originVersion.toString(),
        LocationProtocol.KEY_TARGET_ID to targetId,
        LocationProtocol.KEY_TARGET_QR_SECRET to targetQrSecret,
        LocationProtocol.KEY_ROLE to assignedRole,
        LocationProtocol.KEY_UPDATED_AT to updatedAtMillis.toString()
    )

    companion object {
        fun fromFcmDataMap(data: Map<String, String>): QrPairLinkPayload? {
            val opId = data[LocationProtocol.KEY_OP_ID]?.takeIf { it.isNotBlank() } ?: return null
            val originId = data[LocationProtocol.KEY_ORIGIN_ID]?.takeIf { it.isNotBlank() } ?: return null
            val originToken = data[LocationProtocol.KEY_ORIGIN_TOKEN]?.takeIf { it.isNotBlank() } ?: return null
            val targetId = data[LocationProtocol.KEY_TARGET_ID]?.takeIf { it.isNotBlank() } ?: return null
            val role = DeviceRole.fromStorage(data[LocationProtocol.KEY_ROLE]).storageValue
            return QrPairLinkPayload(
                opId = opId,
                originId = originId,
                originName = data[LocationProtocol.KEY_ORIGIN_NAME].orEmpty(),
                originToken = originToken,
                originVersion = data[LocationProtocol.KEY_ORIGIN_VERSION]?.toLongOrNull() ?: 1L,
                targetId = targetId,
                targetQrSecret = data[LocationProtocol.KEY_TARGET_QR_SECRET].orEmpty(),
                assignedRole = role,
                updatedAtMillis = data[LocationProtocol.KEY_UPDATED_AT]?.toLongOrNull() ?: System.currentTimeMillis()
            )
        }
    }
}

data class PairRequestPayload(
    val opId: String,
    val originId: String,
    val originName: String,
    val originToken: String,
    val originVersion: Long,
    val originQrSecret: String = "",
    val targetId: String,
    val targetQrSecret: String,
    val updatedAtMillis: Long,
    val nfcToken: String = ""
) {
    fun toFcmDataMap(): Map<String, String> = buildMap {
        put(LocationProtocol.KEY_VERSION, LocationProtocol.VERSION)
        put(LocationProtocol.KEY_TYPE, LocationProtocol.TYPE_PAIR_REQUEST)
        put(LocationProtocol.KEY_OP_ID, opId)
        put(LocationProtocol.KEY_ORIGIN_ID, originId)
        put(LocationProtocol.KEY_ORIGIN_NAME, originName)
        put(LocationProtocol.KEY_ORIGIN_TOKEN, originToken)
        put(LocationProtocol.KEY_ORIGIN_VERSION, originVersion.toString())
        if (originQrSecret.isNotBlank()) {
            put(LocationProtocol.KEY_QR_SECRET, originQrSecret)
        }
        put(LocationProtocol.KEY_TARGET_ID, targetId)
        put(LocationProtocol.KEY_TARGET_QR_SECRET, targetQrSecret)
        put(LocationProtocol.KEY_UPDATED_AT, updatedAtMillis.toString())
        if (nfcToken.isNotBlank()) {
            put(LocationProtocol.KEY_NFC_TOKEN, nfcToken)
        }
    }

    fun toJson(): String = JSONObject().apply {
        put("opId", opId)
        put("originId", originId)
        put("originName", originName)
        put("originToken", originToken)
        put("originVersion", originVersion)
        put("originQrSecret", originQrSecret)
        put("targetId", targetId)
        put("targetQrSecret", targetQrSecret)
        put("updatedAtMillis", updatedAtMillis)
        if (nfcToken.isNotBlank()) {
            put("nfcToken", nfcToken)
        }
    }.toString()

    companion object {
        fun fromFcmDataMap(data: Map<String, String>): PairRequestPayload? {
            val opId = data[LocationProtocol.KEY_OP_ID]?.takeIf { it.isNotBlank() } ?: return null
            val originId = data[LocationProtocol.KEY_ORIGIN_ID]?.takeIf { it.isNotBlank() } ?: return null
            val originToken = data[LocationProtocol.KEY_ORIGIN_TOKEN]?.takeIf { it.isNotBlank() } ?: return null
            val targetId = data[LocationProtocol.KEY_TARGET_ID]?.takeIf { it.isNotBlank() } ?: return null
            return PairRequestPayload(
                opId = opId,
                originId = originId,
                originName = data[LocationProtocol.KEY_ORIGIN_NAME].orEmpty(),
                originToken = originToken,
                originVersion = data[LocationProtocol.KEY_ORIGIN_VERSION]?.toLongOrNull() ?: 1L,
                originQrSecret = data[LocationProtocol.KEY_QR_SECRET].orEmpty(),
                targetId = targetId,
                targetQrSecret = data[LocationProtocol.KEY_TARGET_QR_SECRET].orEmpty(),
                updatedAtMillis = data[LocationProtocol.KEY_UPDATED_AT]?.toLongOrNull() ?: System.currentTimeMillis(),
                nfcToken = data[LocationProtocol.KEY_NFC_TOKEN].orEmpty()
            )
        }

        fun fromJson(raw: String): PairRequestPayload? = runCatching {
            val trimmed = raw.trim()
            if (trimmed.isEmpty()) return null
            val obj = JSONObject(trimmed)
            val opId = obj.optString("opId", "").trim()
            val originId = obj.optString("originId", "").trim()
            val originToken = obj.optString("originToken", "").trim()
            val targetId = obj.optString("targetId", "").trim()
            if (opId.isEmpty() || originId.isEmpty() || originToken.isEmpty() || targetId.isEmpty()) return null
            PairRequestPayload(
                opId = opId,
                originId = originId,
                originName = obj.optString("originName", ""),
                originToken = originToken,
                originVersion = obj.optLong("originVersion", 1L),
                originQrSecret = obj.optString("originQrSecret", ""),
                targetId = targetId,
                targetQrSecret = obj.optString("targetQrSecret", ""),
                updatedAtMillis = obj.optLong("updatedAtMillis", System.currentTimeMillis()),
                nfcToken = obj.optString("nfcToken", "")
            )
        }.getOrNull()
    }
}

data class FamilySnapshotPayload(
    val opId: String,
    val snapshotId: String,
    val chunkIndex: Int,
    val chunkTotal: Int,
    val originId: String,
    val originName: String,
    val originToken: String,
    val originVersion: Long,
    val targetQrSecret: String = "",
    val items: List<SyncDeviceRecord>
) {
    fun toFcmDataMap(): Map<String, String> {
        val array = JSONArray()
        items.forEach { array.put(it.toCompactJsonObject()) }
        return buildMap {
            put(LocationProtocol.KEY_VERSION, LocationProtocol.VERSION)
            put(LocationProtocol.KEY_TYPE, LocationProtocol.TYPE_FAMILY_SNAPSHOT)
            put(LocationProtocol.KEY_OP_ID, opId)
            put(LocationProtocol.KEY_SNAPSHOT_ID, snapshotId)
            put(LocationProtocol.KEY_CHUNK_INDEX, chunkIndex.toString())
            put(LocationProtocol.KEY_CHUNK_TOTAL, chunkTotal.toString())
            put(LocationProtocol.KEY_ORIGIN_ID, originId)
            put(LocationProtocol.KEY_ORIGIN_NAME, originName)
            put(LocationProtocol.KEY_ORIGIN_TOKEN, originToken)
            put(LocationProtocol.KEY_ORIGIN_VERSION, originVersion.toString())
            if (targetQrSecret.isNotBlank()) {
                put(LocationProtocol.KEY_TARGET_QR_SECRET, targetQrSecret)
            }
            put(LocationProtocol.KEY_ITEMS, array.toString())
        }
    }

    companion object {
        fun fromFcmDataMap(data: Map<String, String>): FamilySnapshotPayload? {
            val opId = data[LocationProtocol.KEY_OP_ID]?.takeIf { it.isNotBlank() } ?: return null
            val snapshotId = data[LocationProtocol.KEY_SNAPSHOT_ID]?.takeIf { it.isNotBlank() } ?: return null
            val originId = data[LocationProtocol.KEY_ORIGIN_ID]?.takeIf { it.isNotBlank() } ?: return null
            val itemsRaw = data[LocationProtocol.KEY_ITEMS] ?: "[]"
            val parsedItems = runCatching {
                val arr = JSONArray(itemsRaw)
                buildList {
                    for (i in 0 until arr.length()) {
                        arr.optJSONObject(i)?.let { obj ->
                            SyncDeviceRecord.fromCompactJsonObject(obj)?.let { add(it) }
                        }
                    }
                }
            }.getOrDefault(emptyList())

            return FamilySnapshotPayload(
                opId = opId,
                snapshotId = snapshotId,
                chunkIndex = data[LocationProtocol.KEY_CHUNK_INDEX]?.toIntOrNull() ?: 0,
                chunkTotal = data[LocationProtocol.KEY_CHUNK_TOTAL]?.toIntOrNull() ?: 1,
                originId = originId,
                originName = data[LocationProtocol.KEY_ORIGIN_NAME].orEmpty(),
                originToken = data[LocationProtocol.KEY_ORIGIN_TOKEN].orEmpty(),
                originVersion = data[LocationProtocol.KEY_ORIGIN_VERSION]?.toLongOrNull() ?: 1L,
                targetQrSecret = data[LocationProtocol.KEY_TARGET_QR_SECRET].orEmpty(),
                items = parsedItems
            )
        }
    }
}

data class FamilyIntroducePayload(
    val opId: String,
    val originId: String,
    val originName: String,
    val originToken: String,
    val originVersion: Long,
    val targetId: String,
    val targetName: String,
    val targetToken: String,
    val targetVersion: Long,
    val updatedAtMillis: Long
) {
    fun toFcmDataMap(): Map<String, String> = mapOf(
        LocationProtocol.KEY_VERSION to LocationProtocol.VERSION,
        LocationProtocol.KEY_TYPE to LocationProtocol.TYPE_FAMILY_INTRODUCE,
        LocationProtocol.KEY_OP_ID to opId,
        LocationProtocol.KEY_ORIGIN_ID to originId,
        LocationProtocol.KEY_ORIGIN_NAME to originName,
        LocationProtocol.KEY_ORIGIN_TOKEN to originToken,
        LocationProtocol.KEY_ORIGIN_VERSION to originVersion.toString(),
        LocationProtocol.KEY_TARGET_ID to targetId,
        LocationProtocol.KEY_TARGET_NAME to targetName,
        LocationProtocol.KEY_TARGET_TOKEN to targetToken,
        LocationProtocol.KEY_TARGET_VERSION to targetVersion.toString(),
        LocationProtocol.KEY_UPDATED_AT to updatedAtMillis.toString()
    )

    companion object {
        fun fromFcmDataMap(data: Map<String, String>): FamilyIntroducePayload? {
            val opId = data[LocationProtocol.KEY_OP_ID]?.takeIf { it.isNotBlank() } ?: return null
            val originId = data[LocationProtocol.KEY_ORIGIN_ID]?.takeIf { it.isNotBlank() } ?: return null
            val targetId = data[LocationProtocol.KEY_TARGET_ID]?.takeIf { it.isNotBlank() } ?: return null
            val targetName = data[LocationProtocol.KEY_TARGET_NAME]?.takeIf { it.isNotBlank() } ?: return null
            val targetToken = data[LocationProtocol.KEY_TARGET_TOKEN]?.takeIf { it.isNotBlank() } ?: return null
            return FamilyIntroducePayload(
                opId = opId,
                originId = originId,
                originName = data[LocationProtocol.KEY_ORIGIN_NAME].orEmpty(),
                originToken = data[LocationProtocol.KEY_ORIGIN_TOKEN].orEmpty(),
                originVersion = data[LocationProtocol.KEY_ORIGIN_VERSION]?.toLongOrNull() ?: 1L,
                targetId = targetId,
                targetName = targetName,
                targetToken = targetToken,
                targetVersion = data[LocationProtocol.KEY_TARGET_VERSION]?.toLongOrNull() ?: 1L,
                updatedAtMillis = data[LocationProtocol.KEY_UPDATED_AT]?.toLongOrNull() ?: System.currentTimeMillis()
            )
        }
    }
}

data class SelfProfileUpdatePayload(
    val opId: String,
    val originId: String,
    val originName: String,
    val originToken: String,
    val originVersion: Long,
    val updatedAtMillis: Long
) {
    fun toFcmDataMap(): Map<String, String> = mapOf(
        LocationProtocol.KEY_VERSION to LocationProtocol.VERSION,
        LocationProtocol.KEY_TYPE to LocationProtocol.TYPE_SELF_PROFILE_UPDATE,
        LocationProtocol.KEY_OP_ID to opId,
        LocationProtocol.KEY_ORIGIN_ID to originId,
        LocationProtocol.KEY_ORIGIN_NAME to originName,
        LocationProtocol.KEY_ORIGIN_TOKEN to originToken,
        LocationProtocol.KEY_ORIGIN_VERSION to originVersion.toString(),
        LocationProtocol.KEY_UPDATED_AT to updatedAtMillis.toString()
    )

    companion object {
        fun fromFcmDataMap(data: Map<String, String>): SelfProfileUpdatePayload? {
            val opId = data[LocationProtocol.KEY_OP_ID]?.takeIf { it.isNotBlank() } ?: return null
            val originId = data[LocationProtocol.KEY_ORIGIN_ID]?.takeIf { it.isNotBlank() } ?: return null
            val originToken = data[LocationProtocol.KEY_ORIGIN_TOKEN]?.takeIf { it.isNotBlank() } ?: return null
            return SelfProfileUpdatePayload(
                opId = opId,
                originId = originId,
                originName = data[LocationProtocol.KEY_ORIGIN_NAME].orEmpty(),
                originToken = originToken,
                originVersion = data[LocationProtocol.KEY_ORIGIN_VERSION]?.toLongOrNull() ?: 1L,
                updatedAtMillis = data[LocationProtocol.KEY_UPDATED_AT]?.toLongOrNull() ?: System.currentTimeMillis()
            )
        }
    }
}

data class NetworkBanPayload(
    val opId: String,
    val originId: String,
    val originName: String,
    val originToken: String,
    val originVersion: Long,
    val targetId: String,
    val targetName: String,
    val updatedAtMillis: Long
) {
    fun toFcmDataMap(): Map<String, String> = mapOf(
        LocationProtocol.KEY_VERSION to LocationProtocol.VERSION,
        LocationProtocol.KEY_TYPE to LocationProtocol.TYPE_NETWORK_BAN_PEER,
        LocationProtocol.KEY_OP_ID to opId,
        LocationProtocol.KEY_ORIGIN_ID to originId,
        LocationProtocol.KEY_ORIGIN_NAME to originName,
        LocationProtocol.KEY_ORIGIN_TOKEN to originToken,
        LocationProtocol.KEY_ORIGIN_VERSION to originVersion.toString(),
        LocationProtocol.KEY_TARGET_ID to targetId,
        LocationProtocol.KEY_TARGET_NAME to targetName,
        LocationProtocol.KEY_UPDATED_AT to updatedAtMillis.toString()
    )

    companion object {
        fun fromFcmDataMap(data: Map<String, String>): NetworkBanPayload? {
            val opId = data[LocationProtocol.KEY_OP_ID]?.takeIf { it.isNotBlank() } ?: return null
            val originId = data[LocationProtocol.KEY_ORIGIN_ID]?.takeIf { it.isNotBlank() } ?: return null
            val targetId = data[LocationProtocol.KEY_TARGET_ID]?.takeIf { it.isNotBlank() } ?: return null
            return NetworkBanPayload(
                opId = opId,
                originId = originId,
                originName = data[LocationProtocol.KEY_ORIGIN_NAME].orEmpty(),
                originToken = data[LocationProtocol.KEY_ORIGIN_TOKEN].orEmpty(),
                originVersion = data[LocationProtocol.KEY_ORIGIN_VERSION]?.toLongOrNull() ?: 1L,
                targetId = targetId,
                targetName = data[LocationProtocol.KEY_TARGET_NAME].orEmpty(),
                updatedAtMillis = data[LocationProtocol.KEY_UPDATED_AT]?.toLongOrNull() ?: System.currentTimeMillis()
            )
        }
    }
}

data class DeviceAnnouncePayload(
    val opId: String,
    val originId: String,
    val originName: String,
    val originToken: String,
    val originVersion: Long,
    val updatedAtMillis: Long
) {
    fun toFcmDataMap(): Map<String, String> = mapOf(
        LocationProtocol.KEY_VERSION to LocationProtocol.VERSION,
        LocationProtocol.KEY_TYPE to LocationProtocol.TYPE_DEVICE_ANNOUNCE,
        LocationProtocol.KEY_OP_ID to opId,
        LocationProtocol.KEY_ORIGIN_ID to originId,
        LocationProtocol.KEY_ORIGIN_NAME to originName,
        LocationProtocol.KEY_ORIGIN_TOKEN to originToken,
        LocationProtocol.KEY_ORIGIN_VERSION to originVersion.toString(),
        LocationProtocol.KEY_UPDATED_AT to updatedAtMillis.toString()
    )

    companion object {
        fun fromFcmDataMap(data: Map<String, String>): DeviceAnnouncePayload? {
            val opId = data[LocationProtocol.KEY_OP_ID]?.takeIf { it.isNotBlank() } ?: return null
            val originId = data[LocationProtocol.KEY_ORIGIN_ID]?.takeIf { it.isNotBlank() } ?: return null
            val originName = data[LocationProtocol.KEY_ORIGIN_NAME]?.takeIf { it.isNotBlank() } ?: return null
            val originToken = data[LocationProtocol.KEY_ORIGIN_TOKEN]?.takeIf { it.isNotBlank() } ?: return null
            return DeviceAnnouncePayload(
                opId = opId,
                originId = originId,
                originName = originName,
                originToken = originToken,
                originVersion = data[LocationProtocol.KEY_ORIGIN_VERSION]?.toLongOrNull() ?: 1L,
                updatedAtMillis = data[LocationProtocol.KEY_UPDATED_AT]?.toLongOrNull() ?: System.currentTimeMillis()
            )
        }
    }
}

data class PeerAppVersion(
    val versionCode: Int,
    val versionName: String
) {
    companion object {
        fun fromFcmDataMap(data: Map<String, String>): PeerAppVersion? {
            val code = data[LocationProtocol.KEY_APP_VERSION_CODE]?.toIntOrNull() ?: return null
            if (code <= 0) return null
            val name = data[LocationProtocol.KEY_APP_VERSION_NAME]?.trim().orEmpty()
            return PeerAppVersion(
                versionCode = code,
                versionName = name.ifBlank { "build $code" }
            )
        }
    }
}

object SyncSnapshotChunker {
    private const val MAX_ITEMS_JSON_BYTES = 2600

    fun chunkRecords(records: List<SyncDeviceRecord>): List<List<SyncDeviceRecord>> {
        if (records.isEmpty()) return listOf(emptyList())
        val chunks = mutableListOf<List<SyncDeviceRecord>>()
        var current = mutableListOf<SyncDeviceRecord>()
        var currentBytes = 2 // "[]"

        for (record in records) {
            val serializedSize = record.toCompactJsonObject().toString().toByteArray(Charsets.UTF_8).size + 1
            if (current.isNotEmpty() && currentBytes + serializedSize > MAX_ITEMS_JSON_BYTES) {
                chunks += current
                current = mutableListOf()
                currentBytes = 2
            }
            current += record
            currentBytes += serializedSize
        }
        if (current.isNotEmpty()) {
            chunks += current
        }
        return chunks
    }
}
