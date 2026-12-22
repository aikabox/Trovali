package com.example.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.data.model.LocationRequestLogEntity
import com.example.data.model.LocationRequestLogKind
import com.example.data.model.LocationRequestLogOutcome
import com.example.ui.components.TrovaliIcons
import com.example.ui.theme.StatusError
import com.example.ui.theme.StatusSuccess
import com.example.ui.theme.StatusWarning
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.TimeZone

internal data class RequestLogDateGroup(
    val dateHeader: String,
    val entries: List<LocationRequestLogEntity>
)

internal fun formatRequestLogDateHeader(
    timestampMillis: Long,
    nowMillis: Long = System.currentTimeMillis(),
    timeZone: TimeZone = TimeZone.getDefault(),
    locale: Locale = Locale.ITALIAN
): String {
    val todayCal = Calendar.getInstance(timeZone, locale).apply { timeInMillis = nowMillis }
    val targetCal = Calendar.getInstance(timeZone, locale).apply { timeInMillis = timestampMillis }
    val todayDay = todayCal.get(Calendar.DAY_OF_YEAR)
    val todayYear = todayCal.get(Calendar.YEAR)
    val targetDay = targetCal.get(Calendar.DAY_OF_YEAR)
    val targetYear = targetCal.get(Calendar.YEAR)

    if (todayYear == targetYear && todayDay == targetDay) {
        return "Oggi"
    }
    val yesterdayCal = Calendar.getInstance(timeZone, locale).apply {
        timeInMillis = nowMillis
        add(Calendar.DAY_OF_YEAR, -1)
    }
    if (yesterdayCal.get(Calendar.YEAR) == targetYear &&
        yesterdayCal.get(Calendar.DAY_OF_YEAR) == targetDay
    ) {
        return "Ieri"
    }
    val pattern = if (todayYear == targetYear) "EEEE d MMM" else "d MMM yyyy"
    val formatted = SimpleDateFormat(pattern, locale).apply {
        this.timeZone = timeZone
    }.format(Date(timestampMillis))
    return formatted.replaceFirstChar { ch ->
        if (ch.isLowerCase()) ch.titlecase(locale) else ch.toString()
    }
}

internal fun groupRequestLogsByDate(
    entries: List<LocationRequestLogEntity>,
    nowMillis: Long = System.currentTimeMillis(),
    timeZone: TimeZone = TimeZone.getDefault(),
    locale: Locale = Locale.ITALIAN
): List<RequestLogDateGroup> {
    if (entries.isEmpty()) return emptyList()
    val groups = LinkedHashMap<String, MutableList<LocationRequestLogEntity>>()
    entries.forEach { entry ->
        val header = formatRequestLogDateHeader(
            timestampMillis = entry.requestedAtMillis,
            nowMillis = nowMillis,
            timeZone = timeZone,
            locale = locale
        )
        groups.getOrPut(header) { mutableListOf() }.add(entry)
    }
    return groups.map { (header, items) ->
        RequestLogDateGroup(dateHeader = header, entries = items)
    }
}

internal fun formatRequestLogTime(
    timestampMillis: Long,
    timeZone: TimeZone = TimeZone.getDefault(),
    locale: Locale = Locale.getDefault()
): String = SimpleDateFormat("HH:mm", locale).apply {
    this.timeZone = timeZone
}.format(Date(timestampMillis))

