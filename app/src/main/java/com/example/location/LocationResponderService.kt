package com.example.location

import android.Manifest
import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.location.GnssStatus
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Build
import android.os.Bundle
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.example.MainActivity
import com.example.R
import com.example.TrovaliApplication
import com.example.data.local.KeystoreCipherStore
import com.example.data.local.LocalPreferencesDataStore
import com.example.data.model.LocalSettings
import com.example.data.model.LocationProtocol
import com.example.data.model.LocationResponsePayload
import com.example.data.model.TrackStoppedPayload
import com.example.data.model.TrackUpdatePayload
import com.example.fcm.FcmV1Client
import com.example.fcm.awaitNullable
import com.example.permissions.PermissionChecker
import com.google.android.gms.location.CurrentLocationRequest
import com.google.android.gms.location.FusedLocationProviderClient
import com.google.android.gms.location.Granularity
import com.google.android.gms.location.LocationCallback
import com.google.android.gms.location.LocationRequest
import com.google.android.gms.location.LocationResult
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import com.google.android.gms.tasks.CancellationTokenSource
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

class LocationResponderService : Service() {

    companion object {
        const val ACTION_LOCATE = "com.example.action.LOCATE_DEVICE"
        const val ACTION_START_TRACKING = "com.example.action.START_TRACKING"
        const val ACTION_STOP_TRACKING = "com.example.action.STOP_TRACKING"

        const val EXTRA_REQUEST_ID = "extra_request_id"
        const val EXTRA_REPLY_TO_TOKEN = "extra_reply_to_token"
        const val EXTRA_REQUESTER_ID = "extra_requester_id"
        const val EXTRA_REQUESTER_NAME = "extra_requester_name"
        const val EXTRA_FAST_TIMEOUT_SEC = "extra_fast_timeout_sec"
        const val EXTRA_PRECISE_TIMEOUT_SEC = "extra_precise_timeout_sec"
        const val EXTRA_MAX_ACCURACY_METERS = "extra_max_accuracy_meters"
        const val EXTRA_MIN_SATELLITES = "extra_min_satellites"
        const val EXTRA_STAGE2_GPS_ONLY = "extra_stage2_gps_only"
        const val EXTRA_ONLINE_WATCH = "extra_online_watch"
        const val EXTRA_EXPIRES_AT_MILLIS = "extra_expires_at_millis"
        const val EXTRA_DURATION_SEC = "extra_duration_sec"
        const val EXTRA_INTERVAL_SEC = "extra_interval_sec"
        const val EXTRA_STOP_REASON = "extra_stop_reason"

        private const val NOTIFICATION_ID = 4102
        private const val WAKE_LOCK_TIMEOUT_MS = 150_000L
        internal const val STALE_FIX_AGE_MS = 120_000L
        internal const val FAST_PRE_REQUEST_AGE_MS = 20_000L
        internal const val FAST_ABSOLUTE_AGE_MS = 60_000L
        internal const val STAGE2_PRE_REQUEST_AGE_MS = 5_000L
        internal const val UNCERTAIN_STAGE2_SKIP_THRESHOLD_M = 200f
        internal const val LIVE_GNSS_GRACE_NS = 8_000_000_000L

        private val activeTrackingSessionId = AtomicReference<String?>(null)

        fun isTrackingSession(sessionId: String): Boolean {
            return sessionId.isNotBlank() && activeTrackingSessionId.get() == sessionId
        }
    }

    private data class RequestParamOverrides(
        val fastTimeoutSec: Int? = null,
        val preciseTimeoutSec: Int? = null,
        val maxAccuracyMeters: Int? = null,
        val minSatellites: Int? = null
    )

    private data class FastLocationOutcome(
        val location: Location,
        val isFromCache: Boolean
    )

    private data class PreciseLocationOutcome(
        val location: Location,
        val satellitesUsed: Int,
        val isGnss: Boolean,
        val timedOut: Boolean
    )

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var activeJob: Job? = null
    private var activeJobToken: Long = 0L
    private var latestStartId: Int = 0
    @Volatile
    private var pendingTrackingStopReason: String? = null
    private lateinit var fusedClient: FusedLocationProviderClient

