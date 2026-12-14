package com.example.ui

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material.icons.filled.PlayArrow
import com.example.ui.components.TrovaliIcons
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.app.ActivityCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.example.permissions.PermissionChecker
import com.example.permissions.RequiredPermissionType
import com.example.permissions.RequiredPermissionsStatus
import com.example.ui.theme.StatusSuccess
import com.example.ui.theme.StatusWarning

@Composable
fun PermissionChecklistContent(
    modifier: Modifier = Modifier,
    onStatusChanged: ((RequiredPermissionsStatus) -> Unit)? = null
) {
    val context = LocalContext.current
    val activity = remember(context) { context.findActivity() }
    val lifecycleOwner = LocalLifecycleOwner.current

    var refreshTick by remember { mutableIntStateOf(0) }
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                refreshTick++
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    var status by remember {
        mutableStateOf(PermissionChecker.checkRequiredPermissionsSync(context))
    }

    LaunchedEffect(refreshTick) {
        status = PermissionChecker.checkAllRequiredPermissions(context)
        onStatusChanged?.invoke(status)
    }

    val fineLocationLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) { grants ->
        val granted = grants[Manifest.permission.ACCESS_FINE_LOCATION] == true
        refreshTick++
        if (!granted && activity != null &&
            !ActivityCompat.shouldShowRequestPermissionRationale(
                activity,
                Manifest.permission.ACCESS_FINE_LOCATION
            )
        ) {
            PermissionChecker.openAppDetailsSettings(context)
        }
    }

    val bgLocationLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        refreshTick++
        if (!granted && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && activity != null &&
            !ActivityCompat.shouldShowRequestPermissionRationale(
                activity,
                Manifest.permission.ACCESS_BACKGROUND_LOCATION
            )
        ) {
            PermissionChecker.openAppDetailsSettings(context)
        }
    }

    val notificationsLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        refreshTick++
        if (!granted && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && activity != null &&
            !ActivityCompat.shouldShowRequestPermissionRationale(
                activity,
                Manifest.permission.POST_NOTIFICATIONS
            )
        ) {
            PermissionChecker.openAppDetailsSettings(context)
        }
    }

    val unusedAppRestrictionsLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult()
    ) {
        refreshTick++
    }

    fun triggerPermissionAction(type: RequiredPermissionType) {
        when (type) {
            RequiredPermissionType.FINE_LOCATION -> {
                fineLocationLauncher.launch(
                    arrayOf(
                        Manifest.permission.ACCESS_FINE_LOCATION,
                        Manifest.permission.ACCESS_COARSE_LOCATION
                    )
                )
            }

            RequiredPermissionType.BACKGROUND_LOCATION -> {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    PermissionChecker.openAppDetailsSettings(context)
                } else if (Build.VERSION.SDK_INT == Build.VERSION_CODES.Q) {
                    bgLocationLauncher.launch(Manifest.permission.ACCESS_BACKGROUND_LOCATION)
                } else {
                    refreshTick++
                }
            }

            RequiredPermissionType.NOTIFICATIONS -> {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    notificationsLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                } else {
                    refreshTick++
                }
            }

            RequiredPermissionType.BATTERY_UNRESTRICTED -> {
                PermissionChecker.requestIgnoreBatteryOptimization(context)
            }

            RequiredPermissionType.UNUSED_APP_EXEMPT -> {
                runCatching {
                    unusedAppRestrictionsLauncher.launch(
                        PermissionChecker.createManageUnusedAppRestrictionsIntent(context)
                    )
                }.onFailure {
                    PermissionChecker.openAppDetailsSettings(context)
                }
            }
        }
    }

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "${status.grantedCount} di ${status.totalCount} permessi attivi",
                    style = MaterialTheme.typography.labelLarge,
                    color = if (status.allGranted) StatusSuccess else MaterialTheme.colorScheme.primary
                )
                Text(
                    text = "Fotocamera facoltativa",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            LinearProgressIndicator(
                progress = { status.grantedCount.toFloat() / status.totalCount.toFloat() },
                modifier = Modifier.fillMaxWidth(),
                color = if (status.allGranted) StatusSuccess else MaterialTheme.colorScheme.primary
            )
        }

        val nextMissing = status.nextMissing
        if (nextMissing != null) {
            Button(
                onClick = { triggerPermissionAction(nextMissing) },
                modifier = Modifier
                    .fillMaxWidth()
                    .minimumInteractiveComponentSize()
                    .testTag("permission_wizard_next_action_button")
            ) {
                Icon(
                    imageVector = Icons.Filled.PlayArrow,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = "Configura: ${nextMissing.shortLabel}",
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        } else {
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = StatusSuccess.copy(alpha = 0.14f),
                border = BorderStroke(1.dp, StatusSuccess.copy(alpha = 0.45f)),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Icon(
                        imageVector = Icons.Filled.CheckCircle,
                        contentDescription = null,
                        tint = StatusSuccess,
                        modifier = Modifier.size(22.dp)
                    )
                    Text(
                        text = "Tutti i permessi essenziali sono attivi. Trovali può rispondere anche a schermo spento.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }
            }
        }

        PermissionStepCard(
            stepNumber = 1,
            icon = TrovaliIcons.MyLocation,
            title = "Posizione precisa (GPS)",
            description = "Necessaria per acquisire le coordinate satellitari su richiesta.",
            granted = status.fineLocation,
            enabled = true,
            actionLabel = "Concedi",
            blockedHint = null,
            onAction = { triggerPermissionAction(RequiredPermissionType.FINE_LOCATION) },
            testTag = "permission_step_fine_location"
        )

        PermissionStepCard(
            stepNumber = 2,
            icon = Icons.Filled.LocationOn,
            title = "Posizione in background",
            description = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                "Nelle impostazioni tocca Autorizzazioni → Posizione → Consenti sempre."
            } else {
                "Consente di rispondere alle ricerche anche ad app chiusa."
            },
            granted = status.backgroundLocation,
            enabled = status.fineLocation,
            actionLabel = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) "Impostazioni" else "Concedi",
            blockedHint = if (!status.fineLocation) "Prima passo 1" else null,
            onAction = { triggerPermissionAction(RequiredPermissionType.BACKGROUND_LOCATION) },
            testTag = "permission_step_background_location"
        )

        PermissionStepCard(
            stepNumber = 3,
            icon = TrovaliIcons.NotificationsActive,
            title = "Notifiche",
            description = "Mostra l'avviso temporaneo durante il GPS remoto e gli avvisi su nuovi dispositivi o permessi.",
            granted = status.notifications,
            enabled = true,
            actionLabel = "Concedi",
            blockedHint = null,
            onAction = { triggerPermissionAction(RequiredPermissionType.NOTIFICATIONS) },
            testTag = "permission_step_notifications"
        )

        PermissionStepCard(
            stepNumber = 4,
            icon = TrovaliIcons.BatteryChargingFull,
            title = "Batteria senza restrizioni",
            description = "Impedisce al sistema (es. Samsung) di bloccare i push FCM quando il telefono è in standby.",
            granted = status.batteryUnrestricted,
            enabled = true,
            actionLabel = "Consenti",
            blockedHint = null,
            onAction = { triggerPermissionAction(RequiredPermissionType.BATTERY_UNRESTRICTED) },
            testTag = "permission_step_battery"
        )

        PermissionStepCard(
            stepNumber = 5,
            icon = TrovaliIcons.PauseCircle,
            title = "App attiva se inutilizzata",
            description = when {
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU ->
                    "Disattiva 'Metti in pausa attività app se non utilizzata' nelle info app per evitare la revoca dei permessi."
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.R ->
                    "Disattiva 'Rimuovi autorizzazioni se non usata' per evitare che Android spenga l'app dopo mesi di inattività."
                else ->
                    "Disattiva la rimozione automatica dei permessi se l'app non viene aperta per mesi."
            },
            granted = status.unusedAppRestrictionsDisabled,
            enabled = true,
            actionLabel = "Impostazioni",
            blockedHint = null,
            onAction = { triggerPermissionAction(RequiredPermissionType.UNUSED_APP_EXEMPT) },
            testTag = "permission_step_unused_app"
        )
    }
}

