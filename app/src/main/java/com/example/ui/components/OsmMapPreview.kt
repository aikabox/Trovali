package com.example.ui.components

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.graphics.Color as AndroidColor
import android.graphics.Paint
import android.net.Uri
import android.view.MotionEvent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.FilledTonalIconToggleButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.example.R
import com.example.data.model.LocationHistoryEntryEntity
import com.example.data.model.LocationProtocol
import com.example.data.model.MapLayerMode
import com.example.data.model.PairedDeviceEntity
import com.example.data.model.RequestStatus
import com.example.location.LiveTrackingState
import com.example.ui.theme.StatusWarning
import kotlinx.coroutines.delay
import org.osmdroid.tileprovider.MapTileProviderBasic
import org.osmdroid.tileprovider.tilesource.OnlineTileSourceBase
import org.osmdroid.tileprovider.tilesource.TileSourceFactory
import org.osmdroid.util.BoundingBox
import org.osmdroid.util.GeoPoint
import org.osmdroid.util.MapTileIndex
import org.osmdroid.views.CustomZoomButtonsController
import org.osmdroid.views.MapView
import org.osmdroid.views.overlay.Marker
import org.osmdroid.views.overlay.Polygon
import org.osmdroid.views.overlay.Polyline
import org.osmdroid.views.overlay.TilesOverlay
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

private fun arcGisRestTileSource(
    name: String,
    servicePath: String,
    maxZoom: Int = 18
): OnlineTileSourceBase = object : OnlineTileSourceBase(
    name,
    0,
    maxZoom,
    256,
    "",
    arrayOf(
        "https://services.arcgisonline.com/ArcGIS/rest/services/$servicePath/MapServer/tile/",
        "https://server.arcgisonline.com/ArcGIS/rest/services/$servicePath/MapServer/tile/"
    ),
    "Tiles © Esri"
) {
    override fun getTileURLString(pMapTileIndex: Long): String {
        return baseUrl +
            MapTileIndex.getZoom(pMapTileIndex) + "/" +
            MapTileIndex.getY(pMapTileIndex) + "/" +
            MapTileIndex.getX(pMapTileIndex)
    }
}

private val EsriWorldImageryTileSource = arcGisRestTileSource(
    name = "EsriWorldImagery",
    servicePath = "World_Imagery",
    maxZoom = 18
)

private val EsriWorldTransportationTileSource = arcGisRestTileSource(
    name = "EsriWorldTransportation",
    servicePath = "Reference/World_Transportation",
    maxZoom = 18
)

private val EsriWorldPlacesTileSource = arcGisRestTileSource(
    name = "EsriWorldPlaces",
    servicePath = "Reference/World_Boundaries_and_Places",
    maxZoom = 18
)

internal data class MapPillLabels(
    val stageText: String,
    val metricsText: String,
    val isCachedStale: Boolean
)

