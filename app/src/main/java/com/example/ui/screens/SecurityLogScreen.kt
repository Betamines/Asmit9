package com.example.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.DeleteSweep
import androidx.compose.material.icons.outlined.Mic
import androidx.compose.material.icons.outlined.Notifications
import androidx.compose.material.icons.outlined.Storage
import androidx.compose.material.icons.outlined.Videocam
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.data.EventSeverity
import com.example.data.RecordingEntity
import com.example.data.SecurityEventEntity
import com.example.data.StorageManager
import com.example.data.StorageStats
import com.example.ui.components.GlassCard
import com.example.ui.components.MetricChip
import com.example.ui.components.SectionHeader
import com.example.ui.components.StatusPill
import com.example.ui.theme.AmberWarn
import com.example.ui.theme.CrimsonLive
import com.example.ui.theme.CyberCyan
import com.example.ui.theme.ElectricBlue
import com.example.ui.theme.EmeraldSafe
import com.example.ui.theme.MutedSlate
import com.example.ui.theme.NavyElevated
import com.example.ui.theme.SilverText
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun SecurityLogScreen(
    events: List<SecurityEventEntity>,
    recordings: List<RecordingEntity>,
    storageStats: StorageStats,
    hasCameraPermission: Boolean,
    hasMicPermission: Boolean,
    hasNotifPermission: Boolean,
    onRequestPermissions: () -> Unit,
    onClearLog: () -> Unit,
    contentPadding: PaddingValues
) {
    var confirmClear by remember { mutableStateOf(false) }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(
            start = 16.dp,
            end = 16.dp,
            top = contentPadding.calculateTopPadding() + 12.dp,
            bottom = contentPadding.calculateBottomPadding() + 24.dp
        ),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column {
                    Text("Security Dashboard", style = MaterialTheme.typography.headlineMedium, color = SilverText)
                    Text("Private audit trail, permissions, and session history", style = MaterialTheme.typography.bodySmall, color = MutedSlate)
                }
                IconButton(onClick = { confirmClear = true }, enabled = events.isNotEmpty()) {
                    Icon(Icons.Outlined.DeleteSweep, contentDescription = "Clear security log", tint = MutedSlate)
                }
            }
        }

        // Permission & Storage Audit
        item {
            GlassCard {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Permission & Storage Audit", style = MaterialTheme.typography.titleMedium, color = SilverText)
                    if (!hasCameraPermission || !hasMicPermission || !hasNotifPermission) {
                        TextButton(onClick = onRequestPermissions) {
                            Text("Grant", color = CyberCyan)
                        }
                    }
                }
                Spacer(Modifier.height(10.dp))
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    MetricChip(
                        icon = Icons.Outlined.Videocam,
                        label = "CAMERA",
                        value = if (hasCameraPermission) "Granted" else "Denied",
                        accent = if (hasCameraPermission) EmeraldSafe else AmberWarn,
                        modifier = Modifier.weight(1f)
                    )
                    MetricChip(
                        icon = Icons.Outlined.Mic,
                        label = "MIC",
                        value = if (hasMicPermission) "Granted" else "Denied",
                        accent = if (hasMicPermission) EmeraldSafe else AmberWarn,
                        modifier = Modifier.weight(1f)
                    )
                }
                Spacer(Modifier.height(8.dp))
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    MetricChip(
                        icon = Icons.Outlined.Notifications,
                        label = "ALERTS",
                        value = if (hasNotifPermission) "Enabled" else "Off",
                        accent = if (hasNotifPermission) EmeraldSafe else AmberWarn,
                        modifier = Modifier.weight(1f)
                    )
                    MetricChip(
                        icon = Icons.Outlined.Storage,
                        label = "FREE SPACE",
                        value = StorageManager.formatBytes(storageStats.availableDeviceBytes),
                        accent = ElectricBlue,
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        }

        // Session History
        if (recordings.isNotEmpty()) {
            item {
                SectionHeader(title = "Session History", subtitle = "${recordings.size} recorded segments")
            }
            items(recordings.take(8), key = { "sess_${it.id}" }) { rec ->
                val startStr = remember(rec.startedAt) {
                    SimpleDateFormat("MMM d, HH:mm:ss", Locale.US).format(Date(rec.startedAt))
                }
                val endStr = remember(rec.endedAt) {
                    SimpleDateFormat("HH:mm:ss", Locale.US).format(Date(rec.endedAt))
                }
                GlassCard {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(rec.title, style = MaterialTheme.typography.titleSmall, color = SilverText)
                            Text(
                                "$startStr → $endStr",
                                style = MaterialTheme.typography.labelSmall,
                                color = MutedSlate
                            )
                        }
                        Column(horizontalAlignment = Alignment.End) {
                            Text(
                                StorageManager.formatBytes(rec.fileSizeBytes),
                                style = MaterialTheme.typography.labelMedium,
                                color = CyberCyan,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                StorageManager.formatDuration(rec.durationMs),
                                style = MaterialTheme.typography.labelSmall,
                                color = MutedSlate
                            )
                        }
                    }
                }
            }
        }

        // Chronological Security Event Timeline
        item {
            SectionHeader(title = "Event Timeline", subtitle = "${events.size} logged events")
        }

        if (events.isEmpty()) {
            item {
                GlassCard {
                    Text(
                        "All unlock verifications, recording starts/stops, edits, and segment limits are logged privately on this device.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MutedSlate
                    )
                }
            }
        } else {
            items(events, key = { it.id }) { ev ->
                val color = when (ev.severityEnum) {
                    EventSeverity.SUCCESS -> EmeraldSafe
                    EventSeverity.WARNING -> AmberWarn
                    EventSeverity.ALERT -> CrimsonLive
                    EventSeverity.INFO -> ElectricBlue
                }
                val stamp = remember(ev.timestamp) {
                    SimpleDateFormat("MMM d · HH:mm:ss", Locale.US).format(Date(ev.timestamp))
                }
                GlassCard {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.Top
                    ) {
                        Box(
                            modifier = Modifier
                                .padding(top = 6.dp)
                                .size(9.dp)
                                .clip(CircleShape)
                                .background(color)
                        )
                        Spacer(Modifier.width(12.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(ev.title, style = MaterialTheme.typography.titleSmall, color = SilverText)
                                StatusPill(label = ev.severityEnum.name, color = color)
                            }
                            Spacer(Modifier.height(3.dp))
                            Text(ev.details, style = MaterialTheme.typography.bodySmall, color = MutedSlate)
                            Spacer(Modifier.height(4.dp))
                            Text(stamp, style = MaterialTheme.typography.labelSmall, color = CyberCyan)
                        }
                    }
                }
            }
        }
    }

    if (confirmClear) {
        AlertDialog(
            onDismissRequest = { confirmClear = false },
            containerColor = NavyElevated,
            title = { Text("Clear Security Event Log?", color = SilverText) },
            text = { Text("Your recorded media files will NOT be affected. Only timeline entries are removed.", color = MutedSlate) },
            confirmButton = {
                Button(
                    onClick = {
                        confirmClear = false
                        onClearLog()
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = CrimsonLive)
                ) { Text("Clear Log") }
            },
            dismissButton = {
                TextButton(onClick = { confirmClear = false }) { Text("Cancel", color = SilverText) }
            }
        )
    }
}