@Composable
private fun PermissionStepCard(
    stepNumber: Int,
    icon: ImageVector,
    title: String,
    description: String,
    granted: Boolean,
    enabled: Boolean,
    actionLabel: String,
    blockedHint: String?,
    onAction: () -> Unit,
    testTag: String
) {
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = if (granted) {
            MaterialTheme.colorScheme.surfaceContainerLow
        } else {
            MaterialTheme.colorScheme.surfaceContainer
        },
        border = BorderStroke(
            width = 1.dp,
            color = when {
                granted -> StatusSuccess.copy(alpha = 0.5f)
                enabled -> StatusWarning.copy(alpha = 0.65f)
                else -> MaterialTheme.colorScheme.outline.copy(alpha = 0.3f)
            }
        ),
        modifier = Modifier
            .fillMaxWidth()
            .testTag(testTag)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Surface(
                shape = CircleShape,
                color = if (granted) {
                    StatusSuccess.copy(alpha = 0.16f)
                } else {
                    MaterialTheme.colorScheme.primaryContainer
                },
                modifier = Modifier.size(34.dp)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    if (granted) {
                        Icon(
                            imageVector = Icons.Filled.CheckCircle,
                            contentDescription = "Permesso attivo",
                            tint = StatusSuccess,
                            modifier = Modifier.size(20.dp)
                        )
                    } else {
                        Icon(
                            imageVector = icon,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onPrimaryContainer,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            }

            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "$stepNumber. $title",
                    style = MaterialTheme.typography.titleSmall
                )
                Text(
                    text = description,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            if (granted) {
                Text(
                    text = "Attivo",
                    style = MaterialTheme.typography.labelMedium,
                    color = StatusSuccess,
                    modifier = Modifier.padding(horizontal = 6.dp)
                )
            } else if (!enabled && blockedHint != null) {
                Text(
                    text = blockedHint,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 4.dp)
                )
            } else {
                FilledTonalButton(
                    onClick = onAction,
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .testTag("${testTag}_button")
                ) {
                    Text(actionLabel)
                }
            }
        }
    }
}