    override fun onCreate() {
        super.onCreate()
        fusedClient = LocationServices.getFusedLocationProviderClient(this)
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        latestStartId = startId
        val action = intent?.action ?: ACTION_LOCATE
        val requestId = intent?.getStringExtra(EXTRA_REQUEST_ID).orEmpty()

        if (action == ACTION_STOP_TRACKING) {
            val currentSession = activeTrackingSessionId.get()
            if (currentSession != null && (requestId.isBlank() || currentSession == requestId)) {
                pendingTrackingStopReason = intent?.getStringExtra(EXTRA_STOP_REASON) ?: "REMOTE_STOP"
                activeJob?.cancel()
            }
            if (activeJob == null) {
                stopForegroundAndSelf(latestStartId)
            }
            return START_NOT_STICKY
        }

        val replyToToken = intent?.getStringExtra(EXTRA_REPLY_TO_TOKEN).orEmpty()
        val requesterId = intent?.getStringExtra(EXTRA_REQUESTER_ID).orEmpty()
        val requesterName = intent?.getStringExtra(EXTRA_REQUESTER_NAME).orEmpty()

        if (requestId.isBlank() || replyToToken.isBlank()) {
            if (activeJob == null) {
                stopForegroundAndSelf(latestStartId)
            }
            return START_NOT_STICKY
        }

        if (action == ACTION_LOCATE) {
            val expiresAt = intent?.getLongExtra(EXTRA_EXPIRES_AT_MILLIS, 0L) ?: 0L
            val isOnlineWatch = intent?.getBooleanExtra(EXTRA_ONLINE_WATCH, false) == true
            if (isOnlineWatch && expiresAt > 0L && System.currentTimeMillis() > expiresAt) {
                if (activeJob == null) {
                    stopForegroundAndSelf(latestStartId)
                }
                return START_NOT_STICKY
            }
        }

        val isLiveTracking = action == ACTION_START_TRACKING
        val durationSec = (intent?.getIntExtra(EXTRA_DURATION_SEC, 60) ?: 60).coerceIn(15, 120)
        val intervalSec = (intent?.getIntExtra(EXTRA_INTERVAL_SEC, 12) ?: 12).coerceIn(5, 30)

        val notification = if (isLiveTracking) {
            buildTrackingNotification(
                sessionId = requestId,
                requesterName = requesterName,
                remainingSec = durationSec
            )
        } else {
            buildNotification(requesterName)
        }

        val startedForeground = runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                ServiceCompat.startForeground(
                    this,
                    NOTIFICATION_ID,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION
                )
            } else {
                startForeground(NOTIFICATION_ID, notification)
            }
            true
        }.getOrElse { error ->
            serviceScope.launch {
                try {
                    PermissionChecker.notifyIfMissingPermissions(applicationContext)
                    if (isLiveTracking) {
                        withTimeoutOrNull(10_000L) {
                            sendTrackStopped(
                                sessionId = requestId,
                                replyToToken = replyToToken,
                                reason = "FGS_START_RESTRICTED"
                            )
                        }
                    } else {
                        withTimeoutOrNull(10_000L) {
                            sendErrorResponse(
                                requestId = requestId,
                                replyToToken = replyToToken,
                                errorCode = "FGS_START_RESTRICTED",
                                errorMessage = "Impossibile avviare il servizio posizione da background (${error.javaClass.simpleName}). Verifica permesso 'Consenti sempre'."
                            )
                        }
                    }
                } finally {
                    withContext(NonCancellable + Dispatchers.Main) {
                        if (activeJob == null) {
                            stopForegroundAndSelf(latestStartId)
                        }
                    }
                }
            }
            false
        }

        if (!startedForeground) {
            return START_NOT_STICKY
        }

        activeJob?.cancel()
        val jobToken = ++activeJobToken
        if (isLiveTracking) {
            pendingTrackingStopReason = null
            activeTrackingSessionId.set(requestId)
            activeJob = serviceScope.launch {
                try {
                    handleLiveTracking(
                        sessionId = requestId,
                        replyToToken = replyToToken,
                        requesterId = requesterId,
                        requesterName = requesterName,
                        durationSec = durationSec,
                        intervalSec = intervalSec
                    )
                } finally {
                    withContext(NonCancellable + Dispatchers.Main) {
                        if (activeJobToken == jobToken) {
                            activeJob = null
                            stopForegroundAndSelf(latestStartId)
                        }
                    }
                }
            }
        } else {
            activeTrackingSessionId.set(null)
            val isOnlineWatch = intent?.getBooleanExtra(EXTRA_ONLINE_WATCH, false) == true
            val overrides = RequestParamOverrides(
                fastTimeoutSec = intent?.getIntExtra(EXTRA_FAST_TIMEOUT_SEC, -1)?.takeIf { it > 0 },
                preciseTimeoutSec = intent?.getIntExtra(EXTRA_PRECISE_TIMEOUT_SEC, -1)?.takeIf { it >= 0 },
                maxAccuracyMeters = intent?.getIntExtra(EXTRA_MAX_ACCURACY_METERS, -1)?.takeIf { it > 0 },
                minSatellites = intent?.getIntExtra(EXTRA_MIN_SATELLITES, -1)?.takeIf { it >= 0 }
            )
            activeJob = serviceScope.launch {
                try {
                    handleTwoStageLocation(
                        requestId = requestId,
                        replyToToken = replyToToken,
                        requesterId = requesterId,
                        requesterName = requesterName,
                        overrides = overrides,
                        isOnlineWatch = isOnlineWatch
                    )
                } finally {
                    withContext(NonCancellable + Dispatchers.Main) {
                        if (activeJobToken == jobToken) {
                            activeJob = null
                            stopForegroundAndSelf(latestStartId)
                        }
                    }
                }
            }
        }

        return START_NOT_STICKY
    }

    private suspend fun handleTwoStageLocation(
        requestId: String,
        replyToToken: String,
        requesterId: String,
        requesterName: String,
        overrides: RequestParamOverrides,
        isOnlineWatch: Boolean = false
    ) {
        val powerManager = getSystemService(Context.POWER_SERVICE) as PowerManager
        val wakeLock = powerManager.newWakeLock(
            PowerManager.PARTIAL_WAKE_LOCK,
            "Trovali:LocationAcquire"
        )
        wakeLock.acquire(WAKE_LOCK_TIMEOUT_MS)

        try {
            val prefsStore = LocalPreferencesDataStore(applicationContext)
            val settings = prefsStore.getSnapshot()
            val fastTimeoutSec = (overrides.fastTimeoutSec ?: settings.fastTimeoutSec).coerceIn(5, 45)
            val preciseTimeoutSec = (overrides.preciseTimeoutSec ?: settings.preciseTimeoutSec).coerceIn(10, 90)
            val maxAccuracyMeters = (overrides.maxAccuracyMeters ?: settings.maxAccuracyMeters).coerceIn(5, 200)
            val minSatellites = (overrides.minSatellites ?: settings.minSatellites).coerceIn(0, 15)

            val hasFine = hasPermission(Manifest.permission.ACCESS_FINE_LOCATION)
            val hasCoarse = hasPermission(Manifest.permission.ACCESS_COARSE_LOCATION)
            if (!hasFine && !hasCoarse) {
                sendErrorResponse(
                    requestId = requestId,
                    replyToToken = replyToToken,
                    errorCode = "PERMISSION_DENIED",
                    errorMessage = "Permesso di localizzazione non concesso sul dispositivo."
                )
                return
            }

            val locationManager = getSystemService(Context.LOCATION_SERVICE) as LocationManager
            if (!locationManager.isLocationEnabled) {
                sendErrorResponse(
                    requestId = requestId,
                    replyToToken = replyToToken,
                    errorCode = "LOCATION_DISABLED",
                    errorMessage = "Servizi di localizzazione (GPS) disattivati sul dispositivo."
                )
                return
            }

            val requestStartElapsedNanos = SystemClock.elapsedRealtimeNanos()
            val requestStartWallMillis = System.currentTimeMillis()
            val shouldRunStage2 = hasFine && preciseTimeoutSec > 0
            val preciseSession = if (shouldRunStage2) {
                PreciseLocationSession(
                    maxAccuracyMeters = maxAccuracyMeters.toFloat(),
                    minSatellites = minSatellites,
                    locationManager = locationManager,
                    requestStartElapsedNanos = requestStartElapsedNanos,
                    requestStartWallMillis = requestStartWallMillis
                ).apply { start() }
            } else {
                null
            }

            try {
                // Stage 1: Fast fresh localization (CurrentLocationRequest maxUpdateAge=0 + GNSS pre-warm)
                updateNotificationText("Fase 1: rilevamento rapido…")
                val fastOutcome = acquireFastLocation(
                    timeoutMs = fastTimeoutSec * 1000L,
                    hasFine = hasFine,
                    locationManager = locationManager,
                    preciseSession = preciseSession,
                    requestStartElapsedNanos = requestStartElapsedNanos,
                    requestStartWallMillis = requestStartWallMillis
                )

                if (fastOutcome != null) {
                    val stage1Loc = fastOutcome.location
                    val stage1Stage = if (fastOutcome.isFromCache) {
                        LocationProtocol.STAGE_FAST_CACHED
                    } else {
                        LocationProtocol.STAGE_FAST
                    }
                    prefsStore.updateLastLocalLocation(
                        latitude = stage1Loc.latitude,
                        longitude = stage1Loc.longitude,
                        accuracyMeters = stage1Loc.accuracy,
                        satellitesUsed = null,
                        timestampMillis = stage1Loc.time.takeIf { it > 0L } ?: System.currentTimeMillis(),
                        requesterId = requesterId,
                        requesterName = requesterName
                    )
                    sendLocationResponse(
                        settings = settings,
                        requestId = requestId,
                        replyToToken = replyToToken,
                        stage = stage1Stage,
                        isFinal = !shouldRunStage2,
                        location = stage1Loc,
                        satellitesUsed = null,
                        onlineWatch = isOnlineWatch
                    )
                }

                if (!shouldRunStage2) {
                    if (fastOutcome == null) {
                        sendErrorResponse(
                            requestId = requestId,
                            replyToToken = replyToToken,
                            errorCode = "NO_LOCATION_AVAILABLE",
                            errorMessage = "Nessuna posizione disponibile (né corrente né memorizzata)."
                        )
                    }
                    return
                }

                // Stage 2: Hybrid parallel GNSS + Fused (GPS always takes priority over network)
                updateNotificationText("Fase 2: rilevamento preciso (GPS + rete)…")
                val stage2Outcome = preciseSession?.awaitOutcome(timeoutMs = preciseTimeoutSec * 1000L)

                val preferStage1 = stage2Outcome != null &&
                    stage2Outcome.timedOut &&
                    fastOutcome != null &&
                    shouldPreferStage1OverUncertainStage2(
                        stage1IsFromCache = fastOutcome.isFromCache,
                        stage1AccuracyMeters = if (fastOutcome.location.hasAccuracy()) {
                            fastOutcome.location.accuracy
                        } else {
                            Float.MAX_VALUE
                        },
                        stage2IsGnss = stage2Outcome.isGnss,
                        stage2AccuracyMeters = if (stage2Outcome.location.hasAccuracy()) {
                            stage2Outcome.location.accuracy
                        } else {
                            Float.MAX_VALUE
                        }
                    )

                if (stage2Outcome != null && !preferStage1) {
                    val stage = if (stage2Outcome.timedOut) {
                        LocationProtocol.STAGE_PRECISE_TIMEOUT
                    } else {
                        LocationProtocol.STAGE_PRECISE
                    }
                    prefsStore.updateLastLocalLocation(
                        latitude = stage2Outcome.location.latitude,
                        longitude = stage2Outcome.location.longitude,
                        accuracyMeters = stage2Outcome.location.accuracy,
                        satellitesUsed = stage2Outcome.satellitesUsed,
                        timestampMillis = stage2Outcome.location.time.takeIf { it > 0L } ?: System.currentTimeMillis(),
                        requesterId = requesterId,
                        requesterName = requesterName
                    )
                    sendLocationResponse(
                        settings = settings,
                        requestId = requestId,
                        replyToToken = replyToToken,
                        stage = stage,
                        isFinal = true,
                        location = stage2Outcome.location,
                        satellitesUsed = stage2Outcome.satellitesUsed,
                        onlineWatch = isOnlineWatch
                    )
                } else if (fastOutcome != null) {
                    val timeoutStage = if (fastOutcome.isFromCache) {
                        LocationProtocol.STAGE_FAST_CACHED_TIMEOUT
                    } else {
                        LocationProtocol.STAGE_FAST_TIMEOUT
                    }
                    sendStageTimeoutKeepingFastResponse(
                        settings = settings,
                        requestId = requestId,
                        replyToToken = replyToToken,
                        stage = timeoutStage
                    )
                } else {
                    sendErrorResponse(
                        requestId = requestId,
                        replyToToken = replyToToken,
                        errorCode = "FIX_TIMEOUT",
                        errorMessage = "Impossibile ottenere un fix GPS entro ${preciseTimeoutSec}s."
                    )
                }
            } finally {
                preciseSession?.stop()
            }
        } finally {
            if (wakeLock.isHeld) {
                runCatching { wakeLock.release() }
            }
        }
    }

    @SuppressLint("MissingPermission")
    private suspend fun handleLiveTracking(
        sessionId: String,
        replyToToken: String,
        requesterId: String,
        requesterName: String,
        durationSec: Int,
        intervalSec: Int
    ) {
        val durationMs = durationSec * 1000L
        val intervalMs = intervalSec * 1000L
        val powerManager = getSystemService(Context.POWER_SERVICE) as PowerManager
        val wakeLock = powerManager.newWakeLock(
            PowerManager.PARTIAL_WAKE_LOCK,
            "Trovali:LiveTracking"
        )
        wakeLock.acquire(durationMs + 15_000L)

        var stopReason: String? = null
        val satellitesUsed = AtomicInteger(0)
        val latestLock = Any()
        var latestLocation: Location? = null
        var latestCandidate: CandidateQuality? = null
        val sessionStartElapsedNanos = SystemClock.elapsedRealtimeNanos()
        val sessionStartWallMillis = System.currentTimeMillis()

        fun handleLiveCandidate(loc: Location, isFromGpsProvider: Boolean) {
            if (!isSessionLocationFresh(
                    location = loc,
                    requestStartElapsedNanos = sessionStartElapsedNanos,
                    requestStartWallMillis = sessionStartWallMillis,
                    maxPreRequestMs = STAGE2_PRE_REQUEST_AGE_MS
                )
            ) {
                return
            }
            val gnssSats = satellitesUsed.get()
            val extraSats = if (isFromGpsProvider) {
                loc.extras?.getInt("satellites", 0) ?: 0
            } else {
                0
            }
            val effectiveSats = maxOf(gnssSats, extraSats)
            val isGnss = isFromGpsProvider ||
                loc.provider == LocationManager.GPS_PROVIDER ||
                effectiveSats > 0
            val incoming = CandidateQuality(
                accuracyMeters = if (loc.hasAccuracy()) loc.accuracy else Float.MAX_VALUE,
                satellitesUsed = effectiveSats,
                isGnssSource = isGnss,
                elapsedRealtimeNanos = loc.elapsedRealtimeNanos.takeIf { it > 0L }
                    ?: SystemClock.elapsedRealtimeNanos()
            )
            synchronized(latestLock) {
                if (shouldReplaceLivePoint(latestCandidate, incoming)) {
                    latestCandidate = incoming
                    latestLocation = loc
                }
            }
        }

        val gnssCallback = object : GnssStatus.Callback() {
            override fun onSatelliteStatusChanged(status: GnssStatus) {
                var usedCount = 0
                for (i in 0 until status.satelliteCount) {
                    if (status.usedInFix(i)) usedCount++
                }
                satellitesUsed.set(usedCount)
            }
        }

        val fusedCallback = object : LocationCallback() {
            override fun onLocationResult(result: LocationResult) {
                val loc = result.lastLocation ?: return
                handleLiveCandidate(loc, isFromGpsProvider = false)
            }
        }

        val gpsListener = object : LocationListener {
            override fun onLocationChanged(location: Location) {
                handleLiveCandidate(location, isFromGpsProvider = true)
            }

            override fun onProviderEnabled(provider: String) = Unit

            override fun onProviderDisabled(provider: String) = Unit

            @Deprecated("Deprecated in Java")
            override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) = Unit
        }

        val locationManager = getSystemService(Context.LOCATION_SERVICE) as LocationManager
        var gpsRegistered = false
        try {
            val hasFine = hasPermission(Manifest.permission.ACCESS_FINE_LOCATION)
            val hasCoarse = hasPermission(Manifest.permission.ACCESS_COARSE_LOCATION)
            if (!hasFine && !hasCoarse) {
                stopReason = "PERMISSION_DENIED"
                return
            }
            if (!locationManager.isLocationEnabled) {
                stopReason = "LOCATION_DISABLED"
                return
            }

            if (hasFine) {
                runCatching {
                    locationManager.registerGnssStatusCallback(
                        ContextCompat.getMainExecutor(applicationContext),
                        gnssCallback
                    )
                }
                if (runCatching { locationManager.isProviderEnabled(LocationManager.GPS_PROVIDER) }.getOrDefault(false)) {
                    runCatching {
                        locationManager.requestLocationUpdates(
                            LocationManager.GPS_PROVIDER,
                            1_000L,
                            0f,
                            gpsListener,
                            Looper.getMainLooper()
                        )
                        gpsRegistered = true
                    }
                }
            }

            val priority = if (hasFine) Priority.PRIORITY_HIGH_ACCURACY else Priority.PRIORITY_BALANCED_POWER_ACCURACY
            val request = LocationRequest.Builder(priority, 3_000L)
                .setMinUpdateIntervalMillis(2_000L)
                .setMaxUpdateAgeMillis(0L)
                .setWaitForAccurateLocation(false)
                .build()
            runCatching {
                fusedClient.requestLocationUpdates(request, fusedCallback, Looper.getMainLooper())
            }

            val prefsStore = LocalPreferencesDataStore(applicationContext)
            val startedAt = SystemClock.elapsedRealtime()
            val endAt = startedAt + durationMs
            var lastSentElapsed = 0L

            withTimeoutOrNull(durationMs) {
                while (true) {
                    val nowElapsed = SystemClock.elapsedRealtime()
                    val remainingMs = (endAt - nowElapsed).coerceAtLeast(0L)
                    if (remainingMs <= 0L) break

                    val remainingSec = ((remainingMs + 999L) / 1000L).toInt().coerceAtLeast(1)
                    val shouldSendFirst = lastSentElapsed == 0L && (synchronized(latestLock) { latestLocation != null } || (nowElapsed - startedAt) >= 4_000L)
                    val shouldSendPeriodic = lastSentElapsed > 0L && (nowElapsed - lastSentElapsed) >= intervalMs

                    if (shouldSendFirst || shouldSendPeriodic) {
                        val (locToSend, candToSend) = synchronized(latestLock) { latestLocation to latestCandidate }
                        if (locToSend != null) {
                            val liveSats = maxOf(
                                satellitesUsed.get(),
                                candToSend?.satellitesUsed ?: 0
                            )
                            val satsToSend: Int? = if (candToSend?.isGnssSource == true && liveSats == 0) {
                                null
                            } else {
                                liveSats
                            }
                            val settings = prefsStore.getSnapshot()
                            prefsStore.updateLastLocalLocation(
                                latitude = locToSend.latitude,
                                longitude = locToSend.longitude,
                                accuracyMeters = locToSend.accuracy,
                                satellitesUsed = satsToSend,
                                timestampMillis = locToSend.time.takeIf { it > 0L } ?: System.currentTimeMillis(),
                                requesterId = requesterId,
                                requesterName = requesterName
                            )
                            sendTrackUpdate(
                                settings = settings,
                                sessionId = sessionId,
                                replyToToken = replyToToken,
                                location = locToSend,
                                satellitesUsed = satsToSend,
                                remainingSec = remainingSec
                            )
                            lastSentElapsed = nowElapsed
                        } else if (shouldSendFirst) {
                            lastSentElapsed = nowElapsed - intervalMs + 3_000L
                        }
                    }

                    updateTrackingNotification(
                        sessionId = sessionId,
                        requesterName = requesterName,
                        remainingSec = remainingSec
                    )
                    delay(1_000L)
                }
            }
            stopReason = pendingTrackingStopReason ?: "TIMEOUT_${durationSec}S"
        } finally {
            if (gpsRegistered) {
                runCatching { locationManager.removeUpdates(gpsListener) }
            }
            runCatching { fusedClient.removeLocationUpdates(fusedCallback) }
            runCatching { locationManager.unregisterGnssStatusCallback(gnssCallback) }
            activeTrackingSessionId.compareAndSet(sessionId, null)
            withContext(NonCancellable) {
                val finalReason = pendingTrackingStopReason ?: stopReason ?: "STOPPED"
                withTimeoutOrNull(10_000L) {
                    sendTrackStopped(
                        sessionId = sessionId,
                        replyToToken = replyToToken,
                        reason = finalReason
                    )
                }
            }
            if (wakeLock.isHeld) {
                runCatching { wakeLock.release() }
            }
        }
    }

    @SuppressLint("MissingPermission")
    private suspend fun acquireFastLocation(
        timeoutMs: Long,
        hasFine: Boolean,
        locationManager: LocationManager,
        preciseSession: PreciseLocationSession?,
        requestStartElapsedNanos: Long,
        requestStartWallMillis: Long
    ): FastLocationOutcome? {
        val cts = CancellationTokenSource()
        val priority = if (hasFine) {
            Priority.PRIORITY_BALANCED_POWER_ACCURACY
        } else {
            Priority.PRIORITY_LOW_POWER
        }

        val currentRequest = CurrentLocationRequest.Builder()
            .setPriority(priority)
            .setGranularity(Granularity.GRANULARITY_PERMISSION_LEVEL)
            .setMaxUpdateAgeMillis(0L)
            .setDurationMillis(timeoutMs)
            .build()

        val current = withTimeoutOrNull(timeoutMs + 500L) {
            fusedClient.getCurrentLocation(currentRequest, cts.token).awaitNullable()
        }
        if (current == null) {
            cts.cancel()
        } else if (isFastLocationFresh(current, requestStartElapsedNanos, requestStartWallMillis)) {
            return FastLocationOutcome(location = current, isFromCache = false)
        }

        val gnssFresh = preciseSession?.getBestFreshLocation()
        if (gnssFresh != null && isFastLocationFresh(gnssFresh, requestStartElapsedNanos, requestStartWallMillis)) {
            return FastLocationOutcome(location = gnssFresh, isFromCache = false)
        }

        val fusedLast = runCatching { fusedClient.lastLocation.awaitNullable() }.getOrNull()
        val gpsLast = runCatching {
            if (hasFine) locationManager.getLastKnownLocation(LocationManager.GPS_PROVIDER) else null
        }.getOrNull()
        val netLast = runCatching {
            locationManager.getLastKnownLocation(LocationManager.NETWORK_PROVIDER)
        }.getOrNull()

        val fallback = listOfNotNull(current, fusedLast, gpsLast, netLast).maxByOrNull { it.time }
            ?: return null
        return FastLocationOutcome(
            location = fallback,
            isFromCache = !isFastLocationFresh(fallback, requestStartElapsedNanos, requestStartWallMillis)
        )
    }

    @SuppressLint("MissingPermission")
    private inner class PreciseLocationSession(
        private val maxAccuracyMeters: Float,
        private val minSatellites: Int,
        private val locationManager: LocationManager,
        private val requestStartElapsedNanos: Long,
        private val requestStartWallMillis: Long
    ) {
        private val satellitesUsed = AtomicInteger(0)
        private val resultDeferred = CompletableDeferred<PreciseLocationOutcome>()
        private val candidateLock = Any()
        private var bestCandidate: PreciseLocationOutcome? = null
        private var bestQuality: CandidateQuality? = null
        private var started = false
        private var stopped = false
        private var gpsRegistered = false
        private var fusedRegistered = false

        private val gnssCallback = object : GnssStatus.Callback() {
            override fun onSatelliteStatusChanged(status: GnssStatus) {
                var usedCount = 0
                for (i in 0 until status.satelliteCount) {
                    if (status.usedInFix(i)) {
                        usedCount++
                    }
                }
                satellitesUsed.set(usedCount)
            }
        }

        private val fusedCallback = object : LocationCallback() {
            override fun onLocationResult(result: LocationResult) {
                val loc = result.lastLocation ?: return
                handleCandidateLocation(loc, isFromGpsProvider = false)
            }
        }

        private val gpsListener = object : LocationListener {
            override fun onLocationChanged(location: Location) {
                handleCandidateLocation(location, isFromGpsProvider = true)
            }

            override fun onProviderEnabled(provider: String) = Unit

            override fun onProviderDisabled(provider: String) = Unit

            @Deprecated("Deprecated in Java")
            override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) = Unit
        }

        fun start() {
            if (started || stopped) return
            started = true
            runCatching {
                ContextCompat.getMainExecutor(applicationContext).let { executor ->
                    locationManager.registerGnssStatusCallback(executor, gnssCallback)
                }
            }
            if (runCatching { locationManager.isProviderEnabled(LocationManager.GPS_PROVIDER) }.getOrDefault(false)) {
                runCatching {
                    locationManager.requestLocationUpdates(
                        LocationManager.GPS_PROVIDER,
                        1000L,
                        0f,
                        gpsListener,
                        Looper.getMainLooper()
                    )
                    gpsRegistered = true
                }
            }
            val request = LocationRequest.Builder(Priority.PRIORITY_HIGH_ACCURACY, 1000L)
                .setMinUpdateIntervalMillis(500L)
                .setMaxUpdateAgeMillis(0L)
                .setWaitForAccurateLocation(true)
                .build()
            runCatching {
                fusedClient.requestLocationUpdates(request, fusedCallback, Looper.getMainLooper())
                fusedRegistered = true
            }
        }

        fun getBestFreshLocation(): Location? = synchronized(candidateLock) {
            bestCandidate?.location
        }

        suspend fun awaitOutcome(timeoutMs: Long): PreciseLocationOutcome? {
            if (!started) return null
            val completed = withTimeoutOrNull(timeoutMs) {
                resultDeferred.await()
            }
            return completed ?: synchronized(candidateLock) {
                bestCandidate?.copy(timedOut = true)
            }
        }

        fun stop() {
            if (!started || stopped) return
            stopped = true
            if (gpsRegistered) {
                runCatching { locationManager.removeUpdates(gpsListener) }
            }
            if (fusedRegistered) {
                runCatching { fusedClient.removeLocationUpdates(fusedCallback) }
            }
            runCatching { locationManager.unregisterGnssStatusCallback(gnssCallback) }
        }

        private fun handleCandidateLocation(loc: Location, isFromGpsProvider: Boolean) {
            if (!isSessionLocationFresh(
                    location = loc,
                    requestStartElapsedNanos = requestStartElapsedNanos,
                    requestStartWallMillis = requestStartWallMillis,
                    maxPreRequestMs = STAGE2_PRE_REQUEST_AGE_MS
                )
            ) {
                return
            }
            val gnssSats = satellitesUsed.get()
            val extraSats = if (isFromGpsProvider) {
                loc.extras?.getInt("satellites", 0) ?: 0
            } else {
                0
            }
            val effectiveSats = maxOf(gnssSats, extraSats)
            val isGnss = isFromGpsProvider ||
                loc.provider == LocationManager.GPS_PROVIDER ||
                effectiveSats > 0
            val incoming = CandidateQuality(
                accuracyMeters = if (loc.hasAccuracy()) loc.accuracy else Float.MAX_VALUE,
                satellitesUsed = effectiveSats,
                isGnssSource = isGnss,
                elapsedRealtimeNanos = loc.elapsedRealtimeNanos.takeIf { it > 0L }
                    ?: SystemClock.elapsedRealtimeNanos()
            )
            synchronized(candidateLock) {
                if (shouldReplaceBestCandidate(bestQuality, incoming)) {
                    bestQuality = incoming
                    bestCandidate = PreciseLocationOutcome(
                        location = loc,
                        satellitesUsed = effectiveSats,
                        isGnss = isGnss,
                        timedOut = false
                    )
                }
            }

            val meetsAccuracy = loc.hasAccuracy() && loc.accuracy <= maxAccuracyMeters
            val meetsSatellites = minSatellites <= 0 || effectiveSats >= minSatellites
            val sourceAcceptableForEarlyComplete = isGnss || minSatellites <= 0
            if (meetsAccuracy && meetsSatellites && sourceAcceptableForEarlyComplete && !resultDeferred.isCompleted) {
                resultDeferred.complete(
                    PreciseLocationOutcome(
                        location = loc,
                        satellitesUsed = effectiveSats,
                        isGnss = isGnss,
                        timedOut = false
                    )
                )
            }
        }
    }

    private fun isFastLocationFresh(
        location: Location,
        requestStartElapsedNanos: Long,
        requestStartWallMillis: Long
    ): Boolean {
        return isSessionLocationFresh(
            location = location,
            requestStartElapsedNanos = requestStartElapsedNanos,
            requestStartWallMillis = requestStartWallMillis,
            maxPreRequestMs = FAST_PRE_REQUEST_AGE_MS,
            maxAbsoluteAgeMs = FAST_ABSOLUTE_AGE_MS
        )
    }

    private fun isSessionLocationFresh(
        location: Location,
        requestStartElapsedNanos: Long,
        requestStartWallMillis: Long,
        maxPreRequestMs: Long,
        maxAbsoluteAgeMs: Long = STALE_FIX_AGE_MS
    ): Boolean {
        val locElapsedNanos = location.elapsedRealtimeNanos
        val elapsedAgeMs = if (locElapsedNanos > 0L) {
            (SystemClock.elapsedRealtimeNanos() - locElapsedNanos) / 1_000_000L
        } else {
            null
        }
        val sinceRequestStartElapsedMs = if (locElapsedNanos > 0L) {
            (locElapsedNanos - requestStartElapsedNanos) / 1_000_000L
        } else {
            null
        }
        val wallAgeMs = if (location.time > 0L) {
            System.currentTimeMillis() - location.time
        } else {
            null
        }
        val sinceRequestStartWallMs = if (location.time > 0L) {
            location.time - requestStartWallMillis
        } else {
            null
        }
        return isLocationAgeAnchoredFresh(
            elapsedAgeMs = elapsedAgeMs,
            sinceRequestStartElapsedMs = sinceRequestStartElapsedMs,
            wallAgeMs = wallAgeMs,
            sinceRequestStartWallMs = sinceRequestStartWallMs,
            maxPreRequestMs = maxPreRequestMs,
            maxAbsoluteAgeMs = maxAbsoluteAgeMs
        )
    }

    private suspend fun sendLocationResponse(
        settings: LocalSettings,
        requestId: String,
        replyToToken: String,
        stage: String,
        isFinal: Boolean,
        location: Location,
        satellitesUsed: Int?,
        onlineWatch: Boolean = false
    ) {
        val serviceAccount = KeystoreCipherStore(applicationContext).loadServiceAccountConfig() ?: return
        val payload = LocationResponsePayload(
            requestId = requestId,
            responderId = settings.installationId,
            responderToken = settings.fcmToken,
            stage = stage,
            isFinal = isFinal,
            latitude = location.latitude,
            longitude = location.longitude,
            accuracyMeters = location.accuracy,
            satellitesUsed = satellitesUsed,
            fixTimestampMillis = location.time.takeIf { it > 0L } ?: System.currentTimeMillis(),
            onlineWatch = onlineWatch
        )
        FcmV1Client.sendDataMessage(
            serviceAccount = serviceAccount,
            targetFcmToken = replyToToken,
            data = payload.toFcmDataMap()
        )
    }

    private suspend fun sendTrackUpdate(
        settings: LocalSettings,
        sessionId: String,
        replyToToken: String,
        location: Location,
        satellitesUsed: Int?,
        remainingSec: Int
    ) {
        val serviceAccount = KeystoreCipherStore(applicationContext).loadServiceAccountConfig() ?: return
        val payload = TrackUpdatePayload(
            sessionId = sessionId,
            responderId = settings.installationId,
            responderToken = settings.fcmToken,
            latitude = location.latitude,
            longitude = location.longitude,
            accuracyMeters = location.accuracy,
            satellitesUsed = satellitesUsed,
            fixTimestampMillis = location.time.takeIf { it > 0L } ?: System.currentTimeMillis(),
            remainingSec = remainingSec
        )
        FcmV1Client.sendDataMessage(
            serviceAccount = serviceAccount,
            targetFcmToken = replyToToken,
            data = payload.toFcmDataMap(),
            ttlSeconds = 30L
        )
    }

    private suspend fun sendTrackStopped(
        sessionId: String,
        replyToToken: String,
        reason: String
    ) {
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

    private suspend fun sendStageTimeoutKeepingFastResponse(
        settings: LocalSettings,
        requestId: String,
        replyToToken: String,
        stage: String
    ) {
        val serviceAccount = KeystoreCipherStore(applicationContext).loadServiceAccountConfig() ?: return
        val payload = LocationResponsePayload(
            requestId = requestId,
            responderId = settings.installationId,
            responderToken = settings.fcmToken,
            stage = stage,
            isFinal = true
        )
        FcmV1Client.sendDataMessage(
            serviceAccount = serviceAccount,
            targetFcmToken = replyToToken,
            data = payload.toFcmDataMap()
        )
    }

    private suspend fun sendErrorResponse(
        requestId: String,
        replyToToken: String,
        errorCode: String,
        errorMessage: String
    ) {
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
            data = payload.toFcmDataMap()
        )
    }

    private fun hasPermission(permission: String): Boolean {
        return ContextCompat.checkSelfPermission(this, permission) == PackageManager.PERMISSION_GRANTED
    }

    private fun buildNotification(requesterName: String): Notification {
        val openIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        val pendingIntent = PendingIntent.getActivity(
            this,
            0,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val subtitle = if (requesterName.isNotBlank()) {
            "Richiesta da $requesterName…"
        } else {
            getString(R.string.location_notification_body)
        }
        return NotificationCompat.Builder(this, TrovaliApplication.LOCATION_CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_menu_mylocation)
            .setContentTitle(getString(R.string.location_notification_title))
            .setContentText(subtitle)
            .setOngoing(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setContentIntent(pendingIntent)
            .build()
    }

    private fun buildTrackingNotification(
        sessionId: String,
        requesterName: String,
        remainingSec: Int
    ): Notification {
        val openIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        val pendingIntent = PendingIntent.getActivity(
            this,
            0,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val stopIntent = Intent(this, LocationResponderService::class.java).apply {
            action = ACTION_STOP_TRACKING
            putExtra(EXTRA_REQUEST_ID, sessionId)
            putExtra(EXTRA_STOP_REASON, "USER_T2")
        }
        val stopPendingIntent = PendingIntent.getService(
            this,
            4103,
            stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val who = requesterName.ifBlank { "Altro dispositivo" }
        return NotificationCompat.Builder(this, TrovaliApplication.LOCATION_CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_menu_mylocation)
            .setContentTitle("Trovali — Inseguimento live")
            .setContentText("Monitoraggio richiesto da $who • stop tra ${remainingSec}s")
            .setOngoing(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setContentIntent(pendingIntent)
            .addAction(android.R.drawable.ic_menu_close_clear_cancel, "Interrompi", stopPendingIntent)
            .build()
    }

    private fun updateTrackingNotification(
        sessionId: String,
        requesterName: String,
        remainingSec: Int
    ) {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        runCatching {
            nm.notify(
                NOTIFICATION_ID,
                buildTrackingNotification(sessionId, requesterName, remainingSec)
            )
        }
    }

    private fun updateNotificationText(text: String) {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val notification = NotificationCompat.Builder(this, TrovaliApplication.LOCATION_CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_menu_mylocation)
            .setContentTitle(getString(R.string.location_notification_title))
            .setContentText(text)
            .setOngoing(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .build()
        runCatching { nm.notify(NOTIFICATION_ID, notification) }
    }

    private fun stopForegroundAndSelf(targetStartId: Int) {
        runCatching {
            ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        }
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
        runCatching { nm?.cancel(NOTIFICATION_ID) }
        stopSelf(targetStartId)
    }

    override fun onDestroy() {
        activeJob?.cancel()
        activeJob = null
        activeTrackingSessionId.set(null)
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
        runCatching { nm?.cancel(NOTIFICATION_ID) }
        serviceScope.cancel()
        super.onDestroy()
    }
}

internal data class CandidateQuality(
    val accuracyMeters: Float,
    val satellitesUsed: Int,
    val isGnssSource: Boolean,
    val elapsedRealtimeNanos: Long
)

internal fun isLocationAgeAnchoredFresh(
    elapsedAgeMs: Long?,
    sinceRequestStartElapsedMs: Long?,
    wallAgeMs: Long?,
    sinceRequestStartWallMs: Long?,
    maxPreRequestMs: Long,
    maxAbsoluteAgeMs: Long = LocationResponderService.STALE_FIX_AGE_MS
): Boolean {
    if (elapsedAgeMs != null) {
        if (elapsedAgeMs !in -5_000L..maxAbsoluteAgeMs) return false
        if (sinceRequestStartElapsedMs != null && sinceRequestStartElapsedMs < -maxPreRequestMs) {
            return false
        }
        return true
    }
    if (wallAgeMs != null) {
        if (wallAgeMs !in -30_000L..maxAbsoluteAgeMs) return false
        if (sinceRequestStartWallMs != null && sinceRequestStartWallMs < -maxPreRequestMs) {
            return false
        }
        return true
    }
    return false
}

internal fun isLocationAgeFresh(
    elapsedAgeMs: Long?,
    wallAgeMs: Long?,
    maxAgeMs: Long = LocationResponderService.STALE_FIX_AGE_MS
): Boolean = isLocationAgeAnchoredFresh(
    elapsedAgeMs = elapsedAgeMs,
    sinceRequestStartElapsedMs = null,
    wallAgeMs = wallAgeMs,
    sinceRequestStartWallMs = null,
    maxPreRequestMs = maxAgeMs,
    maxAbsoluteAgeMs = maxAgeMs
)

internal fun shouldReplaceBestCandidate(
    current: CandidateQuality?,
    incoming: CandidateQuality
): Boolean {
    if (current == null) return true
    if (incoming.isGnssSource && !current.isGnssSource) return true
    if (!incoming.isGnssSource && current.isGnssSource) return false

    if (incoming.accuracyMeters < current.accuracyMeters) return true
    if (incoming.accuracyMeters == current.accuracyMeters &&
        incoming.satellitesUsed > current.satellitesUsed
    ) {
        return true
    }
    if (incoming.accuracyMeters <= current.accuracyMeters + 2f &&
        incoming.satellitesUsed >= current.satellitesUsed &&
        incoming.elapsedRealtimeNanos > current.elapsedRealtimeNanos
    ) {
        return true
    }
    return false
}

internal fun shouldReplaceLivePoint(
    current: CandidateQuality?,
    incoming: CandidateQuality,
    liveGnssGraceNs: Long = LocationResponderService.LIVE_GNSS_GRACE_NS
): Boolean {
    if (current == null) return true
    if (incoming.isGnssSource) return true
    if (current.isGnssSource) {
        val elapsedSinceCurrentGnss = incoming.elapsedRealtimeNanos - current.elapsedRealtimeNanos
        return elapsedSinceCurrentGnss >= liveGnssGraceNs
    }
    return incoming.elapsedRealtimeNanos >= current.elapsedRealtimeNanos
}

internal fun shouldPreferStage1OverUncertainStage2(
    stage1IsFromCache: Boolean,
    stage1AccuracyMeters: Float,
    stage2IsGnss: Boolean,
    stage2AccuracyMeters: Float,
    uncertainSkipThresholdMeters: Float = LocationResponderService.UNCERTAIN_STAGE2_SKIP_THRESHOLD_M
): Boolean {
    if (stage2IsGnss) return false
    if (stage2AccuracyMeters <= uncertainSkipThresholdMeters) return false
    return !stage1IsFromCache && stage1AccuracyMeters <= stage2AccuracyMeters
}
