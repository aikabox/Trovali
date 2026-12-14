package com.example.ui

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.example.nfc.NfcHardwareStatus
import com.example.nfc.NfcProvisionedBundle
import com.example.nfc.NfcReaderController
import com.example.ui.components.TrovaliIcons
import com.example.ui.theme.StatusError
import com.example.ui.theme.StatusSuccess
import com.example.ui.theme.StatusWarning

@Composable
fun SetupWizardDialog(
    uiState: TrovaliUiState,
    onDismiss: () -> Unit,
    onSaveDeviceName: (String) -> Unit,
    onCompleteNfcSetup: (deviceName: String, bundle: NfcProvisionedBundle, onFinished: () -> Unit) -> Unit,
    onCompleteWizard: (deviceName: String, onFinished: () -> Unit) -> Unit,
    onRestoreFromBackup: (uri: Uri, onFinished: () -> Unit) -> Unit = { _, _ -> },
    onOpenManualSetupInAdvanced: () -> Unit
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    var step by remember { mutableIntStateOf(1) }
    var allRequiredPermissionsGranted by remember { mutableStateOf(false) }
    var deviceName by remember(uiState.localSettings.deviceName) {
        mutableStateOf(uiState.localSettings.deviceName)
    }

    val restoreBackupLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            onRestoreFromBackup(uri) {
                onDismiss()
            }
        }
    }

    var nfcStatus by remember { mutableStateOf(NfcReaderController.getStatus(context)) }
    var nfcTransferInProgress by remember { mutableStateOf(false) }
    var nfcErrorMessage by remember { mutableStateOf<String?>(null) }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                nfcStatus = NfcReaderController.getStatus(context)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val shouldListenNfc = step == 3 &&
        nfcStatus == NfcHardwareStatus.READY &&
        !uiState.credentials.isFullyConfigured &&
        !uiState.isCompletingWizard

    DisposableEffect(
        shouldListenNfc,
        uiState.localSettings.installationId,
        deviceName
    ) {
        val activity = NfcReaderController.findActivity(context)
        if (shouldListenNfc && activity != null && uiState.localSettings.installationId.isNotBlank()) {
            NfcReaderController.enableReaderMode(
                activity = activity,
                installationId = uiState.localSettings.installationId,
                deviceName = deviceName,
                onTransferStarted = {
                    nfcErrorMessage = null
                    nfcTransferInProgress = true
                },
                onSuccess = { bundle ->
                    nfcTransferInProgress = false
                    nfcErrorMessage = null
                    onCompleteNfcSetup(deviceName, bundle) {
                        onDismiss()
                    }
                },
                onError = { errMsg ->
                    nfcTransferInProgress = false
                    nfcErrorMessage = errMsg
                }
            )
        }
        onDispose {
            if (activity != null) {
                NfcReaderController.disableReaderMode(activity)
            }
        }
    }

    Dialog(
        onDismissRequest = {
            if (!uiState.isCompletingWizard && !nfcTransferInProgress) onDismiss()
        },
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
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "Configurazione guidata • Passo $step di 3",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.primary
                    )
                    LinearProgressIndicator(
                        progress = { step / 3f },
                        modifier = Modifier.fillMaxWidth()
                    )
                }

                when (step) {
                    1 -> {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Icon(
                                imageVector = TrovaliIcons.PhoneAndroid,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary
                            )
                            Text(
                                text = "Nome di questo dispositivo",
                                style = MaterialTheme.typography.titleLarge
                            )
                        }
                        Text(
                            text = "Scegli il nome con cui questo telefono apparirà sugli altri tuoi dispositivi.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        OutlinedTextField(
                            value = deviceName,
                            onValueChange = { deviceName = it },
                            label = { Text("Nome dispositivo") },
                            singleLine = true,
                            enabled = !uiState.isCompletingWizard,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("wizard_device_name_input")
                        )
                        HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.25f))
                        Text(
                            text = "Hai già esportato un file di configurazione da un'installazione precedente?",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        OutlinedButton(
                            onClick = { restoreBackupLauncher.launch(arrayOf("*/*")) },
                            enabled = !uiState.isCompletingWizard && !nfcTransferInProgress,
                            modifier = Modifier
                                .fillMaxWidth()
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("wizard_restore_backup_button")
                        ) {
                            Icon(
                                imageVector = TrovaliIcons.UploadFile,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("Ripristina configurazione da backup")
                        }
                        if (uiState.isCompletingWizard) {
                            WizardNfcStatusCard(
                                borderColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.5f),
                                title = "Ripristino configurazione in corso…",
                                detail = "Importazione dispositivi, credenziali cloud e registrazione notifiche.",
                                showSpinner = true
                            )
                        }
                    }

                    2 -> {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Icon(
                                imageVector = TrovaliIcons.Security,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary
                            )
                            Text(
                                text = "Permessi essenziali",
                                style = MaterialTheme.typography.titleLarge
                            )
                        }
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(max = 360.dp)
                                .verticalScroll(rememberScrollState())
                        ) {
                            PermissionChecklistContent(
                                onStatusChanged = { status ->
                                    allRequiredPermissionsGranted = status.allGranted
                                }
                            )
                        }
                    }

                    else -> {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Icon(
                                imageVector = TrovaliIcons.Nfc,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary
                            )
                            Text(
                                text = "Ricevi configurazione via NFC",
                                style = MaterialTheme.typography.titleLarge
                            )
                        }

                        if (uiState.credentials.isFullyConfigured) {
                            Surface(
                                shape = RoundedCornerShape(16.dp),
                                color = StatusSuccess.copy(alpha = 0.12f),
                                border = BorderStroke(1.dp, StatusSuccess.copy(alpha = 0.55f)),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Row(
                                    modifier = Modifier.padding(14.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Filled.CheckCircle,
                                        contentDescription = "Credenziali pronte",
                                        tint = StatusSuccess
                                    )
                                    Column {
                                        Text(
                                            text = "Credenziali già configurate",
                                            style = MaterialTheme.typography.titleSmall
                                        )
                                        Text(
                                            text = "Premi Completa per attivare Trovali.",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                }
                            }
                        } else {
                            Text(
                                text = "Sul Trovali già configurato apri Impostazioni → Configura nuovo telefono (NFC), scegli il ruolo e premi Autorizza. Poi avvicina i due telefoni sul retro.",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )

                            when {
                                uiState.isCompletingWizard -> {
                                    WizardNfcStatusCard(
                                        borderColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.5f),
                                        title = "Configurazione e associazione in corso…",
                                        detail = "Salvataggio cifrato, registrazione notifiche e collegamento automatico con l'altro telefono.",
                                        showSpinner = true
                                    )
                                }

                                nfcTransferInProgress -> {
                                    WizardNfcStatusCard(
                                        borderColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.5f),
                                        title = "Trasferimento NFC in corso…",
                                        detail = "Tieni i telefoni fermi sul retro per un istante.",
                                        showSpinner = true
                                    )
                                }

                                nfcStatus == NfcHardwareStatus.UNSUPPORTED -> {
                                    WizardNfcStatusCard(
                                        borderColor = StatusWarning.copy(alpha = 0.6f),
                                        title = "NFC non disponibile su questo telefono",
                                        detail = "Puoi configurare Trovali importando manualmente i due file JSON nella sezione Avanzate.",
                                        showSpinner = false
                                    )
                                }

                                nfcStatus == NfcHardwareStatus.DISABLED -> {
                                    WizardNfcStatusCard(
                                        borderColor = StatusWarning.copy(alpha = 0.6f),
                                        title = "NFC disattivato",
                                        detail = "Attiva l'NFC per ricevere la configurazione con un semplice tocco.",
                                        showSpinner = false
                                    )
                                    FilledTonalButton(
                                        onClick = {
                                            runCatching {
                                                context.startActivity(Intent(Settings.ACTION_NFC_SETTINGS))
                                            }
                                        },
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .defaultMinSize(minHeight = 48.dp)
                                            .testTag("wizard_enable_nfc_button")
                                    ) {
                                        Text("Attiva NFC")
                                    }
                                }

                                else -> {
                                    WizardNfcStatusCard(
                                        borderColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.45f),
                                        title = "In attesa di tocco NFC…",
                                        detail = "Appoggia il retro di questo telefono contro il retro del Trovali configurato.",
                                        showSpinner = true
                                    )
                                }
                            }

                            nfcErrorMessage?.let { err ->
                                Surface(
                                    shape = RoundedCornerShape(12.dp),
                                    color = StatusError.copy(alpha = 0.12f),
                                    border = BorderStroke(1.dp, StatusError.copy(alpha = 0.5f)),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Text(
                                        text = err,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = StatusError,
                                        modifier = Modifier.padding(12.dp)
                                    )
                                }
                            }

                            TextButton(
                                onClick = {
                                    onSaveDeviceName(deviceName)
                                    onOpenManualSetupInAdvanced()
                                },
                                enabled = !uiState.isCompletingWizard && !nfcTransferInProgress,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .defaultMinSize(minHeight = 48.dp)
                                    .testTag("wizard_manual_advanced_button")
                            ) {
                                Text("Configurazione da remoto tramite file? Vai ad Avanzate")
                            }
                        }
                    }
                }

                Spacer(modifier = Modifier.height(4.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    TextButton(
                        onClick = {
                            if (step == 1) {
                                onDismiss()
                            } else {
                                nfcErrorMessage = null
                                step -= 1
                            }
                        },
                        enabled = !uiState.isCompletingWizard && !nfcTransferInProgress,
                        modifier = Modifier.testTag("wizard_back_button")
                    ) {
                        Text(if (step == 1) "Annulla" else "Indietro")
                    }

                    when (step) {
                        1 -> {
                            Button(
                                onClick = {
                                    onSaveDeviceName(deviceName)
                                    step = 2
                                },
                                enabled = deviceName.trim().isNotEmpty() && !uiState.isCompletingWizard,
                                modifier = Modifier.testTag("wizard_next_button")
                            ) {
                                Text("Avanti")
                            }
                        }

                        2 -> {
                            Button(
                                onClick = {
                                    nfcStatus = NfcReaderController.getStatus(context)
                                    nfcErrorMessage = null
                                    step = 3
                                },
                                modifier = Modifier.testTag("wizard_next_button")
                            ) {
                                Text(if (allRequiredPermissionsGranted) "Avanti" else "Continua lo stesso")
                            }
                        }

                        else -> {
                            if (uiState.credentials.isFullyConfigured) {
                                Button(
                                    onClick = {
                                        onCompleteWizard(deviceName) {
                                            onDismiss()
                                        }
                                    },
                                    enabled = !uiState.isCompletingWizard,
                                    modifier = Modifier.testTag("wizard_finish_button")
                                ) {
                                    if (uiState.isCompletingWizard) {
                                        CircularProgressIndicator(
                                            modifier = Modifier.size(18.dp),
                                            strokeWidth = 2.dp,
                                            color = MaterialTheme.colorScheme.onPrimary
                                        )
                                        Spacer(modifier = Modifier.width(8.dp))
                                        Text("Configurazione…")
                                    } else {
                                        Text("Completa")
                                    }
                                }
                            } else if (nfcStatus == NfcHardwareStatus.UNSUPPORTED) {
                                Button(
                                    onClick = {
                                        onSaveDeviceName(deviceName)
                                        onOpenManualSetupInAdvanced()
                                    },
                                    modifier = Modifier.testTag("wizard_open_advanced_fallback_button")
                                ) {
                                    Text("Vai ad Avanzate")
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun WizardNfcStatusCard(
    borderColor: androidx.compose.ui.graphics.Color,
    title: String,
    detail: String,
    showSpinner: Boolean
) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(1.dp, borderColor),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            if (showSpinner) {
                CircularProgressIndicator(
                    modifier = Modifier.size(24.dp),
                    strokeWidth = 2.5.dp
                )
            } else {
                Icon(
                    imageVector = TrovaliIcons.Nfc,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(24.dp)
                )
            }
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(text = title, style = MaterialTheme.typography.titleSmall)
                Text(
                    text = detail,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}
