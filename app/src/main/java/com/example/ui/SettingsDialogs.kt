package com.example.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.example.BuildConfig
import com.example.data.model.DeviceRole
import com.example.data.model.LocalSettings
import com.example.data.model.PairRequestPayload
import com.example.data.model.PairedDeviceEntity
import com.example.data.model.SelfMembershipMode
import com.example.qr.QrCodeGenerator
import com.example.ui.components.TrovaliIcons
import com.example.ui.theme.StatusError
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun MyQrCodeDialog(
    deviceName: String,
    installationId: String,
    qrPayloadJson: String,
    onDismiss: () -> Unit,
    onCopied: (String) -> Unit,
    onRegenerateQr: () -> Unit
) {
    val context = LocalContext.current
    val qrBitmap = remember(qrPayloadJson) {
        QrCodeGenerator.generateBitmap(qrPayloadJson, sizePx = 680)
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("QR Code — $deviceName") },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                if (qrBitmap != null) {
                    Surface(
                        color = Color.White,
                        shape = RoundedCornerShape(16.dp),
                        tonalElevation = 2.dp,
                        modifier = Modifier.padding(vertical = 8.dp)
                    ) {
                        Image(
                            bitmap = qrBitmap.asImageBitmap(),
                            contentDescription = "QR Code personale del dispositivo",
                            modifier = Modifier
                                .size(216.dp)
                                .background(Color.White)
                                .padding(10.dp)
                        )
                    }
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = "Mostra o condividi questo QR personale con un altro telefono Trovali (Famiglia o Ospite). Solo chi autorizzi può aggiungerti.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = "ID: $installationId",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center
                    )
                    Spacer(modifier = Modifier.height(12.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedButton(
                            onClick = {
                                copyTextToClipboard(context, "Trovali QR JSON", qrPayloadJson)
                                onCopied("Dati QR copiati negli appunti.")
                            },
                            modifier = Modifier
                                .weight(1f)
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("copy_qr_json_button")
                        ) {
                            Icon(TrovaliIcons.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Copia")
                        }
                        Button(
                            onClick = {
                                val shareIntent = QrCodeGenerator.createShareIntent(
                                    context = context,
                                    deviceName = deviceName,
                                    qrBitmap = qrBitmap
                                )
                                if (shareIntent != null) {
                                    context.startActivity(Intent.createChooser(shareIntent, "Condividi QR Code"))
                                }
                            },
                            modifier = Modifier
                                .weight(1f)
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("share_qr_button")
                        ) {
                            Icon(Icons.Filled.Share, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Condividi")
                        }
                    }
                    Spacer(modifier = Modifier.height(8.dp))
                    TextButton(
                        onClick = onRegenerateQr,
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("regenerate_qr_button")
                    ) {
                        Icon(Icons.Filled.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Rigenera QR (invalida i precedenti)")
                    }
                } else {
                    Text(
                        text = "Token FCM non ancora pronto. Importa google-services.json e aggiorna la registrazione FCM.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.error,
                        textAlign = TextAlign.Center
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text("Chiudi")
            }
        }
    )
}

@Composable
fun QrRoleSelectionDialog(
    selection: PendingQrSelection,
    selfMembershipMode: SelfMembershipMode,
    onConfirmRole: (DeviceRole) -> Unit,
    onSendReverseRequest: (() -> Unit)?,
    onDismiss: () -> Unit
) {
    val targetName = selection.payload.name
    val isGuestSelf = selfMembershipMode == SelfMembershipMode.GUEST_ONLY

    AlertDialog(
        onDismissRequest = onDismiss,
        icon = {
            Icon(
                imageVector = if (isGuestSelf) TrovaliIcons.Person else TrovaliIcons.Group,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary
            )
        },
        title = {
            Text(
                text = if (isGuestSelf) {
                    "Aggiungi '$targetName' come Ospite"
                } else {
                    "Come vuoi aggiungere '$targetName'?"
                }
            )
        },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                if (isGuestSelf) {
                    Text(
                        text = "Questo telefono è configurato come Ospite: può aggiungere '$targetName' solo in modalità 1-a-1 (reciproca tra voi due, senza accesso a gruppi Famiglia).",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                } else {
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.35f)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Icon(TrovaliIcons.Group, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                                Text("Famiglia (reciproco su tutti)", style = MaterialTheme.typography.titleSmall)
                            }
                            Text(
                                text = "Collega '$targetName' con te e con tutti gli altri membri Famiglia. Gli Ospiti restano sempre esclusi.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Button(
                                onClick = { onConfirmRole(DeviceRole.FAMILY) },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .defaultMinSize(minHeight = 48.dp)
                                    .testTag("pair_as_family_button")
                            ) {
                                Text("Aggiungi come Famiglia")
                            }
                        }
                    }

                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = MaterialTheme.colorScheme.surfaceContainer,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.35f)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Icon(TrovaliIcons.Person, contentDescription = null, tint = MaterialTheme.colorScheme.secondary)
                                Text("Ospite (solo 1-a-1)", style = MaterialTheme.typography.titleSmall)
                            }
                            Text(
                                text = "Solo tu e '$targetName' potrete localizzarvi a vicenda. Gli altri membri della Famiglia non lo vedranno.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            FilledTonalButton(
                                onClick = { onConfirmRole(DeviceRole.GUEST) },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .defaultMinSize(minHeight = 48.dp)
                                    .testTag("pair_as_guest_button")
                            ) {
                                Text("Aggiungi come Ospite")
                            }
                        }
                    }

                    if (selfMembershipMode == SelfMembershipMode.UNASSIGNED && onSendReverseRequest != null) {
                        TextButton(
                            onClick = onSendReverseRequest,
                            modifier = Modifier
                                .fillMaxWidth()
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("send_reverse_pair_request_button")
                        ) {
                            Text(
                                text = "Chiedi a '$targetName' di aggiungermi",
                                textAlign = TextAlign.Center
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            if (isGuestSelf) {
                Button(
                    onClick = { onConfirmRole(DeviceRole.GUEST) },
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("pair_as_guest_button")
                ) {
                    Text("Aggiungi come Ospite")
                }
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier.defaultMinSize(minHeight = 48.dp)
            ) {
                Text("Annulla")
            }
        }
    )
}

