package com.example.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CameraFront
import androidx.compose.material.icons.outlined.CameraRear
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.Memory
import androidx.compose.material.icons.outlined.Mic
import androidx.compose.material.icons.outlined.ScreenShare
import androidx.compose.material.icons.outlined.Shield
import androidx.compose.material.icons.outlined.Storage
import androidx.compose.material.icons.outlined.Thermostat
import androidx.compose.material.icons.outlined.VerifiedUser
import androidx.compose.material.icons.rounded.BatteryChargingFull
import androidx.compose.material.icons.rounded.BatteryStd
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.RadioButtonChecked
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.data.EventSeverity
import com.example.data.RecordingEntity
import com.example.data.StorageManager
import com.example.recording.RecordingPhase
import com.example.ui.components.AsmitLogoBadge
import com.example.ui.components.GlassCard
import com.example.ui.components.LiveAudioMeter
import com.example.ui.components.MetricChip
import com.example.ui.components.SectionHeader
import com.example.ui.components.StatusPill
import com.example.ui.theme.AmberWarn
import com.example.ui.theme.CrimsonLive
import com.example.ui.theme.CyberCyan
import com.example.ui.theme.ElectricBlue
import com.example.ui.theme.ElectricPurple
import com.example.ui.theme.EmeraldSafe
import com.example.ui.theme.MutedSlate
import com.example.ui.theme.NavyBorder
import com.example.ui.theme.SilverText
import com.example.ui.viewmodel.AsmitUiState
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun DashboardScreen(
    state: AsmitUiState,
    hasCameraPermission: Boolean,
    hasMicPermission: Boolean,
    hasNotifPermission: Boolean,
    onGrantPermissionsOnly: () -> Unit,
    onToggleFrontModule: (Boolean) -> Unit,
    onToggleRearModule: (Boolean) -> Unit,
    onToggleScreenModule: (Boolean) -> Unit,
    onToggleAudioModule: (Boolean) -> Unit,
    onStartArmedAll: () -> Unit,
    onStartDualCamera: () -> Unit,
    onStartFrontCamera: () -> Unit,
    onStartRearCamera: () -> Unit,
    onStartScreenRecord: () -> Unit,
    onStartAudioRecord: () -> Unit,
    onPauseRecording: () -> Unit,
    onResumeRecording: () -> Unit,
    onStopRecording: () -> Unit,
    onLockNow: () -> Unit,
    onOpenLibrary: () -> Unit,
    onOpenEvents: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenRecording: (RecordingEntity) -> Unit,
    contentPadding: PaddingValues
) {
    val rec = state.recordingState
    val storage = state.storageStats
    val telemetry = state.telemetry
    val settings = state.settings
    val allPermissionsReady = hasCameraPermission && hasMicPermission && hasNotifPermission
    val anyModuleEnabled = settings.enableFrontCamera ||
        settings.enableRearCamera ||
        settings.enableScreenRecord ||
        settings.enableAudioRecord

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(
            start = 16.dp,
            end = 16.dp,
            top = contentPadding.calculateTopPadding() + 10.dp,
            bottom = contentPadding.calculateBottomPadding() + 24.dp
        ),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        // Top Brand Header
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    AsmitLogoBadge(size = 46.dp)
                    Spacer(Modifier.width(12.dp))
                    Column {
                        Text(
                            text = "ASMIT",
                            style = MaterialTheme.typography.headlineMedium,
                            color = SilverText,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = "Personal Security Vault",
                            style = MaterialTheme.typography.bodySmall,
                            color = MutedSlate
                        )
                    }
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    StatusPill(
                        label = if (rec.isActive) "LIVE" else "ARMED",
                        color = if (rec.isActive) CrimsonLive else EmeraldSafe,
                        isPulsing = rec.isActive
                    )
                    IconButton(
                        onClick = onLockNow,
                        modifier = Modifier.testTag("dashboard_lock_button")
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Lock,
                            contentDescription = "Lock ASMIT vault",
                            tint = SilverText
                        )
                    }
                }
            }
        }

        // Permissions Setup Banner (granting permissions NEVER auto-starts recording)
        if (!allPermissionsReady) {
            item {
                GlassCard(
                    borderColor = AmberWarn.copy(alpha = 0.55f),
                    backgroundColor = Color(0xE0161320)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.VerifiedUser,
                            contentDescription = null,
                            tint = AmberWarn,
                            modifier = Modifier.size(22.dp)
                        )
                        Spacer(Modifier.width(10.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Setup Permissions First",
                                style = MaterialTheme.typography.titleSmall,
                                color = SilverText
                            )
                            Text(
                                text = "Grant Camera, Mic, and Alert permissions here. Granting permissions won't start recording automatically.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MutedSlate
                            )
                        }
                    }
                    Spacer(Modifier.height(10.dp))
                    Button(
                        onClick = onGrantPermissionsOnly,
                        colors = ButtonDefaults.buttonColors(containerColor = ElectricPurple),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("grant_permissions_only_button")
                    ) {
                        Text("Grant Permissions")
                    }
                }
            }
        }

        // Security & Recording Session Hero Card
        item {
            GlassCard(
                borderColor = if (rec.isActive) CrimsonLive.copy(alpha = 0.65f) else ElectricPurple.copy(alpha = 0.45f),
                backgroundColor = Color(0xE00C1324),
                modifier = Modifier
                    .fillMaxWidth()
                    .animateContentSize()
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        modifier = Modifier.weight(1f),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(
                            modifier = Modifier
                                .size(38.dp)
                                .clip(RoundedCornerShape(11.dp))
                                .background(
                                    Brush.linearGradient(
                                        if (rec.isActive) listOf(CrimsonLive.copy(0.28f), ElectricPurple.copy(0.28f))
                                        else listOf(ElectricPurple.copy(0.28f), ElectricBlue.copy(0.28f))
                                    )
                                ),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Shield,
                                contentDescription = "Security status",
                                tint = if (rec.isActive) CrimsonLive else CyberCyan,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                        Spacer(Modifier.width(10.dp))
                        Column {
                            Text(
                                text = if (rec.isActive) {
                                    rec.activeModulesLabel.ifBlank { "${rec.category?.displayName ?: "Session"} Active" }
                                } else {
                                    "Vault Ready · Local Storage"
                                },
                                style = MaterialTheme.typography.titleMedium,
                                color = SilverText,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = if (rec.isActive) {
                                    "${rec.statusMessage} · Auto-saves on stop or phone lock"
                                } else {
                                    rec.statusMessage
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = MutedSlate,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = StorageManager.formatDuration(rec.elapsedMs),
                        style = MaterialTheme.typography.titleLarge,
                        color = if (rec.isActive) Color.White else MutedSlate
                    )
                }

                Spacer(Modifier.height(14.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = "Segment ${rec.segmentIndex} · ${StorageManager.formatBytes(rec.recordedBytes)}",
                        style = MaterialTheme.typography.labelMedium,
                        color = SilverText
                    )
                    Text(
                        text = "Limit ${StorageManager.formatBytes(rec.segmentLimitBytes)}",
                        style = MaterialTheme.typography.labelMedium,
                        color = ElectricBlue
                    )
                }
                Spacer(Modifier.height(6.dp))
                LinearProgressIndicator(
                    progress = { rec.segmentFraction },
                    color = if (rec.segmentFraction > 0.85f) AmberWarn else ElectricPurple,
                    trackColor = NavyBorder,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(7.dp)
                        .clip(CircleShape)
                )

                AnimatedVisibility(visible = rec.phase == RecordingPhase.RECORDING && rec.category?.name == "AUDIO") {
                    Column {
                        Spacer(Modifier.height(10.dp))
                        LiveAudioMeter(level = rec.audioLevel, modifier = Modifier.fillMaxWidth())
                    }
                }

                AnimatedVisibility(visible = rec.thermalNotice != null) {
                    Text(
                        text = rec.thermalNotice ?: "",
                        style = MaterialTheme.typography.bodySmall,
                        color = AmberWarn,
                        modifier = Modifier.padding(top = 8.dp)
                    )
                }

                AnimatedVisibility(visible = rec.isActive) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 14.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        OutlinedButton(
                            onClick = {
                                if (rec.phase == RecordingPhase.PAUSED) onResumeRecording()
                                else onPauseRecording()
                            },
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier
                                .weight(1f)
                                .testTag("hero_pause_resume_button")
                        ) {
                            Icon(
                                imageVector = if (rec.phase == RecordingPhase.PAUSED) Icons.Rounded.PlayArrow else Icons.Rounded.Pause,
                                contentDescription = null,
                                tint = SilverText,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(
                                text = if (rec.phase == RecordingPhase.PAUSED) "Resume" else "Pause",
                                color = SilverText
                            )
                        }
                        Button(
                            onClick = onStopRecording,
                            colors = ButtonDefaults.buttonColors(containerColor = CrimsonLive),
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier
                                .weight(1f)
                                .testTag("hero_stop_button")
                        ) {
                            Icon(Icons.Rounded.Stop, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Stop & Save")
                        }
                    }
                }

                if (!rec.isActive) {
                    Spacer(Modifier.height(12.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        StatusPill(
                            label = if (hasCameraPermission) "CAM READY" else "CAM OFF",
                            color = if (hasCameraPermission) EmeraldSafe else AmberWarn
                        )
                        StatusPill(
                            label = if (hasMicPermission) "MIC READY" else "MIC OFF",
                            color = if (hasMicPermission) EmeraldSafe else AmberWarn
                        )
                        StatusPill(
                            label = if (settings.autoStopOnPhoneLock) "AUTO-OFF LOCK" else "MANUAL STOP",
                            color = ElectricBlue
                        )
                    }
                }
            }
        }

        // Auto-Armed Multi-Module Session Card
        item {
            GlassCard(
                borderColor = CyberCyan.copy(alpha = 0.42f),
                backgroundColor = Color(0xE00D162B)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Auto-Monitoring Modules",
                            style = MaterialTheme.typography.titleMedium,
                            color = SilverText
                        )
                        Text(
                            text = "Enable modules below, then start together. Saves locally; stops automatically on phone lock or in-app Stop.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MutedSlate
                        )
                    }
                }
                Spacer(Modifier.height(10.dp))
                ModuleToggleRow(
                    icon = Icons.Outlined.CameraFront,
                    label = "Front Camera (480p H.264)",
                    permitted = hasCameraPermission,
                    checked = settings.enableFrontCamera,
                    onCheckedChange = onToggleFrontModule,
                    testTag = "module_toggle_front"
                )
                ModuleToggleRow(
                    icon = Icons.Outlined.CameraRear,
                    label = "Rear Camera (combined with Front into 1 MP4)",
                    permitted = hasCameraPermission,
                    checked = settings.enableRearCamera,
                    onCheckedChange = onToggleRearModule,
                    testTag = "module_toggle_rear"
                )
                ModuleToggleRow(
                    icon = Icons.Outlined.ScreenShare,
                    label = "Screen Recording (MediaProjection)",
                    permitted = true,
                    checked = settings.enableScreenRecord,
                    onCheckedChange = onToggleScreenModule,
                    testTag = "module_toggle_screen"
                )
                ModuleToggleRow(
                    icon = Icons.Outlined.Mic,
                    label = "Microphone Audio (AAC)",
                    permitted = hasMicPermission,
                    checked = settings.enableAudioRecord,
                    onCheckedChange = onToggleAudioModule,
                    testTag = "module_toggle_audio"
                )
                Spacer(Modifier.height(12.dp))
                Button(
                    onClick = if (rec.isActive) onStopRecording else onStartArmedAll,
                    enabled = rec.isActive || anyModuleEnabled,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = if (rec.isActive) CrimsonLive else ElectricBlue
                    ),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(50.dp)
                        .testTag("start_armed_all_button")
                ) {
                    Icon(
                        imageVector = if (rec.isActive) Icons.Rounded.Stop else Icons.Rounded.RadioButtonChecked,
                        contentDescription = null,
                        modifier = Modifier.size(20.dp)
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = if (rec.isActive) "Stop Session & Save to Local Vault"
                        else "Start All Enabled Modules"
                    )
                }
            }
        }

        // Quick Single-Module Capture Grid
        item {
            SectionHeader(
                title = "Single Module Capture",
                subtitle = "Start an individual stream directly"
            )
            Spacer(Modifier.height(10.dp))
            OutlinedButton(
                onClick = onStartDualCamera,
                enabled = !rec.isActive && hasCameraPermission,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("capture_dual_camera")
            ) {
                Icon(Icons.Outlined.CameraFront, null, tint = ElectricPurple, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text(
                    text = if (hasCameraPermission) "Front + Back Camera (1 Combined Video)" else "Front + Back Camera (Grant Camera first)",
                    color = if (!rec.isActive && hasCameraPermission) SilverText else MutedSlate
                )
            }
            Spacer(Modifier.height(10.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                CaptureTile(
                    title = "Front Camera",
                    subtitle = if (hasCameraPermission) "480p H.264" else "Grant Camera first",
                    icon = Icons.Outlined.CameraFront,
                    accent = ElectricPurple,
                    enabled = !rec.isActive && hasCameraPermission,
                    onClick = onStartFrontCamera,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("capture_front_camera")
                )
                CaptureTile(
                    title = "Rear Camera",
                    subtitle = if (hasCameraPermission) "480p H.264" else "Grant Camera first",
                    icon = Icons.Outlined.CameraRear,
                    accent = ElectricBlue,
                    enabled = !rec.isActive && hasCameraPermission,
                    onClick = onStartRearCamera,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("capture_rear_camera")
                )
            }
            Spacer(Modifier.height(12.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                CaptureTile(
                    title = "Screen Record",
                    subtitle = "MediaProjection",
                    icon = Icons.Outlined.ScreenShare,
                    accent = CyberCyan,
                    enabled = !rec.isActive,
                    onClick = onStartScreenRecord,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("capture_screen")
                )
                CaptureTile(
                    title = "Audio Only",
                    subtitle = if (hasMicPermission) "AAC 96 kbps" else "Grant Mic first",
                    icon = Icons.Outlined.Mic,
                    accent = EmeraldSafe,
                    enabled = !rec.isActive && hasMicPermission,
                    onClick = onStartAudioRecord,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("capture_audio")
                )
            }
        }

        // Storage Usage Card
        item {
            GlassCard(onClick = onOpenLibrary) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Outlined.Storage, null, tint = ElectricBlue, modifier = Modifier.size(20.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("Local App Vault Storage", style = MaterialTheme.typography.titleMedium, color = SilverText)
                    }
                    Text(
                        text = "${StorageManager.formatBytes(storage.vaultBytes)} used",
                        style = MaterialTheme.typography.labelMedium,
                        color = CyberCyan
                    )
                }
                Spacer(Modifier.height(10.dp))
                LinearProgressIndicator(
                    progress = { storage.deviceUsedFraction },
                    color = ElectricBlue,
                    trackColor = NavyBorder,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(7.dp)
                        .clip(CircleShape)
                )
                Spacer(Modifier.height(10.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = "Free: ${StorageManager.formatBytes(storage.availableDeviceBytes)}",
                        style = MaterialTheme.typography.labelSmall,
                        color = EmeraldSafe
                    )
                    Text(
                        text = "${storage.recordingCount} clips · Edit & save to device anytime",
                        style = MaterialTheme.typography.labelSmall,
                        color = MutedSlate
                    )
                }
            }
        }

        // Device & Vivo T3 Pro Telemetry Strip
        item {
            SectionHeader(
                title = if (telemetry.isVivoDevice) "Vivo Optimization" else "Device Health",
                subtitle = "${telemetry.manufacturer} ${telemetry.model} · Android ${telemetry.androidVersion}",
                actionLabel = "Tune",
                onAction = onOpenSettings
            )
            Spacer(Modifier.height(10.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                MetricChip(
                    icon = Icons.Outlined.Thermostat,
                    label = "THERMAL",
                    value = telemetry.thermalStatusLabel,
                    accent = if (telemetry.isThermallyThrottled) AmberWarn else EmeraldSafe,
                    modifier = Modifier.weight(1f)
                )
                MetricChip(
                    icon = Icons.Outlined.Memory,
                    label = "FREE RAM",
                    value = String.format(Locale.US, "%.1f GB", telemetry.availableRamMb / 1024.0),
                    accent = CyberCyan,
                    modifier = Modifier.weight(1f)
                )
                MetricChip(
                    icon = if (telemetry.isCharging) Icons.Rounded.BatteryChargingFull else Icons.Rounded.BatteryStd,
                    label = "BATTERY",
                    value = "${telemetry.batteryPercent}%",
                    accent = if (telemetry.batteryPercent < 20) AmberWarn else ElectricPurple,
                    modifier = Modifier.weight(1f)
                )
            }
        }

        // Previous Recordings Preview
        item {
            SectionHeader(
                title = "Recent Local Vault Clips",
                actionLabel = "Open Vault",
                onAction = onOpenLibrary
            )
            Spacer(Modifier.height(8.dp))
            if (state.recordings.isEmpty()) {
                GlassCard {
                    Text(
                        text = "Your local app vault is empty. Start a session above — recordings stay private inside ASMIT until you edit or save them to your device.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MutedSlate
                    )
                }
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    state.recordings.take(3).forEach { recItem ->
                        GlassCard(onClick = { onOpenRecording(recItem) }) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = recItem.title,
                                        style = MaterialTheme.typography.titleSmall,
                                        color = SilverText,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = "${recItem.categoryEnum.displayName} · ${StorageManager.formatDuration(recItem.durationMs)} · ${StorageManager.formatBytes(recItem.fileSizeBytes)}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MutedSlate
                                    )
                                }
                                Icon(Icons.Rounded.ChevronRight, null, tint = MutedSlate)
                            }
                        }
                    }
                }
            }
        }

        // Security Event History Preview
        item {
            SectionHeader(
                title = "Security Timeline",
                actionLabel = "Full Log",
                onAction = onOpenEvents
            )
            Spacer(Modifier.height(8.dp))
            if (state.events.isEmpty()) {
                GlassCard {
                    Text(
                        text = "No security events recorded yet.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MutedSlate
                    )
                }
            } else {
                GlassCard {
                    state.events.take(4).forEachIndexed { idx, ev ->
                        val color = when (ev.severityEnum) {
                            EventSeverity.SUCCESS -> EmeraldSafe
                            EventSeverity.WARNING -> AmberWarn
                            EventSeverity.ALERT -> CrimsonLive
                            EventSeverity.INFO -> ElectricBlue
                        }
                        val time = remember(ev.timestamp) {
                            SimpleDateFormat("HH:mm", Locale.US).format(Date(ev.timestamp))
                        }
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 6.dp),
                            verticalAlignment = Alignment.Top
                        ) {
                            Box(
                                modifier = Modifier
                                    .padding(top = 5.dp)
                                    .size(8.dp)
                                    .clip(CircleShape)
                                    .background(color)
                            )
                            Spacer(Modifier.width(10.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(ev.title, style = MaterialTheme.typography.titleSmall, color = SilverText)
                                Text(ev.details, style = MaterialTheme.typography.bodySmall, color = MutedSlate, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                            Text(time, style = MaterialTheme.typography.labelSmall, color = MutedSlate)
                        }
                        if (idx < minOf(3, state.events.lastIndex)) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(1.dp)
                                    .background(NavyBorder.copy(alpha = 0.45f))
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ModuleToggleRow(
    icon: ImageVector,
    label: String,
    permitted: Boolean,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    testTag: String
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = if (permitted) CyberCyan else AmberWarn,
            modifier = Modifier.size(18.dp)
        )
        Spacer(Modifier.width(10.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(label, style = MaterialTheme.typography.bodyMedium, color = SilverText)
            if (!permitted) {
                Text("Permission not granted yet", style = MaterialTheme.typography.labelSmall, color = AmberWarn)
            }
        }
        if (permitted && checked) {
            Icon(
                imageVector = Icons.Outlined.CheckCircle,
                contentDescription = "Ready",
                tint = EmeraldSafe,
                modifier = Modifier
                    .padding(end = 6.dp)
                    .size(16.dp)
            )
        }
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            colors = SwitchDefaults.colors(
                checkedThumbColor = Color.White,
                checkedTrackColor = ElectricPurple,
                uncheckedTrackColor = Color(0xFF1A243D)
            ),
            modifier = Modifier.testTag(testTag)
        )
    }
}

@Composable
private fun CaptureTile(
    title: String,
    subtitle: String,
    icon: ImageVector,
    accent: Color,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val alpha = if (enabled) 1f else 0.45f
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(18.dp))
            .background(Color(0xE00F1629))
            .border(1.dp, accent.copy(alpha = if (enabled) 0.42f else 0.16f), RoundedCornerShape(18.dp))
            .clickable(enabled = enabled, onClick = onClick)
            .padding(14.dp)
    ) {
        Column {
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(accent.copy(alpha = 0.16f * alpha)),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = title,
                    tint = accent.copy(alpha = alpha),
                    modifier = Modifier.size(22.dp)
                )
            }
            Spacer(Modifier.height(12.dp))
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                color = SilverText.copy(alpha = alpha),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.labelSmall,
                color = MutedSlate.copy(alpha = alpha),
                maxLines = 1
            )
        }
    }
}
