package com.example.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Fingerprint
import androidx.compose.material.icons.outlined.Key
import androidx.compose.material.icons.outlined.Shield
import androidx.compose.material.icons.rounded.LockReset
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.example.ui.components.AsmitBackdrop
import com.example.ui.components.AsmitLogoBadge
import com.example.ui.components.GlassCard
import com.example.ui.components.PatternLockView
import com.example.ui.components.PatternVisualState
import com.example.ui.theme.CrimsonLive
import com.example.ui.theme.CyberCyan
import com.example.ui.theme.ElectricBlue
import com.example.ui.theme.ElectricPurple
import com.example.ui.theme.EmeraldSafe
import com.example.ui.theme.MutedSlate
import com.example.ui.theme.NavyBorder
import com.example.ui.theme.NavyElevated
import com.example.ui.theme.SilverText
import com.example.ui.viewmodel.LockMode
import kotlinx.coroutines.delay

@Composable
fun LockScreen(
    lockMode: LockMode,
    biometricAvailable: Boolean,
    biometricEnabled: Boolean,
    lockoutUntilEpochMs: Long,
    generatedRecoveryCode: String?,
    onPatternSubmitted: (List<Int>, (Boolean, String?) -> Unit) -> Unit,
    onRequestBiometric: () -> Unit,
    onEnterRecovery: () -> Unit,
    onSubmitRecoveryCode: (String, (Boolean, String) -> Unit) -> Unit,
    onCancelSubMode: () -> Unit,
    onDismissRecoveryCode: () -> Unit
) {
    val clipboard = LocalClipboardManager.current
    var visualState by remember { mutableStateOf(PatternVisualState.NORMAL) }
    var statusText by remember { mutableStateOf<String?>(null) }
    var errorTrigger by remember { mutableIntStateOf(0) }
    var recoveryInput by remember { mutableStateOf("") }
    var recoveryError by remember { mutableStateOf<String?>(null) }
    var copiedNotice by remember { mutableStateOf(false) }

    var remainingLockSeconds by remember { mutableLongStateOf(0L) }
    LaunchedEffect(lockoutUntilEpochMs) {
        while (true) {
            val rem = ((lockoutUntilEpochMs - System.currentTimeMillis()) / 1000L).coerceAtLeast(0L)
            remainingLockSeconds = rem
            if (rem == 0L) break
            delay(500L)
        }
    }

    LaunchedEffect(lockMode) {
        visualState = PatternVisualState.NORMAL
        statusText = null
        recoveryError = null
    }

    if (lockMode == LockMode.VERIFY_FOR_STOP ||
        lockMode == LockMode.CHANGE_PATTERN_VERIFY ||
        lockMode == LockMode.CHANGE_PATTERN_CREATE ||
        lockMode == LockMode.CHANGE_PATTERN_CONFIRM ||
        lockMode == LockMode.RECOVERY
    ) {
        BackHandler(onBack = onCancelSubMode)
    }

    val (headline, subtitle) = when (lockMode) {
        LockMode.SETUP_CREATE -> "Create Vault Pattern" to "Connect at least 4 dots to secure ASMIT"
        LockMode.SETUP_CONFIRM -> "Confirm Pattern" to "Draw your pattern again to lock it in"
        LockMode.CHANGE_PATTERN_VERIFY -> "Verify Current Pattern" to "Confirm your existing pattern first"
        LockMode.CHANGE_PATTERN_CREATE -> "New Vault Pattern" to "Connect at least 4 dots for your new pattern"
        LockMode.CHANGE_PATTERN_CONFIRM -> "Confirm New Pattern" to "Draw your new pattern once more"
        LockMode.VERIFY_FOR_STOP -> "Authorize Action" to "Verify your pattern or biometric to pause/stop recording"
        LockMode.RECOVERY -> "Pattern Recovery" to "Enter the recovery code generated during setup"
        else -> "ASMIT Vault Locked" to "Draw your pattern or verify with biometric"
    }

    AsmitBackdrop(modifier = Modifier.fillMaxSize()) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .windowInsetsPadding(WindowInsets.statusBars)
                .windowInsetsPadding(WindowInsets.navigationBars)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 24.dp, vertical = 20.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            AsmitLogoBadge(size = 76.dp, showGlowBorder = true)
            Spacer(Modifier.height(18.dp))

            AnimatedContent(targetState = headline, label = "lockTitle") { title ->
                Text(
                    text = title,
                    style = MaterialTheme.typography.headlineLarge,
                    color = SilverText,
                    textAlign = TextAlign.Center
                )
            }
            Spacer(Modifier.height(6.dp))
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodyMedium,
                color = MutedSlate,
                textAlign = TextAlign.Center
            )

            Spacer(Modifier.height(12.dp))

            if (remainingLockSeconds > 0L) {
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(12.dp))
                        .background(CrimsonLive.copy(alpha = 0.16f))
                        .border(1.dp, CrimsonLive.copy(alpha = 0.45f), RoundedCornerShape(12.dp))
                        .padding(horizontal = 14.dp, vertical = 8.dp)
                ) {
                    Text(
                        text = "Too many attempts · Wait ${remainingLockSeconds}s",
                        style = MaterialTheme.typography.labelMedium,
                        color = CrimsonLive
                    )
                }
            } else if (statusText != null) {
                val color = if (visualState == PatternVisualState.ERROR) CrimsonLive else CyberCyan
                Text(
                    text = statusText ?: "",
                    style = MaterialTheme.typography.labelMedium,
                    color = color,
                    textAlign = TextAlign.Center
                )
            }

            Spacer(Modifier.height(22.dp))

            if (lockMode == LockMode.RECOVERY) {
                GlassCard(modifier = Modifier.widthIn(max = 380.dp).fillMaxWidth()) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Rounded.LockReset, null, tint = ElectricPurple)
                        Spacer(Modifier.width(8.dp))
                        Text("Enter Recovery Code", style = MaterialTheme.typography.titleMedium, color = SilverText)
                    }
                    Spacer(Modifier.height(8.dp))
                    Text(
                        "No hidden bypasses exist. Only your saved one-time recovery code can reset the pattern.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MutedSlate
                    )
                    Spacer(Modifier.height(12.dp))
                    OutlinedTextField(
                        value = recoveryInput,
                        onValueChange = { recoveryInput = it.uppercase() },
                        placeholder = { Text("ASMIT-XXXX-XXXX-XXXX") },
                        singleLine = true,
                        isError = recoveryError != null,
                        supportingText = recoveryError?.let { { Text(it, color = CrimsonLive) } },
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = ElectricPurple,
                            unfocusedBorderColor = NavyBorder,
                            focusedTextColor = SilverText,
                            unfocusedTextColor = SilverText
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("recovery_code_input")
                    )
                    Spacer(Modifier.height(12.dp))
                    Button(
                        onClick = {
                            onSubmitRecoveryCode(recoveryInput) { ok, msg ->
                                if (ok) {
                                    recoveryInput = ""
                                    recoveryError = null
                                } else {
                                    recoveryError = msg
                                }
                            }
                        },
                        enabled = recoveryInput.length >= 10,
                        colors = ButtonDefaults.buttonColors(containerColor = ElectricPurple),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("recovery_submit_button")
                    ) {
                        Text("Verify & Reset Pattern")
                    }
                    Spacer(Modifier.height(4.dp))
                    TextButton(onClick = onCancelSubMode, modifier = Modifier.align(Alignment.CenterHorizontally)) {
                        Text("Back to Pattern Lock", color = MutedSlate)
                    }
                }
            } else {
                GlassCard(
                    backgroundColor = Color(0xCC0A1020),
                    borderColor = NavyBorder.copy(alpha = 0.9f),
                    modifier = Modifier.widthIn(max = 340.dp)
                ) {
                    PatternLockView(
                        visualState = visualState,
                        enabled = remainingLockSeconds == 0L,
                        errorTrigger = errorTrigger,
                        onPatternComplete = { nodes ->
                            onPatternSubmitted(nodes) { ok, msg ->
                                if (ok) {
                                    visualState = PatternVisualState.SUCCESS
                                    statusText = msg
                                } else {
                                    visualState = PatternVisualState.ERROR
                                    statusText = msg
                                    errorTrigger++
                                }
                            }
                        },
                        modifier = Modifier.align(Alignment.CenterHorizontally)
                    )
                }

                Spacer(Modifier.height(20.dp))

                if (lockMode == LockMode.LOCKED || lockMode == LockMode.VERIFY_FOR_STOP) {
                    if (biometricAvailable && biometricEnabled) {
                        Button(
                            onClick = onRequestBiometric,
                            colors = ButtonDefaults.buttonColors(containerColor = ElectricBlue),
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier
                                .widthIn(max = 280.dp)
                                .fillMaxWidth()
                                .height(50.dp)
                                .testTag("biometric_unlock_button")
                        ) {
                            Icon(Icons.Outlined.Fingerprint, contentDescription = "Biometric unlock")
                            Spacer(Modifier.width(8.dp))
                            Text("Fingerprint / Face / PIN")
                        }
                        Spacer(Modifier.height(10.dp))
                    }

                    Row(
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        if (lockMode == LockMode.LOCKED) {
                            TextButton(
                                onClick = onEnterRecovery,
                                modifier = Modifier.testTag("forgot_pattern_button")
                            ) {
                                Icon(Icons.Outlined.Key, null, tint = MutedSlate, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Recovery Code", color = MutedSlate)
                            }
                        } else {
                            OutlinedButton(
                                onClick = onCancelSubMode,
                                modifier = Modifier.testTag("cancel_verify_button")
                            ) {
                                Text("Cancel", color = SilverText)
                            }
                        }
                    }
                } else if (lockMode == LockMode.CHANGE_PATTERN_VERIFY ||
                    lockMode == LockMode.CHANGE_PATTERN_CREATE ||
                    lockMode == LockMode.CHANGE_PATTERN_CONFIRM
                ) {
                    TextButton(onClick = onCancelSubMode) {
                        Text("Cancel", color = MutedSlate)
                    }
                }

                Spacer(Modifier.height(14.dp))
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Center
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Shield,
                        contentDescription = null,
                        tint = EmeraldSafe,
                        modifier = Modifier.size(14.dp)
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = "Biometric unlock never triggers intruder recording",
                        style = MaterialTheme.typography.bodySmall,
                        color = MutedSlate
                    )
                }
            }
        }
    }

    if (generatedRecoveryCode != null) {
        AlertDialog(
            onDismissRequest = onDismissRecoveryCode,
            containerColor = NavyElevated,
            title = {
                Text("Save Your Recovery Code", color = SilverText, fontWeight = FontWeight.Bold)
            },
            text = {
                Column {
                    Text(
                        "ASMIT has no hidden backdoor or default pattern. Store this one-time code safely offline to reset your pattern if you forget it.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MutedSlate
                    )
                    Spacer(Modifier.height(14.dp))
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .background(Color(0xFF0A0F1D))
                            .border(1.dp, ElectricPurple.copy(alpha = 0.6f), RoundedCornerShape(14.dp))
                            .padding(14.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = generatedRecoveryCode,
                            style = MaterialTheme.typography.titleMedium,
                            color = CyberCyan,
                            fontWeight = FontWeight.Bold
                        )
                    }
                    Spacer(Modifier.height(10.dp))
                    OutlinedButton(
                        onClick = {
                            clipboard.setText(AnnotatedString(generatedRecoveryCode))
                            copiedNotice = true
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(Icons.Outlined.ContentCopy, null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(if (copiedNotice) "Copied to clipboard" else "Copy Recovery Code")
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = onDismissRecoveryCode,
                    colors = ButtonDefaults.buttonColors(containerColor = ElectricPurple),
                    modifier = Modifier.testTag("recovery_saved_button")
                ) {
                    Text("I Saved It")
                }
            }
        )
    }
}