@Composable
fun IncomingPairRequestDialog(
    request: PairRequestPayload,
    selfMembershipMode: SelfMembershipMode,
    onApprove: (DeviceRole) -> Unit,
    onReject: (alsoBan: Boolean) -> Unit
) {
    val senderName = request.originName.ifBlank { "Dispositivo Trovali" }
    val isGuestSelf = selfMembershipMode == SelfMembershipMode.GUEST_ONLY

    AlertDialog(
        onDismissRequest = { onReject(false) },
        icon = {
            Icon(
                imageVector = TrovaliIcons.QrCodeScanner,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary
            )
        },
        title = { Text("Richiesta di associazione") },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    text = "'$senderName' ha scansionato il tuo QR code e chiede di collegarsi.",
                    style = MaterialTheme.typography.bodyMedium
                )
                Text(
                    text = "ID: ${request.originId}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                if (!isGuestSelf) {
                    Button(
                        onClick = { onApprove(DeviceRole.FAMILY) },
                        modifier = Modifier
                            .fillMaxWidth()
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("approve_pair_family_button")
                    ) {
                        Icon(TrovaliIcons.Group, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("Accetta come Famiglia")
                    }
                }
                FilledTonalButton(
                    onClick = { onApprove(DeviceRole.GUEST) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("approve_pair_guest_button")
                ) {
                    Icon(TrovaliIcons.Person, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("Accetta come Ospite (1-a-1)")
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = { onReject(false) },
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("reject_pair_request_button")
            ) {
                Text("Rifiuta")
            }
        },
        dismissButton = {
            TextButton(
                onClick = { onReject(true) },
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("ban_pair_request_button")
            ) {
                Text("Espelli", color = StatusError)
            }
        }
    )
}

@Composable
fun RenameDialog(
    title: String,
    initialValue: String,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit
) {
    var value by remember(initialValue) { mutableStateOf(initialValue) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            OutlinedTextField(
                value = value,
                onValueChange = { value = it },
                singleLine = true,
                label = { Text("Nome dispositivo") },
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("rename_device_input")
            )
        },
        confirmButton = {
            Button(
                onClick = { onConfirm(value) },
                enabled = value.trim().isNotEmpty(),
                modifier = Modifier.testTag("confirm_rename_button")
            ) {
                Text("Salva")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Annulla")
            }
        }
    )
}

@Composable
fun TokenDetailsDialog(
    device: PairedDeviceEntity,
    onDismiss: () -> Unit,
    onCopied: (String) -> Unit
) {
    val context = LocalContext.current
    val roleLabel = if (device.isFamily) "Famiglia" else "Ospite (1-a-1)"
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Dettagli — ${device.name}") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Ruolo: $roleLabel", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                Text("ID installazione:", style = MaterialTheme.typography.labelMedium)
                Text(device.installationId, style = MaterialTheme.typography.labelSmall)
                Spacer(modifier = Modifier.height(4.dp))
                Text("Token FCM:", style = MaterialTheme.typography.labelMedium)
                Surface(
                    color = MaterialTheme.colorScheme.surfaceContainer,
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = device.fcmToken,
                        style = MaterialTheme.typography.labelSmall,
                        modifier = Modifier.padding(10.dp)
                    )
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    copyTextToClipboard(context, "Token FCM ${device.name}", device.fcmToken)
                    onCopied("Token FCM copiato.")
                    onDismiss()
                }
            ) {
                Icon(TrovaliIcons.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(modifier = Modifier.width(6.dp))
                Text("Copia token")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Chiudi")
            }
        }
    )
}