@Composable
fun RequestLogDialog(
    entries: List<LocationRequestLogEntity>,
    unreadSinceMillis: Long,
    notifyByDeviceId: Map<String, Boolean> = emptyMap(),
    onToggleNotifyOnRequest: (String, Boolean) -> Unit = { _, _ -> },
    onClearAll: () -> Unit,
    onDismiss: () -> Unit
) {
    var showClearConfirm by remember { mutableStateOf(false) }
    val grouped = remember(entries) { groupRequestLogsByDate(entries) }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            shape = RoundedCornerShape(24.dp),
            tonalElevation = 6.dp,
            color = MaterialTheme.colorScheme.surface,
            modifier = Modifier
                .padding(horizontal = 16.dp, vertical = 24.dp)
                .fillMaxWidth()
                .widthIn(max = 560.dp)
                .testTag("request_log_dialog")
        ) {
            Column(
                modifier = Modifier.padding(20.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Surface(
                        color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.6f),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.size(40.dp)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = TrovaliIcons.ReceiptLong,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(22.dp)
                            )
                        }
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Registro richieste",
                            style = MaterialTheme.typography.titleLarge,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = "Ultime 20 richieste ricevute",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    IconButton(
                        onClick = { showClearConfirm = true },
                        enabled = entries.isNotEmpty(),
                        modifier = Modifier.testTag("request_log_clear_button")
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Delete,
                            contentDescription = "Pulisci registro",
                            tint = if (entries.isNotEmpty()) {
                                MaterialTheme.colorScheme.error
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.38f)
                            }
                        )
                    }
                }

                Spacer(modifier = Modifier.height(12.dp))
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                if (grouped.isEmpty()) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 32.dp, horizontal = 12.dp)
                            .testTag("request_log_empty_state"),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Icon(
                            imageVector = TrovaliIcons.ReceiptLong,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f),
                            modifier = Modifier.size(36.dp)
                        )
                        Text(
                            text = "Nessuna richiesta registrata",
                            style = MaterialTheme.typography.titleMedium,
                            textAlign = TextAlign.Center
                        )
                        Text(
                            text = "Qui appariranno le ultime 20 richieste di posizione e gli eventuali tentativi non autorizzati, raggruppati per data.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center
                        )
                    }
                } else {
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 420.dp),
                        contentPadding = PaddingValues(vertical = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        grouped.forEach { group ->
                            item(key = "header_${group.dateHeader}") {
                                Text(
                                    text = group.dateHeader,
                                    style = MaterialTheme.typography.labelLarge,
                                    color = MaterialTheme.colorScheme.primary,
                                    fontWeight = FontWeight.SemiBold,
                                    modifier = Modifier.padding(top = 4.dp, bottom = 2.dp)
                                )
                            }
                            items(
                                items = group.entries,
                                key = { entry -> "entry_${entry.id}" }
                            ) { entry ->
                                val notifyEnabled = entry.requesterId
                                    .takeIf { it.isNotBlank() }
                                    ?.let { notifyByDeviceId[it] }
                                RequestLogItemCard(
                                    entry = entry,
                                    isNew = entry.requestedAtMillis > unreadSinceMillis,
                                    notifyEnabled = notifyEnabled,
                                    onToggleNotify = { next ->
                                        onToggleNotifyOnRequest(entry.requesterId, next)
                                    }
                                )
                            }
                        }
                    }
                }

                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                Spacer(modifier = Modifier.height(8.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End
                ) {
                    TextButton(
                        onClick = onDismiss,
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("request_log_close_button")
                    ) {
                        Text("Chiudi")
                    }
                }
            }
        }
    }

    if (showClearConfirm) {
        AlertDialog(
            onDismissRequest = { showClearConfirm = false },
            title = { Text("Pulisci registro") },
            text = { Text("Vuoi eliminare tutte le voci del registro richieste?") },
            confirmButton = {
                TextButton(
                    onClick = {
                        showClearConfirm = false
                        onClearAll()
                    },
                    modifier = Modifier.testTag("request_log_clear_confirm_button")
                ) {
                    Text("Pulisci", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { showClearConfirm = false },
                    modifier = Modifier.testTag("request_log_clear_cancel_button")
                ) {
                    Text("Annulla")
                }
            }
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun RequestLogItemCard(
    entry: LocationRequestLogEntity,
    isNew: Boolean,
    notifyEnabled: Boolean?,
    onToggleNotify: (Boolean) -> Unit
) {
    val outcome = entry.outcomeEnum
    val borderColor = if (outcome.isAuthorized) {
        MaterialTheme.colorScheme.outlineVariant
    } else if (outcome == LocationRequestLogOutcome.DENIED_DISABLED) {
        StatusWarning.copy(alpha = 0.55f)
    } else {
        StatusError.copy(alpha = 0.55f)
    }

    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, borderColor),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("request_log_item_${entry.id}")
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (isNew) {
                    Box(
                        modifier = Modifier
                            .size(8.dp)
                            .background(StatusWarning, CircleShape)
                    )
                }
                Text(
                    text = entry.requesterName.ifBlank { "Dispositivo sconosciuto" },
                    style = MaterialTheme.typography.titleSmall,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                if (notifyEnabled != null) {
                    val senderLabel = entry.requesterName.ifBlank { "questo dispositivo" }
                    IconButton(
                        onClick = { onToggleNotify(!notifyEnabled) },
                        modifier = Modifier.testTag("request_log_notify_toggle_${entry.requesterId}")
                    ) {
                        Icon(
                            imageVector = if (notifyEnabled) {
                                TrovaliIcons.Notifications
                            } else {
                                TrovaliIcons.NotificationsOff
                            },
                            contentDescription = if (notifyEnabled) {
                                "Disattiva notifiche silenziose per $senderLabel"
                            } else {
                                "Attiva notifiche silenziose per $senderLabel"
                            },
                            tint = if (notifyEnabled) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f)
                            },
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }
                Text(
                    text = formatRequestLogTime(entry.requestedAtMillis),
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1
                )
            }

            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                val kindLabel = when (entry.kindEnum) {
                    LocationRequestLogKind.SINGLE -> "Posizione"
                    LocationRequestLogKind.ONLINE_WATCH -> "Attesa online"
                    LocationRequestLogKind.LIVE -> "Live"
                }
                RequestLogPill(
                    label = kindLabel,
                    containerColor = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.7f),
                    contentColor = MaterialTheme.colorScheme.onSecondaryContainer
                )

                val (outcomeLabel, outcomeColor) = when (outcome) {
                    LocationRequestLogOutcome.AUTHORIZED -> "Autorizzata" to StatusSuccess
                    LocationRequestLogOutcome.DENIED_DISABLED -> "Non autorizzata" to StatusWarning
                    LocationRequestLogOutcome.DENIED_REMOVED -> "Rimossa (bloccata)" to StatusError
                    LocationRequestLogOutcome.DENIED_BANNED -> "Bannato (bloccato)" to StatusError
                    LocationRequestLogOutcome.DENIED_UNKNOWN -> "Sconosciuto (bloccato)" to StatusError
                }
                RequestLogPill(
                    label = outcomeLabel,
                    containerColor = outcomeColor.copy(alpha = 0.14f),
                    contentColor = outcomeColor
                )
            }
        }
    }
}

@Composable
private fun RequestLogPill(
    label: String,
    containerColor: Color,
    contentColor: Color
) {
    Surface(
        shape = RoundedCornerShape(8.dp),
        color = containerColor
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = contentColor,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
        )
    }
}
