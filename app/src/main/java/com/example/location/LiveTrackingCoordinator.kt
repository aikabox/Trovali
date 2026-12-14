package com.example.location

import com.example.data.model.TrackUpdatePayload
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

data class LiveTrackPoint(
    val latitude: Double,
    val longitude: Double,
    val accuracyMeters: Float,
    val timestampMillis: Long
)

data class LiveTrackingState(
    val deviceId: String,
    val sessionId: String,
    val startedAtMillis: Long,
    val expiresAtMillis: Long,
    val points: List<LiveTrackPoint> = emptyList(),
    val lastRemainingSec: Int = 60,
    val isActive: Boolean = true,
    val stopReason: String? = null
) {
    fun remainingSeconds(nowMillis: Long = System.currentTimeMillis()): Int {
        if (!isActive) return 0
        val diff = ((expiresAtMillis - nowMillis) + 999L) / 1000L
        return diff.toInt().coerceAtLeast(0)
    }
}

object LiveTrackingCoordinator {

    private const val MAX_TRAIL_POINTS = 40

    private val _state = MutableStateFlow<LiveTrackingState?>(null)
    val state: StateFlow<LiveTrackingState?> = _state.asStateFlow()

    fun isSessionActive(sessionId: String): Boolean {
        val current = _state.value ?: return false
        return current.isActive && current.sessionId == sessionId
    }

    fun startSession(
        deviceId: String,
        sessionId: String,
        durationSec: Int = 60,
        nowMillis: Long = System.currentTimeMillis()
    ) {
        _state.value = LiveTrackingState(
            deviceId = deviceId,
            sessionId = sessionId,
            startedAtMillis = nowMillis,
            expiresAtMillis = nowMillis + (durationSec * 1000L),
            points = emptyList(),
            lastRemainingSec = durationSec,
            isActive = true,
            stopReason = null
        )
    }

    fun appendPoint(payload: TrackUpdatePayload) {
        _state.update { current ->
            if (current == null ||
                !current.isActive ||
                current.sessionId != payload.sessionId ||
                current.deviceId != payload.responderId
            ) {
                return@update current
            }
            val newPoint = LiveTrackPoint(
                latitude = payload.latitude,
                longitude = payload.longitude,
                accuracyMeters = payload.accuracyMeters,
                timestampMillis = payload.fixTimestampMillis
            )
            val last = current.points.lastOrNull()
            val updatedPoints = if (last != null &&
                last.latitude == newPoint.latitude &&
                last.longitude == newPoint.longitude &&
                last.timestampMillis == newPoint.timestampMillis
            ) {
                current.points
            } else {
                (current.points + newPoint).takeLast(MAX_TRAIL_POINTS)
            }
            current.copy(
                points = updatedPoints,
                lastRemainingSec = payload.remainingSec
            )
        }
    }

    fun markStopped(sessionId: String, reason: String? = null) {
        _state.update { current ->
            if (current == null || current.sessionId != sessionId || !current.isActive) {
                return@update current
            }
            current.copy(
                isActive = false,
                lastRemainingSec = 0,
                stopReason = reason
            )
        }
    }

    fun stopCurrentLocally(reason: String = "LOCAL_STOP"): LiveTrackingState? {
        val current = _state.value
        if (current == null || !current.isActive) return null
        _state.value = current.copy(
            isActive = false,
            lastRemainingSec = 0,
            stopReason = reason
        )
        return current
    }

    fun clearTrailIfInactiveForDevice(deviceId: String) {
        _state.update { current ->
            if (current != null && !current.isActive && current.deviceId == deviceId) {
                null
            } else {
                current
            }
        }
    }

    fun clearTrailIfInactiveForOtherDevice(selectedDeviceId: String?) {
        _state.update { current ->
            if (current != null && !current.isActive && current.deviceId != selectedDeviceId) {
                null
            } else {
                current
            }
        }
    }

    fun clearAllForTests() {
        _state.value = null
    }
}
