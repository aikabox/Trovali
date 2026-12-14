package com.example.ui

import android.content.Intent
import android.provider.Settings
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.example.data.model.CloudCredentialsSummary
import com.example.data.model.DeviceRole
import com.example.data.model.SelfMembershipMode
import com.example.nfc.NfcHardwareStatus
import com.example.nfc.NfcProvisioningSessionManager
import com.example.nfc.NfcReaderController
import com.example.nfc.NfcSenderPhase
import com.example.nfc.NfcSenderSessionUiState
import com.example.ui.components.TrovaliIcons
import com.example.ui.theme.StatusError
import com.example.ui.theme.StatusSuccess
import com.example.ui.theme.StatusWarning
import kotlinx.coroutines.delay

@Composable
fun NfcSendProvisioningDialog(
    credentials: CloudCredentialsSummary,
    selfMembershipMode: SelfMembershipMode,
    fcmTokenReady: Boolean,
    senderState: NfcSenderSessionUiState,
    onArmSession: (DeviceRole) -> Unit,
    onDisarm: () -> Unit,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    var nfcStatus by remember { mutableStateOf(NfcReaderController.getStatus(context)) }
    val isGuestOnlyHost = selfMembershipMode == SelfMembershipMode.GUEST_ONLY
    var selectedRole by remember(isGuestOnlyHost) {
        mutableStateOf(if (isGuestOnlyHost) DeviceRole.GUEST else DeviceRole.FAMILY)
    }
    var nowMillis by remember { mutableLongStateOf(System.currentTimeMillis()) }

    DisposableEffect(lifecycleOwner, nfcStatus) {
        val activity = NfcReaderController.findActivity(context)
        if (activity != null && nfcStatus == NfcHardwareStatus.READY) {
            NfcReaderController.setPreferredHceService(activity, enable = true)
        }
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                val updated = NfcReaderController.getStatus(context)
                nfcStatus = updated
                if (activity != null && updated == NfcHardwareStatus.READY) {
                    NfcReaderController.setPreferredHceService(activity, enable = true)
                }
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            if (activity != null) {
                NfcReaderController.setPreferredHceService(activity, enable = false)
            }
            onDisarm()
        }
    }

    LaunchedEffect(senderState.phase, senderState.expiresAtMillis) {
        while (senderState.phase == NfcSenderPhase.ARMED) {
            nowMillis = System.currentTimeMillis()
            if (NfcProvisioningSessionManager.expireIfNeeded(nowMillis)) break
            delay(500L)
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        icon = {
            Icon(
                imageVector = TrovaliIcons.Nfc,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary
            )
        },
        title = { Text("Configura nuovo telefono (NFC)") },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text(
                    text = "Invia in modo cifrato le credenziali Firebase e associa subito un nuovo Trovali avvicinando i telefoni sul retro, senza creare file JSON.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                when {
                    !credentials.isFullyConfigured || !fcmTokenReady -> {
                        NfcStatusBanner(
                            color = StatusWarning,
                            title = "Configurazione locale incompleta",
                            detail = "Completa prima le credenziali cloud in Avanzate e verifica che il token FCM sia pronto."
                        )
                    }

                    nfcStatus == NfcHardwareStatus.UNSUPPORTED -> {
                        NfcStatusBanner(
                            color = StatusError,
                            title = "NFC non presente su questo telefono",
                            detail = "Questo dispositivo non dispone di hardware NFC. Puoi comunque esportare o condividere i file manualmente da Avanzate."
                        )
                    }

                    nfcStatus == NfcHardwareStatus.DISABLED -> {
                        NfcStatusBanner(
                            color = StatusWarning,
                            title = "NFC disattivato",
                            detail = "Attiva l'NFC nelle impostazioni di sistema per inviare la configurazione al nuovo dispositivo."
                        )
                        Button(
                            onClick = {
                                runCatching {
                                    context.startActivity(Intent(Settings.ACTION_NFC_SETTINGS))
                                }
                            },
                            modifier = Modifier
                                .fillMaxWidth()
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("nfc_sender_enable_settings_button")
                        ) {
                            Text("Attiva NFC")
                        }
                    }

                    else -> {
                        when (senderState.phase) {
                            NfcSenderPhase.IDLE,
                            NfcSenderPhase.ERROR -> {
                                if (senderState.phase == NfcSenderPhase.ERROR && !senderState.errorMessage.isNullOrBlank()) {
                                    NfcStatusBanner(
                                        color = StatusError,
                                        title = "Trasferimento non completato",
                                        detail = senderState.errorMessage
                                    )
                                }

                                Text(
                                    text = "Ruolo da assegnare al nuovo telefono",
                                    style = MaterialTheme.typography.labelLarge
                                )

                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    FilterChip(
                                        selected = selectedRole == DeviceRole.FAMILY,
                                        onClick = { if (!isGuestOnlyHost) selectedRole = DeviceRole.FAMILY },
                                        enabled = !isGuestOnlyHost,
                                        label = { Text("Famiglia") },
                                        leadingIcon = {
                                            Icon(
                                                imageVector = TrovaliIcons.Group,
                                                contentDescription = null,
                                                modifier = Modifier.size(18.dp)
                                            )
                                        },
                                        modifier = Modifier
                                            .weight(1f)
                                            .testTag("nfc_role_family_chip")
                                    )
                                    FilterChip(
                                        selected = selectedRole == DeviceRole.GUEST,
                                        onClick = { selectedRole = DeviceRole.GUEST },
                                        label = { Text("Ospite") },
                                        leadingIcon = {
                                            Icon(
                                                imageVector = TrovaliIcons.Person,
                                                contentDescription = null,
                                                modifier = Modifier.size(18.dp)
                                            )
                                        },
                                        modifier = Modifier
                                            .weight(1f)
                                            .testTag("nfc_role_guest_chip")
                                    )
                                }

                                Text(
                                    text = if (selectedRole == DeviceRole.FAMILY) {
                                        "Famiglia: entra nel gruppo condiviso e sincronizza gli altri membri Famiglia."
                                    } else {
                                        "Ospite: collegamento 1-a-1 solo con questo telefono, senza vedere altri membri."
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )

                                Button(
                                    onClick = { onArmSession(selectedRole) },
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .defaultMinSize(minHeight = 48.dp)
                                        .testTag("arm_nfc_send_button")
                                ) {
                                    Icon(
                                        imageVector = TrovaliIcons.Nfc,
                                        contentDescription = null,
                                        modifier = Modifier.size(18.dp)
                                    )
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Text("Autorizza invio NFC (2 min)")
                                }
                            }

                            NfcSenderPhase.ARMED -> {
                                val remainingSec = ((senderState.expiresAtMillis - nowMillis) / 1000L)
                                    .coerceAtLeast(0L)
                                val roleText = if (senderState.assignedRole == DeviceRole.FAMILY) {
                                    "Famiglia"
                                } else {
                                    "Ospite"
                                }
                                Surface(
                                    shape = RoundedCornerShape(16.dp),
                                    color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.5f),
                                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.4f)),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Column(
                                        modifier = Modifier.padding(14.dp),
                                        verticalArrangement = Arrangement.spacedBy(8.dp),
                                        horizontalAlignment = Alignment.CenterHorizontally
                                    ) {
                                        CircularProgressIndicator(modifier = Modifier.size(32.dp), strokeWidth = 3.dp)
                                        Text(
                                            text = "Pronto per il tocco NFC ($roleText)",
                                            style = MaterialTheme.typography.titleSmall
                                        )
                                        Text(
                                            text = "Appoggia il retro del nuovo telefono su questo dispositivo. Finestra attiva per ${remainingSec}s (1 solo invio).",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                }
                                OutlinedButton(
                                    onClick = onDisarm,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .defaultMinSize(minHeight = 48.dp)
                                ) {
                                    Text("Annulla invio")
                                }
                            }

                            NfcSenderPhase.TRANSFERRING -> {
                                val targetLabel = senderState.receiverName.ifBlank { "nuovo telefono" }
                                Surface(
                                    shape = RoundedCornerShape(16.dp),
                                    color = MaterialTheme.colorScheme.surfaceContainer,
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Column(
                                        modifier = Modifier.padding(14.dp),
                                        verticalArrangement = Arrangement.spacedBy(10.dp)
                                    ) {
                                        Text(
                                            text = "Trasferimento cifrato verso $targetLabel…",
                                            style = MaterialTheme.typography.titleSmall
                                        )
                                        LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                                        Text(
                                            text = "Tieni i due telefoni fermi ancora un istante.",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                }
                            }

                            NfcSenderPhase.TRANSFERRED_AWAITING_PAIR -> {
                                val targetLabel = senderState.receiverName.ifBlank { "Nuovo dispositivo" }
                                Surface(
                                    shape = RoundedCornerShape(16.dp),
                                    color = MaterialTheme.colorScheme.surfaceContainer,
                                    border = BorderStroke(1.dp, StatusSuccess.copy(alpha = 0.5f)),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Column(
                                        modifier = Modifier.padding(14.dp),
                                        verticalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                                        ) {
                                            CircularProgressIndicator(
                                                modifier = Modifier.size(18.dp),
                                                strokeWidth = 2.dp
                                            )
                                            Text(
                                                text = "Credenziali inviate a $targetLabel",
                                                style = MaterialTheme.typography.titleSmall
                                            )
                                        }
                                        Text(
                                            text = "Puoi separare i telefoni. Il nuovo Trovali si sta registrando e si assocerà automaticamente tra pochi secondi.",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                }
                            }

                            NfcSenderPhase.PAIRED -> {
                                val targetLabel = senderState.receiverName.ifBlank { "Nuovo dispositivo" }
                                val roleText = if (senderState.assignedRole == DeviceRole.FAMILY) {
                                    "Famiglia"
                                } else {
                                    "Ospite"
                                }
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
                                            contentDescription = "Associato",
                                            tint = StatusSuccess
                                        )
                                        Column {
                                            Text(
                                                text = "$targetLabel configurato e associato!",
                                                style = MaterialTheme.typography.titleSmall
                                            )
                                            Text(
                                                text = "Aggiunto come $roleText.",
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            if (senderState.phase == NfcSenderPhase.PAIRED) {
                Button(onClick = onDismiss) {
                    Text("Fine")
                }
            } else {
                TextButton(onClick = onDismiss) {
                    Text("Chiudi")
                }
            }
        }
    )
}

@Composable
private fun NfcStatusBanner(
    color: androidx.compose.ui.graphics.Color,
    title: String,
    detail: String
) {
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = color.copy(alpha = 0.12f),
        border = BorderStroke(1.dp, color.copy(alpha = 0.5f)),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Text(text = title, style = MaterialTheme.typography.titleSmall, color = color)
            Text(
                text = detail,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}
