package com.example.ui.screens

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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.BatterySaver
import androidx.compose.material.icons.outlined.Fingerprint
import androidx.compose.material.icons.outlined.Key
import androidx.compose.material.icons.outlined.Mic
import androidx.compose.material.icons.outlined.Pattern
import androidx.compose.material.icons.outlined.PrivacyTip
import androidx.compose.material.icons.outlined.Speed
import androidx.compose.material.icons.outlined.Storage
import androidx.compose.material.icons.outlined.Thermostat
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.recording.SegmentLimitOption
import com.example.recording.VivoOptimizer
import com.example.ui.components.AsmitLogoBadge
import com.example.ui.components.GlassCard
import com.example.ui.components.StatusPill
import com.example.ui.theme.AmberWarn
import com.example.ui.theme.CyberCyan
import com.example.ui.theme.ElectricBlue
import com.example.ui.theme.ElectricPurple
import com.example.ui.theme.EmeraldSafe
import com.example.ui.theme.MutedSlate
import com.example.ui.theme.NavyBorder
import com.example.ui.theme.SilverText
import com.example.ui.viewmodel.AsmitUiState

@Composable
fun SettingsScreen(
    state: AsmitUiState,
    onBiometricChanged: (Boolean) -> Unit,
    onAllowCredentialChanged: (Boolean) -> Unit,
    onTriggerOnPinChanged: (Boolean) -> Unit,
    onAutoStopOnLockChanged: (Boolean) -> Unit,
    onRequirePatternToStopChanged: (Boolean) -> Unit,
    onRecordAudioWithVideoChanged: (Boolean) -> Unit,
    onThermalGuardChanged: (Boolean) -> Unit,
    onSegmentLimitSelected: (Int) -> Unit,
    onChangePattern: () -> Unit,
    onRegenerateRecovery: () -> Unit,
    onMarkVivoBatteryReviewed: () -> Unit,
    onMarkVivoAutostartReviewed: () -> Unit,
    contentPadding: PaddingValues
) {
    val context = LocalContext.current
    val settings = state.settings
    val telemetry = state.telemetry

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
            Row(verticalAlignment = Alignment.CenterVertically) {
                AsmitLogoBadge(size = 44.dp)
                Spacer(Modifier.width(12.dp))
                Column {
                    Text("Settings & Privacy", style = MaterialTheme.typography.headlineMedium, color = SilverText)
                    Text("Configure security, segments, and Vivo optimization", style = MaterialTheme.typography.bodySmall, color = MutedSlate)
                }
            }
        }

        // Authentication & Pattern Lock
        item {
            GlassCard {
                Text("Authentication & Pattern Lock", style = MaterialTheme.typography.titleMedium, color = SilverText)
                Spacer(Modifier.height(10.dp))
                ToggleRow(
                    icon = Icons.Outlined.Fingerprint,
                    title = "Biometric Unlock",
                    subtitle = "Use Fingerprint or Face when supported by Android",
                    checked = settings.biometricEnabled,
                    onCheckedChange = onBiometricChanged,
                    testTag = "setting_biometric_toggle"
                )
                ToggleRow(
                    icon = Icons.Outlined.Pattern,
                    title = "Device PIN Fallback",
                    subtitle = "Allow system credential fallback inside BiometricPrompt",
                    checked = settings.allowDeviceCredentialFallback,
                    onCheckedChange = onAllowCredentialChanged,
                    testTag = "setting_credential_toggle"
                )
                ToggleRow(
                    icon = Icons.Outlined.Pattern,
                    title = "Start Security Session on PIN Fallback",
                    subtitle = "Only triggers when Android BiometricPrompt reliably verifies Device PIN (never on biometric)",
                    checked = settings.triggerOnDevicePinFallback,
                    onCheckedChange = onTriggerOnPinChanged,
                    testTag = "setting_pin_trigger_toggle"
                )
                ToggleRow(
                    icon = Icons.Outlined.Pattern,
                    title = "Auto-Stop on Phone Lock",
                    subtitle = "Automatically stop & save active recordings to local Vault when screen locks",
                    checked = settings.autoStopOnPhoneLock,
                    onCheckedChange = onAutoStopOnLockChanged,
                    testTag = "setting_autostop_lock_toggle"
                )
                ToggleRow(
                    icon = Icons.Outlined.Pattern,
                    title = "Require Pattern to Stop Recording",
                    subtitle = "Off by default so you can stop active recordings immediately",
                    checked = settings.requirePatternToStopRecording,
                    onCheckedChange = onRequirePatternToStopChanged,
                    testTag = "setting_pattern_stop_toggle"
                )
                Spacer(Modifier.height(8.dp))
                ActionRow(
                    icon = Icons.Outlined.Pattern,
                    title = "Change 3×3 Pattern",
                    subtitle = "Verify current pattern and set a new one",
                    onClick = onChangePattern,
                    testTag = "setting_change_pattern"
                )
                ActionRow(
                    icon = Icons.Outlined.Key,
                    title = "Regenerate Recovery Code",
                    subtitle = "Invalidates the previous recovery code",
                    onClick = onRegenerateRecovery,
                    testTag = "setting_regen_recovery"
                )
            }
        }

        // Recording & Segmented Storage
        item {
            GlassCard {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Outlined.Storage, null, tint = ElectricBlue, modifier = Modifier.size(20.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("Segmented Recording Storage", style = MaterialTheme.typography.titleMedium, color = SilverText)
                }
                Spacer(Modifier.height(4.dp))
                Text(
                    "Active recording stops safely when the segment limit is reached. Completed recordings are never auto-deleted.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MutedSlate
                )
                Spacer(Modifier.height(12.dp))
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    SegmentLimitOption.ALL.chunked(2).forEach { pair ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            pair.forEach { option ->
                                val selected = settings.segmentLimitMb == option.megabytes
                                Box(
                                    modifier = Modifier
                                        .weight(1f)
                                        .clip(RoundedCornerShape(12.dp))
                                        .background(if (selected) ElectricPurple.copy(alpha = 0.22f) else Color(0xFF0A0F1D))
                                        .border(
                                            1.dp,
                                            if (selected) ElectricPurple else NavyBorder,
                                            RoundedCornerShape(12.dp)
                                        )
                                        .clickable { onSegmentLimitSelected(option.megabytes) }
                                        .padding(12.dp)
                                        .testTag("segment_limit_${option.megabytes}")
                                ) {
                                    Column {
                                        Text(
                                            option.label,
                                            style = MaterialTheme.typography.titleSmall,
                                            color = if (selected) Color.White else SilverText,
                                            fontWeight = FontWeight.Bold
                                        )
                                        Text(
                                            option.hint,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = if (selected) CyberCyan else MutedSlate
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
                Spacer(Modifier.height(10.dp))
                ToggleRow(
                    icon = Icons.Outlined.Mic,
                    title = "Sync Microphone Audio with Video",
                    subtitle = "AAC 96 kbps synchronized track for Camera & Screen",
                    checked = settings.recordAudioWithVideo,
                    onCheckedChange = onRecordAudioWithVideoChanged,
                    testTag = "setting_audio_sync_toggle"
                )
                ToggleRow(
                    icon = Icons.Outlined.Thermostat,
                    title = "Thermal Guard",
                    subtitle = "Step down 480p bitrate/fps automatically when device heats up",
                    checked = settings.thermalGuardEnabled,
                    onCheckedChange = onThermalGuardChanged,
                    testTag = "setting_thermal_guard_toggle"
                )
            }
        }

        // Vivo T3 Pro 5G / Funtouch OS Optimization
        item {
            GlassCard {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Outlined.Speed, null, tint = CyberCyan, modifier = Modifier.size(20.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("Vivo T3 Pro 5G Tuning", style = MaterialTheme.typography.titleMedium, color = SilverText)
                    }
                    StatusPill(
                        label = if (telemetry.isVivoDevice) "VIVO" else "ANDROID",
                        color = if (telemetry.isVivoDevice) EmeraldSafe else ElectricBlue
                    )
                }
                Spacer(Modifier.height(6.dp))
                Text(
                    "Thermal: ${telemetry.thermalStatusLabel} · Temp: ${telemetry.batteryTempC}°C · Free RAM: ${telemetry.availableRamMb} MB · Recommended: ${telemetry.recommendedVideoBitrateBps / 1000} kbps @ ${telemetry.recommendedFps} fps",
                    style = MaterialTheme.typography.labelSmall,
                    color = MutedSlate
                )
                Spacer(Modifier.height(12.dp))
                OutlinedButton(
                    onClick = {
                        VivoOptimizer.openBatteryOptimizationSettings(context)
                        onMarkVivoBatteryReviewed()
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("vivo_battery_button")
                ) {
                    Icon(Icons.Outlined.BatterySaver, null, modifier = Modifier.size(18.dp), tint = if (telemetry.ignoringBatteryOptimizations) EmeraldSafe else AmberWarn)
                    Spacer(Modifier.width(8.dp))
                    Text(
                        if (telemetry.ignoringBatteryOptimizations) "Battery Optimization: Unrestricted"
                        else "Allow Unrestricted Battery Usage",
                        color = SilverText
                    )
                }
                Spacer(Modifier.height(8.dp))
                OutlinedButton(
                    onClick = {
                        VivoOptimizer.openVivoAppSettings(context)
                        onMarkVivoAutostartReviewed()
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("vivo_autostart_button")
                ) {
                    Icon(Icons.Outlined.Speed, null, modifier = Modifier.size(18.dp), tint = CyberCyan)
                    Spacer(Modifier.width(8.dp))
                    Text("Open Funtouch OS Background Settings", color = SilverText)
                }
            }
        }

        // Privacy Compliance & Logo Placeholder Info
        item {
            GlassCard {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Outlined.PrivacyTip, null, tint = EmeraldSafe, modifier = Modifier.size(20.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("Privacy & Transparency", style = MaterialTheme.typography.titleMedium, color = SilverText)
                }
                Spacer(Modifier.height(8.dp))
                Text(
                    "• All recordings require explicit user authorization and display standard Android 14/15/16 privacy indicators & foreground notifications.\n" +
                        "• Biometric unlock never triggers recording, and ASMIT never assumes generic device unlock broadcasts reveal PIN vs. fingerprint vs. face.\n" +
                        "• Replaceable Logo: swap res/drawable/asmit_logo.png anytime to update both the in-app badge and launcher icon.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MutedSlate
                )
            }
        }
    }
}

@Composable
private fun ToggleRow(
    icon: ImageVector,
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    testTag: String
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(icon, null, tint = ElectricPurple, modifier = Modifier.size(20.dp))
        Spacer(Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleSmall, color = SilverText)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MutedSlate)
        }
        Spacer(Modifier.width(8.dp))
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
private fun ActionRow(
    icon: ImageVector,
    title: String,
    subtitle: String,
    onClick: () -> Unit,
    testTag: String
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
            .padding(vertical = 10.dp, horizontal = 4.dp)
            .testTag(testTag),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(icon, null, tint = CyberCyan, modifier = Modifier.size(20.dp))
        Spacer(Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleSmall, color = SilverText)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MutedSlate)
        }
        Icon(Icons.Rounded.ChevronRight, null, tint = MutedSlate)
    }
}