internal fun formatMapPillLabels(
    stage: String?,
    isLiveSession: Boolean,
    accuracyMeters: Float?,
    satellitesUsed: Int?,
    fixTimestampMillis: Long?,
    isPending: Boolean = false,
    isStage2Running: Boolean = false,
    trailPointCount: Int = 0
): MapPillLabels {
    val isCachedStale = stage == LocationProtocol.STAGE_FAST_CACHED ||
        stage == LocationProtocol.STAGE_FAST_CACHED_TIMEOUT
    val isZeroSats = satellitesUsed != null && satellitesUsed <= 0
    val isPoorAccuracy = accuracyMeters != null && accuracyMeters > 100f
    val isPreciseStage = stage == LocationProtocol.STAGE_PRECISE ||
        stage == LocationProtocol.STAGE_PRECISE_TIMEOUT
    val isUncertainWarning = isCachedStale || (isPreciseStage && isPoorAccuracy)

    val rawStageLabel = when {
        isPending -> "Richiesta inviata • In attesa della risposta…"
        isStage2Running && isCachedStale -> "Posizione obsoleta (cache) • Affinamento GPS…"
        isStage2Running -> "Posizione rapida • Affinamento GPS…"
        isPreciseStage && isZeroSats && isPoorAccuracy -> "Posizione incerta (solo rete)"
        isPreciseStage && isZeroSats -> "Posizione stimata (Wi-Fi/rete)"
        isPreciseStage && isPoorAccuracy -> "Posizione GPS imprecisa"
        stage == LocationProtocol.STAGE_PRECISE -> "Posizione precisa"
        stage == LocationProtocol.STAGE_PRECISE_TIMEOUT -> "Posizione precisa (timeout raggiunto)"
        stage == LocationProtocol.STAGE_FAST_CACHED_TIMEOUT -> "Posizione obsoleta (cache • timeout Fase 2)"
        stage == LocationProtocol.STAGE_FAST_CACHED -> "Posizione obsoleta (cache)"
        stage == LocationProtocol.STAGE_FAST_TIMEOUT -> "Posizione rapida (timeout Fase 2)"
        stage == LocationProtocol.STAGE_FAST -> "Posizione rapida"
        else -> "Ultima posizione"
    }
    val stageText = if (isLiveSession && !isPending) {
        "Live — $rawStageLabel"
    } else {
        rawStageLabel
    }
    val accText = accuracyMeters?.let { "±${it.roundToInt()} m" } ?: "—"
    val satText = satellitesUsed?.let { " • $it sat." } ?: ""
    val timeText = fixTimestampMillis?.let { formatTimestamp(it) } ?: "—"
    val trailSuffix = if (trailPointCount >= 2) {
        " • Scia $trailPointCount pt"
    } else {
        ""
    }
    return MapPillLabels(
        stageText = stageText,
        metricsText = "$accText$satText • $timeText$trailSuffix",
        isCachedStale = isUncertainWarning
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@SuppressLint("ClickableViewAccessibility")
@Composable
fun OsmMapPreview(
    device: PairedDeviceEntity?,
    liveTracking: LiveTrackingState? = null,
    locationHistory: List<LocationHistoryEntryEntity> = emptyList(),
    previewedHistoryEntry: LocationHistoryEntryEntity? = null,
    mapLayerMode: MapLayerMode = MapLayerMode.MAP,
    onMapLayerModeChange: (MapLayerMode) -> Unit = {},
    onStopLiveTracking: (() -> Unit)? = null,
    onSelectHistoryEntry: (LocationHistoryEntryEntity) -> Unit = {},
    onClearHistoryPreview: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val isDark = isSystemInDarkTheme()
    val liveTrackForDevice = liveTracking?.takeIf { it.deviceId == device?.installationId }
    val isLiveActiveForDevice = liveTrackForDevice?.isActive == true
    val activeHistoryPreview = previewedHistoryEntry?.takeIf {
        !isLiveActiveForDevice && device != null && it.deviceId == device.installationId
    }

    val displayLat = activeHistoryPreview?.latitude ?: device?.lastLatitude
    val displayLon = activeHistoryPreview?.longitude ?: device?.lastLongitude
    val displayAccuracyMeters = activeHistoryPreview?.accuracyMeters ?: device?.lastAccuracyMeters
    val displayStage = activeHistoryPreview?.stage ?: device?.lastStage
    val displayTimestampMillis = activeHistoryPreview?.fixTimestampMillis ?: device?.lastFixTimestampMillis
    val hasDisplayedCoords = displayLat != null && displayLon != null

    var mapViewRef by remember { mutableStateOf<MapView?>(null) }
    var lastZoomedDeviceId by remember { mutableStateOf<String?>(null) }
    var lastLiveSessionAnimated by remember { mutableStateOf<String?>(null) }
    var lastPreviewedEntryId by remember { mutableStateOf<Long?>(null) }
    var lastCameraSignature by remember { mutableStateOf<String?>(null) }
    var userDraggedMapDuringLive by remember { mutableStateOf(false) }
    var isHistoryExpanded by remember { mutableStateOf(false) }
    var showMarkerActionSheet by remember { mutableStateOf(false) }
    var nowMillis by remember { mutableLongStateOf(System.currentTimeMillis()) }

    LaunchedEffect(device?.installationId, isLiveActiveForDevice) {
        isHistoryExpanded = false
    }

    LaunchedEffect(device?.installationId, hasDisplayedCoords) {
        if (!hasDisplayedCoords) {
            showMarkerActionSheet = false
        }
    }

    LaunchedEffect(isLiveActiveForDevice) {
        if (isLiveActiveForDevice) {
            nowMillis = System.currentTimeMillis()
            while (true) {
                delay(1_000L)
                nowMillis = System.currentTimeMillis()
            }
        }
    }

    val hybridTransportProvider = remember(context) {
        MapTileProviderBasic(context.applicationContext, EsriWorldTransportationTileSource)
    }
    val hybridTransportOverlay = remember(hybridTransportProvider, context) {
        TilesOverlay(hybridTransportProvider, context.applicationContext).apply {
            loadingBackgroundColor = AndroidColor.TRANSPARENT
            loadingLineColor = AndroidColor.TRANSPARENT
        }
    }
    val hybridPlacesProvider = remember(context) {
        MapTileProviderBasic(context.applicationContext, EsriWorldPlacesTileSource)
    }
    val hybridPlacesOverlay = remember(hybridPlacesProvider, context) {
        TilesOverlay(hybridPlacesProvider, context.applicationContext).apply {
            loadingBackgroundColor = AndroidColor.TRANSPARENT
            loadingLineColor = AndroidColor.TRANSPARENT
        }
    }

    val mapView = remember {
        MapView(context).apply {
            setTileSource(
                if (mapLayerMode == MapLayerMode.HYBRID) {
                    EsriWorldImageryTileSource
                } else {
                    TileSourceFactory.MAPNIK
                }
            )
            setMultiTouchControls(true)
            zoomController.setVisibility(CustomZoomButtonsController.Visibility.NEVER)
            minZoomLevel = 3.0
            maxZoomLevel = 21.0
            controller.setZoom(6.0)
            controller.setCenter(GeoPoint(41.9028, 12.4964))
            setOnTouchListener { _, event ->
                if (event.action == MotionEvent.ACTION_MOVE) {
                    userDraggedMapDuringLive = true
                }
                false
            }
        }.also { mapViewRef = it }
    }

    DisposableEffect(lifecycleOwner, mapView, hybridTransportProvider, hybridPlacesProvider) {
        val completeHandler = mapView.tileRequestCompleteHandler
        if (completeHandler != null) {
            if (!hybridTransportProvider.tileRequestCompleteHandlers.contains(completeHandler)) {
                hybridTransportProvider.tileRequestCompleteHandlers.add(completeHandler)
            }
            if (!hybridPlacesProvider.tileRequestCompleteHandlers.contains(completeHandler)) {
                hybridPlacesProvider.tileRequestCompleteHandlers.add(completeHandler)
            }
        }
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> mapView.onResume()
                Lifecycle.Event.ON_PAUSE -> mapView.onPause()
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            if (completeHandler != null) {
                hybridTransportProvider.tileRequestCompleteHandlers.remove(completeHandler)
                hybridPlacesProvider.tileRequestCompleteHandlers.remove(completeHandler)
            }
            hybridTransportProvider.detach()
            hybridPlacesProvider.detach()
            mapView.onDetach()
        }
    }

    LaunchedEffect(mapLayerMode, isDark, mapView) {
        val targetTileSource = if (mapLayerMode == MapLayerMode.HYBRID) {
            EsriWorldImageryTileSource
        } else {
            TileSourceFactory.MAPNIK
        }
        val tileSourceChanged = mapView.tileProvider.tileSource.name() != targetTileSource.name()
        if (tileSourceChanged) {
            mapView.tileProvider.clearTileCache()
            mapView.setTileSource(targetTileSource)
            mapView.maxZoomLevel = 21.0
        }
        mapView.overlayManager.tilesOverlay.setColorFilter(
            if (mapLayerMode == MapLayerMode.MAP && isDark) TilesOverlay.INVERT_COLORS else null
        )
        mapView.invalidate()
        if (tileSourceChanged) {
            mapView.post {
                val currentZoom = mapView.zoomLevelDouble
                val nudgeZoom = if (currentZoom > mapView.minZoomLevel + 0.01) {
                    currentZoom - 0.0005
                } else {
                    currentZoom + 0.0005
                }
                mapView.controller.setZoom(nudgeZoom)
                mapView.controller.setZoom(currentZoom)
                mapView.postInvalidate()
            }
            delay(150L)
            mapView.postInvalidate()
        }
    }

    LaunchedEffect(device?.installationId, liveTrackForDevice?.sessionId) {
        userDraggedMapDuringLive = false
    }

    LaunchedEffect(
        device?.installationId,
        displayLat,
        displayLon,
        displayAccuracyMeters,
        displayStage,
        device?.lastFixTimestampMillis,
        activeHistoryPreview?.id,
        liveTrackForDevice?.sessionId,
        liveTrackForDevice?.points?.size,
        liveTrackForDevice?.isActive,
        mapLayerMode
    ) {
        mapView.overlays.clear()
        if (mapLayerMode == MapLayerMode.HYBRID) {
            mapView.overlays.add(hybridTransportOverlay)
            mapView.overlays.add(hybridPlacesOverlay)
        }

        if (activeHistoryPreview == null && liveTrackForDevice != null && liveTrackForDevice.points.isNotEmpty()) {
            val trailPoints = liveTrackForDevice.points.map { GeoPoint(it.latitude, it.longitude) }
            if (trailPoints.size >= 2) {
                val polyline = Polyline(mapView).apply {
                    setPoints(trailPoints)
                    outlinePaint.color = AndroidColor.argb(230, 11, 87, 208)
                    outlinePaint.strokeWidth = 10f
                    outlinePaint.strokeCap = Paint.Cap.ROUND
                    outlinePaint.strokeJoin = Paint.Join.ROUND
                    infoWindow = null
                }
                mapView.overlays.add(polyline)
            }
            trailPoints.dropLast(1).forEach { waypoint ->
                val dot = Polygon(mapView).apply {
                    points = Polygon.pointsAsCircle(waypoint, 2.5)
                    fillPaint.color = AndroidColor.argb(210, 11, 87, 208)
                    outlinePaint.color = AndroidColor.WHITE
                    outlinePaint.strokeWidth = 2f
                    infoWindow = null
                }
                mapView.overlays.add(dot)
            }
        }

        if (device != null && displayLat != null && displayLon != null) {
            val point = GeoPoint(displayLat, displayLon)
            val accuracyM = (displayAccuracyMeters ?: 25f).coerceAtLeast(5f).toDouble()

            val circlePolygon = Polygon(mapView).apply {
                points = Polygon.pointsAsCircle(point, accuracyM)
                if (activeHistoryPreview != null) {
                    fillPaint.color = AndroidColor.argb(42, 124, 77, 255)
                    outlinePaint.color = AndroidColor.argb(210, 124, 77, 255)
                } else {
                    fillPaint.color = AndroidColor.argb(46, 11, 87, 208)
                    outlinePaint.color = AndroidColor.argb(210, 11, 87, 208)
                }
                outlinePaint.strokeWidth = 3.5f
                infoWindow = null
            }
            mapView.overlays.add(circlePolygon)

            val isCachedStale = displayStage == LocationProtocol.STAGE_FAST_CACHED ||
                displayStage == LocationProtocol.STAGE_FAST_CACHED_TIMEOUT
            val displaySats = activeHistoryPreview?.satellitesUsed ?: device.lastSatellitesUsed
            val isUncertainNetwork = (displayStage == LocationProtocol.STAGE_PRECISE ||
                displayStage == LocationProtocol.STAGE_PRECISE_TIMEOUT) &&
                displaySats != null && displaySats <= 0 &&
                displayAccuracyMeters != null && displayAccuracyMeters > 100f
            val marker = Marker(mapView).apply {
                position = point
                title = if (activeHistoryPreview != null) {
                    "Storico • ${device.name}"
                } else {
                    device.name
                }
                snippet = buildString {
                    if (activeHistoryPreview != null) {
                        append("Storico • ")
                    }
                    when {
                        isCachedStale -> append("Posizione obsoleta (cache) • Precisione ±${accuracyM.roundToInt()} m")
                        isUncertainNetwork -> append("Posizione incerta (solo rete) • Precisione ±${accuracyM.roundToInt()} m")
                        else -> append("Precisione ±${accuracyM.roundToInt()} m")
                    }
                }
                infoWindow = null
                icon = ContextCompat.getDrawable(context, R.drawable.ic_map_marker_red)
                setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_BOTTOM)
                setOnMarkerClickListener { _, _ ->
                    showMarkerActionSheet = true
                    true
                }
            }
            mapView.overlays.add(marker)

            val cameraSignature = listOf(
                device.installationId,
                displayLat,
                displayLon,
                displayAccuracyMeters,
                displayStage,
                displayTimestampMillis,
                activeHistoryPreview?.id,
                liveTrackForDevice?.sessionId,
                liveTrackForDevice?.points?.size
            ).joinToString("|")

            val isIncrementalLiveFollow = activeHistoryPreview == null &&
                isLiveActiveForDevice &&
                lastZoomedDeviceId == device.installationId &&
                lastLiveSessionAnimated == liveTrackForDevice.sessionId &&
                lastPreviewedEntryId == null

            if (cameraSignature != lastCameraSignature) {
                lastCameraSignature = cameraSignature
                if (isIncrementalLiveFollow) {
                    if (!userDraggedMapDuringLive) {
                        mapView.post {
                            mapView.controller.animateTo(point)
                        }
                    }
                } else {
                    lastZoomedDeviceId = device.installationId
                    lastPreviewedEntryId = activeHistoryPreview?.id
                    if (isLiveActiveForDevice) {
                        lastLiveSessionAnimated = liveTrackForDevice.sessionId
                    }
                    val visualRadiusM = accuracyM.coerceAtLeast(90.0)
                    val zoomBoxPoints = Polygon.pointsAsCircle(point, visualRadiusM)
                    val bbox = BoundingBox.fromGeoPoints(zoomBoxPoints)
                    mapView.post {
                        runCatching {
                            mapView.zoomToBoundingBox(bbox, true, 64, 19.5, 1L)
                        }.onFailure {
                            mapView.controller.setZoom(computeZoomForAccuracy(accuracyM))
                            mapView.controller.animateTo(point)
                        }
                    }
                }
            }
        } else {
            lastPreviewedEntryId = activeHistoryPreview?.id
            lastCameraSignature = null
        }
        mapView.invalidate()
    }

    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(20.dp),
        tonalElevation = 2.dp,
        color = MaterialTheme.colorScheme.surfaceContainer
    ) {
        Box(modifier = Modifier.fillMaxSize()) {
            AndroidView(
                factory = { mapView },
                modifier = Modifier
                    .fillMaxSize()
                    .clip(RoundedCornerShape(20.dp))
                    .testTag("osm_map_view")
            )

            if (!hasDisplayedCoords) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(MaterialTheme.colorScheme.surfaceContainer.copy(alpha = 0.86f))
                        .padding(24.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center
                    ) {
                        Icon(
                            imageVector = TrovaliIcons.LocationSearching,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(44.dp)
                        )
                        Spacer(modifier = Modifier.height(12.dp))
                        Text(
                            text = if (device == null) {
                                "Seleziona un dispositivo per visualizzarne la posizione sulla mappa"
                            } else if (isLiveActiveForDevice) {
                                "Inseguimento Live avviato su ${device.name}. In attesa del primo punto GPS…"
                            } else if (device.statusEnum == RequestStatus.PENDING) {
                                "Richiesta inviata a ${device.name}. In attesa della prima posizione…"
                            } else {
                                "Nessuna posizione ancora ricevuta per ${device.name}. Premi Localizza."
                            },
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center
                        )
                    }
                }
            }

            if ((hasDisplayedCoords || isLiveActiveForDevice) && device != null) {
                val hasHistoryItems = !isLiveActiveForDevice && locationHistory.isNotEmpty()
                val latestEntry = locationHistory.firstOrNull()
                val currentIsFromLive = !device.isStage2Running &&
                    device.statusEnum != RequestStatus.PENDING &&
                    latestEntry?.isLiveSession == true &&
                    device.lastFixTimestampMillis == latestEntry.fixTimestampMillis

                Column(
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .fillMaxWidth()
                        .padding(start = 12.dp, top = 12.dp, end = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    // Top info pill over map
                    val pillColor = when {
                        isLiveActiveForDevice -> MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.95f)
                        activeHistoryPreview != null -> MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.96f)
                        else -> MaterialTheme.colorScheme.surface.copy(alpha = 0.92f)
                    }
                    val pillBorder = if (activeHistoryPreview != null) {
                        BorderStroke(1.5.dp, MaterialTheme.colorScheme.tertiary)
                    } else {
                        null
                    }

                    Surface(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .then(
                                if (hasHistoryItems) {
                                    Modifier
                                        .minimumInteractiveComponentSize()
                                        .clickable { isHistoryExpanded = !isHistoryExpanded }
                                } else {
                                    Modifier
                                }
                            )
                            .testTag("map_info_pill"),
                        shape = RoundedCornerShape(14.dp),
                        color = pillColor,
                        border = pillBorder,
                        tonalElevation = 4.dp
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            if (activeHistoryPreview != null) {
                                Icon(
                                    imageVector = TrovaliIcons.History,
                                    contentDescription = "Posizione storica",
                                    tint = MaterialTheme.colorScheme.onTertiaryContainer,
                                    modifier = Modifier.size(18.dp)
                                )
                            }

                            Column(modifier = Modifier.weight(1f)) {
                                if (isLiveActiveForDevice) {
                                    val remainingSec = liveTrackForDevice.remainingSeconds(nowMillis)
                                    Text(
                                        text = "LIVE • ${device.name} • Stop tra ${remainingSec}s",
                                        style = MaterialTheme.typography.labelLarge,
                                        color = MaterialTheme.colorScheme.onPrimaryContainer
                                    )
                                    val accText = device.lastAccuracyMeters?.let { "±${it.roundToInt()} m" } ?: "In attesa GPS"
                                    val pointsText = if (liveTrackForDevice.points.isNotEmpty()) {
                                        " • ${liveTrackForDevice.points.size} punti"
                                    } else {
                                        ""
                                    }
                                    Text(
                                        text = "$accText$pointsText",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.85f)
                                    )
                                } else if (activeHistoryPreview != null) {
                                    val previewLabels = formatMapPillLabels(
                                        stage = activeHistoryPreview.stage,
                                        isLiveSession = activeHistoryPreview.isLiveSession,
                                        accuracyMeters = activeHistoryPreview.accuracyMeters,
                                        satellitesUsed = activeHistoryPreview.satellitesUsed,
                                        fixTimestampMillis = activeHistoryPreview.fixTimestampMillis
                                    )
                                    Text(
                                        text = "Storico • ${device.name} — ${previewLabels.stageText}",
                                        style = MaterialTheme.typography.labelLarge,
                                        color = MaterialTheme.colorScheme.onTertiaryContainer
                                    )
                                    Text(
                                        text = previewLabels.metricsText,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onTertiaryContainer.copy(alpha = 0.85f)
                                    )
                                } else {
                                    val currentLabels = formatMapPillLabels(
                                        stage = device.lastStage,
                                        isLiveSession = currentIsFromLive,
                                        accuracyMeters = device.lastAccuracyMeters,
                                        satellitesUsed = device.lastSatellitesUsed,
                                        fixTimestampMillis = device.lastFixTimestampMillis,
                                        isPending = device.statusEnum == RequestStatus.PENDING,
                                        isStage2Running = device.isStage2Running,
                                        trailPointCount = liveTrackForDevice?.points?.size ?: 0
                                    )
                                    Text(
                                        text = "${device.name} — ${currentLabels.stageText}",
                                        style = MaterialTheme.typography.labelLarge,
                                        color = if (currentLabels.isCachedStale) {
                                            StatusWarning
                                        } else {
                                            MaterialTheme.colorScheme.onSurface
                                        }
                                    )
                                    Text(
                                        text = currentLabels.metricsText,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }

                            if (activeHistoryPreview != null) {
                                FilledTonalButton(
                                    onClick = {
                                        isHistoryExpanded = false
                                        onClearHistoryPreview()
                                    },
                                    colors = ButtonDefaults.filledTonalButtonColors(
                                        containerColor = MaterialTheme.colorScheme.tertiary,
                                        contentColor = MaterialTheme.colorScheme.onTertiary
                                    ),
                                    shape = RoundedCornerShape(10.dp),
                                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                                    modifier = Modifier
                                        .defaultMinSize(minHeight = 48.dp)
                                        .testTag("map_history_back_latest_button")
                                ) {
                                    Text("Ultima", maxLines = 1)
                                }
                            }

                            if (hasHistoryItems) {
                                Icon(
                                    imageVector = if (isHistoryExpanded) {
                                        TrovaliIcons.ExpandLess
                                    } else {
                                        TrovaliIcons.ExpandMore
                                    },
                                    contentDescription = if (isHistoryExpanded) {
                                        "Nascondi storico posizioni"
                                    } else {
                                        "Mostra ultime 3 posizioni"
                                    },
                                    tint = if (activeHistoryPreview != null) {
                                        MaterialTheme.colorScheme.onTertiaryContainer
                                    } else {
                                        MaterialTheme.colorScheme.onSurfaceVariant
                                    },
                                    modifier = Modifier.size(20.dp)
                                )
                            }

                            if (isLiveActiveForDevice && onStopLiveTracking != null) {
                                FilledTonalButton(
                                    onClick = onStopLiveTracking,
                                    colors = ButtonDefaults.filledTonalButtonColors(
                                        containerColor = MaterialTheme.colorScheme.error,
                                        contentColor = MaterialTheme.colorScheme.onError
                                    ),
                                    shape = RoundedCornerShape(10.dp),
                                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                                    modifier = Modifier
                                        .defaultMinSize(minHeight = 48.dp)
                                        .testTag("map_stop_live_button")
                                ) {
                                    Icon(
                                        imageVector = TrovaliIcons.Stop,
                                        contentDescription = null,
                                        modifier = Modifier.size(16.dp)
                                    )
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Text("Stop")
                                }
                            }
                        }
                    }

                    AnimatedVisibility(visible = isHistoryExpanded && hasHistoryItems) {
                        Surface(
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("map_history_dropdown"),
                            shape = RoundedCornerShape(14.dp),
                            color = MaterialTheme.colorScheme.surface.copy(alpha = 0.96f),
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                            tonalElevation = 6.dp
                        ) {
                            Column {
                                locationHistory.take(3).forEachIndexed { index, entry ->
                                    val isCurrentHead = index == 0
                                    val isSelectedPreview = activeHistoryPreview?.id == entry.id
                                    val isCurrentlyDisplayed = if (activeHistoryPreview != null) {
                                        isSelectedPreview
                                    } else {
                                        isCurrentHead
                                    }
                                    val rowLabels = formatMapPillLabels(
                                        stage = entry.stage,
                                        isLiveSession = entry.isLiveSession,
                                        accuracyMeters = entry.accuracyMeters,
                                        satellitesUsed = entry.satellitesUsed,
                                        fixTimestampMillis = entry.fixTimestampMillis
                                    )
                                    val rowBackground = when {
                                        isSelectedPreview -> MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.65f)
                                        isCurrentlyDisplayed -> MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f)
                                        else -> MaterialTheme.colorScheme.surface.copy(alpha = 0f)
                                    }
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .background(rowBackground)
                                            .defaultMinSize(minHeight = 48.dp)
                                            .clickable {
                                                isHistoryExpanded = false
                                                if (isCurrentHead) {
                                                    onClearHistoryPreview()
                                                } else {
                                                    onSelectHistoryEntry(entry)
                                                }
                                            }
                                            .padding(horizontal = 12.dp, vertical = 8.dp)
                                            .testTag("map_history_item_$index"),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                                    ) {
                                        Icon(
                                            imageVector = if (isCurrentHead) {
                                                TrovaliIcons.MyLocation
                                            } else {
                                                TrovaliIcons.History
                                            },
                                            contentDescription = if (isCurrentHead) {
                                                "Ultima posizione"
                                            } else {
                                                "Posizione precedente"
                                            },
                                            tint = when {
                                                isSelectedPreview -> MaterialTheme.colorScheme.tertiary
                                                isCurrentHead -> MaterialTheme.colorScheme.primary
                                                else -> MaterialTheme.colorScheme.onSurfaceVariant
                                            },
                                            modifier = Modifier.size(18.dp)
                                        )
                                        Column(modifier = Modifier.weight(1f)) {
                                            val titleText = if (isCurrentHead) {
                                                "Attuale — ${rowLabels.stageText}"
                                            } else {
                                                rowLabels.stageText
                                            }
                                            Text(
                                                text = titleText,
                                                style = MaterialTheme.typography.labelLarge,
                                                color = when {
                                                    isSelectedPreview -> MaterialTheme.colorScheme.onTertiaryContainer
                                                    rowLabels.isCachedStale -> StatusWarning
                                                    else -> MaterialTheme.colorScheme.onSurface
                                                }
                                            )
                                            Text(
                                                text = rowLabels.metricsText,
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                    }
                                    if (index < locationHistory.take(3).lastIndex) {
                                        HorizontalDivider(
                                            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f)
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }

            FilledTonalIconToggleButton(
                checked = mapLayerMode == MapLayerMode.HYBRID,
                onCheckedChange = { checked ->
                    onMapLayerModeChange(if (checked) MapLayerMode.HYBRID else MapLayerMode.MAP)
                },
                colors = IconButtonDefaults.filledTonalIconToggleButtonColors(
                    containerColor = MaterialTheme.colorScheme.secondaryContainer,
                    contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                    checkedContainerColor = MaterialTheme.colorScheme.primary,
                    checkedContentColor = MaterialTheme.colorScheme.onPrimary
                ),
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .padding(12.dp)
                    .size(48.dp)
                    .testTag("map_layer_toggle_button")
            ) {
                Icon(
                    imageVector = if (mapLayerMode == MapLayerMode.HYBRID) {
                        TrovaliIcons.Satellite
                    } else {
                        TrovaliIcons.Layers
                    },
                    contentDescription = if (mapLayerMode == MapLayerMode.HYBRID) {
                        "Vista Ibrida attiva, tocca per passare a Mappa"
                    } else {
                        "Vista Mappa attiva, tocca per passare a Ibrida"
                    }
                )
            }

            if (device != null && hasDisplayedCoords) {
                // Map zoom & recenter controls
                Column(
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    FilledTonalIconButton(
                        onClick = { mapViewRef?.controller?.zoomIn() },
                        modifier = Modifier
                            .size(48.dp)
                            .testTag("map_zoom_in_button")
                    ) {
                        Icon(Icons.Filled.Add, contentDescription = "Ingrandisci mappa")
                    }
                    FilledTonalIconButton(
                        onClick = { mapViewRef?.controller?.zoomOut() },
                        modifier = Modifier
                            .size(48.dp)
                            .testTag("map_zoom_out_button")
                    ) {
                        Icon(TrovaliIcons.Remove, contentDescription = "Riduci mappa")
                    }
                    FilledTonalIconButton(
                        onClick = {
                            userDraggedMapDuringLive = false
                            val lat = displayLat ?: return@FilledTonalIconButton
                            val lon = displayLon ?: return@FilledTonalIconButton
                            val point = GeoPoint(lat, lon)
                            val acc = (displayAccuracyMeters ?: 25f).coerceAtLeast(90f).toDouble()
                            val bbox = BoundingBox.fromGeoPoints(Polygon.pointsAsCircle(point, acc))
                            mapViewRef?.zoomToBoundingBox(bbox, true, 64, 19.5, 1L)
                        },
                        modifier = Modifier
                            .size(48.dp)
                            .testTag("map_recenter_button")
                    ) {
                        Icon(TrovaliIcons.MyLocation, contentDescription = "Ricentra su dispositivo")
                    }
                }
            }
        }
    }

    if (showMarkerActionSheet && device != null && displayLat != null && displayLon != null) {
        val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        val isHistory = activeHistoryPreview != null
        val coordsSubtitle = buildString {
            append(String.format(Locale.US, "%.6f, %.6f", displayLat, displayLon))
            displayAccuracyMeters?.let { append(" • ±${it.roundToInt()} m") }
            displayTimestampMillis?.let { append(" • ${formatTimestamp(it)}") }
        }
        ModalBottomSheet(
            onDismissRequest = { showMarkerActionSheet = false },
            sheetState = sheetState,
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(horizontal = 20.dp)
                    .padding(bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = if (isHistory) "Storico • ${device.name}" else device.name,
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = coordsSubtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                MarkerActionOptionRow(
                    icon = TrovaliIcons.OpenInNew,
                    title = "Apri in app Mappe",
                    subtitle = "Visualizza il punto in Google Maps, Waze o un'altra app mappe",
                    onClick = {
                        showMarkerActionSheet = false
                        launchOpenInMapsApp(
                            context = context,
                            deviceName = device.name,
                            latitude = displayLat,
                            longitude = displayLon,
                            isHistoryPreview = isHistory
                        )
                    },
                    modifier = Modifier.testTag("marker_menu_open_maps")
                )

                MarkerActionOptionRow(
                    icon = Icons.Filled.Share,
                    title = "Condividi posizione",
                    subtitle = "Scegli l'app con cui inviare coordinate e link (WhatsApp, SMS…)",
                    onClick = {
                        showMarkerActionSheet = false
                        launchShareLocationChooser(
                            context = context,
                            deviceName = device.name,
                            latitude = displayLat,
                            longitude = displayLon,
                            accuracyMeters = displayAccuracyMeters,
                            fixTimestampMillis = displayTimestampMillis,
                            isHistoryPreview = isHistory
                        )
                    },
                    modifier = Modifier.testTag("marker_menu_share")
                )
            }
        }
    }
}

@Composable
private fun MarkerActionOptionRow(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    title: String,
    subtitle: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .defaultMinSize(minHeight = 56.dp)
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f))
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = MaterialTheme.colorScheme.primaryContainer,
                modifier = Modifier.size(40.dp)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = icon,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onPrimaryContainer,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}