fun copyTextToClipboard(context: Context, label: String, text: String) {
    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    cm.setPrimaryClip(ClipData.newPlainText(label, text))
}

@Composable
fun UpdateDetailsDialog(
    localSettings: LocalSettings,
    onDismiss: () -> Unit,
    onIgnoreVersion: (Int) -> Unit,
    onOpenUpdater: (() -> Unit)? = null
) {
    val detectedCode = localSettings.latestKnownVersionCode
    val detectedName = localSettings.latestKnownVersionName
        .takeIf { it.isNotBlank() }
        ?.let { if (it.startsWith("build ")) it else "v$it" }
        ?: "build $detectedCode"
    val sourceName = localSettings.latestVersionSourceName.ifBlank { "Altro dispositivo Trovali" }
    val detectedDate = if (localSettings.latestVersionDetectedAtMillis > 0L) {
        SimpleDateFormat("dd/MM/yyyy HH:mm", Locale.getDefault())
            .format(Date(localSettings.latestVersionDetectedAtMillis))
    } else {
        "—"
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        icon = {
            Icon(
                imageVector = TrovaliIcons.SystemUpdate,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary
            )
        },
        title = { Text("Aggiornamento disponibile") },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = "Nuova versione rilevata: $detectedName (build $detectedCode)",
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.primary
                )
                Text(
                    text = "Versione installata: v${BuildConfig.VERSION_NAME} (build ${BuildConfig.VERSION_CODE})",
                    style = MaterialTheme.typography.bodyMedium
                )
                Text(
                    text = "Segnalata da: $sourceName",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text(
                    text = "Rilevata il: $detectedDate",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                HorizontalDivider(
                    modifier = Modifier.padding(vertical = 4.dp),
                    color = MaterialTheme.colorScheme.outline.copy(alpha = 0.25f)
                )
                Text(
                    text = "Puoi scaricare e installare la nuova versione direttamente da Impostazioni → Avanzate.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        },
        confirmButton = {
            if (onOpenUpdater != null) {
                Button(
                    onClick = {
                        onDismiss()
                        onOpenUpdater()
                    },
                    modifier = Modifier.testTag("update_details_open_updater_button")
                ) {
                    Text("Aggiorna ora")
                }
            } else {
                Button(
                    onClick = onDismiss,
                    modifier = Modifier.testTag("update_details_close_button")
                ) {
                    Text("Chiudi")
                }
            }
        },
        dismissButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                if (detectedCode > localSettings.dismissedUpdateVersionCode) {
                    TextButton(
                        onClick = {
                            onIgnoreVersion(detectedCode)
                            onDismiss()
                        },
                        modifier = Modifier.testTag("update_details_ignore_button")
                    ) {
                        Text("Nascondi banner")
                    }
                }
                if (onOpenUpdater != null) {
                    TextButton(
                        onClick = onDismiss,
                        modifier = Modifier.testTag("update_details_close_button")
                    ) {
                        Text("Chiudi")
                    }
                }
            }
        }
    )
}

@Composable
fun EditUpdateRepoDialog(
    currentCustomRepo: String,
    defaultRepo: String,
    onDismiss: () -> Unit,
    onSave: (String) -> Unit
) {
    var value by remember(currentCustomRepo, defaultRepo) {
        mutableStateOf(currentCustomRepo.ifBlank { defaultRepo })
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Repository aggiornamenti GitHub") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "Inserisci il nome del repository pubblico nel formato 'utente/Trovali' oppure l'URL GitHub.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                OutlinedTextField(
                    value = value,
                    onValueChange = { value = it },
                    singleLine = true,
                    label = { Text("Repository pubblico") },
                    placeholder = { Text("utente/Trovali") },
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("edit_update_repo_input")
                )
                if (defaultRepo.isNotBlank()) {
                    Text(
                        text = "Predefinito da build: $defaultRepo",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        },
        confirmButton = {
            Button(
                onClick = { onSave(value) },
                modifier = Modifier.testTag("confirm_update_repo_button")
            ) {
                Text("Salva")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Annulla")
            }
        }
    )
}