@Composable
fun PermissionWizardDialog(
    onDismiss: () -> Unit
) {
    var allGranted by remember { mutableIntStateOf(0) }
    var isAllComplete = allGranted == 1

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 24.dp)
                .widthIn(max = 520.dp),
            shape = RoundedCornerShape(24.dp),
            color = MaterialTheme.colorScheme.surface,
            tonalElevation = 6.dp
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(24.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = MaterialTheme.colorScheme.primaryContainer,
                        modifier = Modifier.size(44.dp)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = TrovaliIcons.Security,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onPrimaryContainer,
                                modifier = Modifier.size(24.dp)
                            )
                        }
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Controllo permessi guidato",
                            style = MaterialTheme.typography.titleLarge
                        )
                        Text(
                            text = "Verifica i permessi essenziali per localizzare il telefono anche in standby.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 420.dp)
                        .verticalScroll(rememberScrollState())
                ) {
                    PermissionChecklistContent(
                        onStatusChanged = { status ->
                            allGranted = if (status.allGranted) 1 else 0
                        }
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (isAllComplete) {
                        Button(
                            onClick = onDismiss,
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .testTag("permission_wizard_done_button")
                        ) {
                            Text("Fine")
                        }
                    } else {
                        TextButton(
                            onClick = onDismiss,
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .testTag("permission_wizard_later_button")
                        ) {
                            Text("Più tardi")
                        }
                    }
                }
            }
        }
    }
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}