internal fun buildShareLocationText(
    deviceName: String,
    latitude: Double,
    longitude: Double,
    accuracyMeters: Float?,
    fixTimestampMillis: Long?,
    isHistoryPreview: Boolean
): String {
    val coords = String.format(Locale.US, "%.6f, %.6f", latitude, longitude)
    val prefix = if (isHistoryPreview) {
        "Posizione storica di $deviceName"
    } else {
        "Posizione di $deviceName"
    }
    val details = buildList {
        accuracyMeters?.let { add("±${it.roundToInt()} m") }
        fixTimestampMillis?.let { add(formatTimestamp(it)) }
    }.joinToString(" • ")
    val mapLink = String.format(Locale.US, "https://maps.google.com/?q=%.6f,%.6f", latitude, longitude)
    return buildString {
        append(prefix)
        if (details.isNotEmpty()) {
            append(" (")
            append(details)
            append(")")
        }
        append("\n")
        append(coords)
        append("\n")
        append(mapLink)
    }
}

private fun launchShareLocationChooser(
    context: Context,
    deviceName: String,
    latitude: Double,
    longitude: Double,
    accuracyMeters: Float?,
    fixTimestampMillis: Long?,
    isHistoryPreview: Boolean
) {
    val shareText = buildShareLocationText(
        deviceName = deviceName,
        latitude = latitude,
        longitude = longitude,
        accuracyMeters = accuracyMeters,
        fixTimestampMillis = fixTimestampMillis,
        isHistoryPreview = isHistoryPreview
    )
    val subject = if (isHistoryPreview) {
        "Posizione storica • $deviceName"
    } else {
        "Posizione • $deviceName"
    }
    val sendIntent = Intent(Intent.ACTION_SEND).apply {
        type = "text/plain"
        putExtra(Intent.EXTRA_SUBJECT, subject)
        putExtra(Intent.EXTRA_TEXT, shareText)
    }
    val chooserIntent = Intent.createChooser(sendIntent, "Condividi posizione")
    runCatching { context.startActivity(chooserIntent) }
}

private fun launchOpenInMapsApp(
    context: Context,
    deviceName: String,
    latitude: Double,
    longitude: Double,
    isHistoryPreview: Boolean
) {
    val labelText = if (isHistoryPreview) "Storico • $deviceName" else deviceName
    val encodedLabel = Uri.encode(labelText)
    val geoUri = Uri.parse(
        String.format(
            Locale.US,
            "geo:%.6f,%.6f?q=%.6f,%.6f(%s)",
            latitude,
            longitude,
            latitude,
            longitude,
            encodedLabel
        )
    )
    val openedGeo = runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, geoUri)) }.isSuccess
    if (!openedGeo) {
        val webUri = Uri.parse(
            String.format(Locale.US, "https://maps.google.com/?q=%.6f,%.6f", latitude, longitude)
        )
        runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, webUri)) }
    }
}

internal fun computeZoomForAccuracy(accuracyMeters: Double): Double = when {
    accuracyMeters <= 12.0 -> 19.5
    accuracyMeters <= 25.0 -> 18.5
    accuracyMeters <= 60.0 -> 17.2
    accuracyMeters <= 200.0 -> 15.5
    accuracyMeters <= 800.0 -> 13.8
    accuracyMeters <= 3000.0 -> 12.0
    else -> 10.2
}

private fun formatTimestamp(millis: Long): String {
    val formatter = SimpleDateFormat("dd/MM HH:mm:ss", Locale.getDefault())
    return formatter.format(Date(millis))
}
