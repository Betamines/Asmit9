package com.example

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.pm.PackageManager
import android.media.projection.MediaProjectionConfig
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Bundle
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.animation.Crossfade
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Dashboard
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.VideoLibrary
import androidx.compose.material.icons.rounded.Dashboard
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.VideoLibrary
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.security.BiometricAuthManager
import com.example.security.BiometricCapability
import com.example.ui.components.AsmitBackdrop
import com.example.ui.screens.DashboardScreen
import com.example.ui.screens.LibraryScreen
import com.example.ui.screens.LockScreen
import com.example.ui.screens.MediaEditorScreen
import com.example.ui.screens.SecurityLogScreen
import com.example.ui.screens.SettingsScreen
import com.example.ui.theme.AsmitTheme
import com.example.ui.theme.DeepNavy
import com.example.ui.theme.ElectricPurple
import com.example.ui.theme.MutedSlate
import com.example.ui.theme.SilverText
import com.example.ui.viewmodel.AsmitViewModel
import com.example.ui.viewmodel.LockMode

private enum class AsmitTab(
    val label: String,
    val selectedIcon: ImageVector,
    val unselectedIcon: ImageVector,
    val testTag: String
) {
    DASHBOARD("Home", Icons.Rounded.Dashboard, Icons.Outlined.Dashboard, "nav_home"),
    LIBRARY("Vault", Icons.Rounded.VideoLibrary, Icons.Outlined.VideoLibrary, "nav_vault"),
    EVENTS("Logs", Icons.Rounded.History, Icons.Outlined.History, "nav_logs"),
    SETTINGS("Settings", Icons.Rounded.Settings, Icons.Outlined.Settings, "nav_settings")
}

class MainActivity : FragmentActivity() {

    private val viewModel: AsmitViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        setContent {
            AsmitTheme {
                AsmitRootApp(
                    activity = this,
                    viewModel = viewModel
                )
            }
        }
    }
}

@Composable
private fun AsmitRootApp(
    activity: FragmentActivity,
    viewModel: AsmitViewModel
) {
    val context = LocalContext.current
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    var currentTab by remember { mutableStateOf(AsmitTab.DASHBOARD) }
    var permissionTick by remember { mutableIntStateOf(0) }
    var pendingProjectionMode by remember { mutableStateOf<String?>(null) }

    val hasCamera = remember(permissionTick) {
        hasPerm(context, Manifest.permission.CAMERA)
    }
    val hasMic = remember(permissionTick) {
        hasPerm(context, Manifest.permission.RECORD_AUDIO)
    }
    val hasNotif = remember(permissionTick) {
        Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            hasPerm(context, Manifest.permission.POST_NOTIFICATIONS)
    }

    val biometricCapability = remember { BiometricAuthManager.checkCapability(context) }
    val biometricAvailable = biometricCapability == BiometricCapability.READY_BIOMETRIC_AND_CREDENTIAL ||
        biometricCapability == BiometricCapability.READY_CREDENTIAL_ONLY

    val projectionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult()
    ) { result ->
        val mode = pendingProjectionMode
        pendingProjectionMode = null
        if (mode == "ARMED_ALL") {
            if (result.resultCode == Activity.RESULT_OK && result.data != null) {
                viewModel.startArmedAll(result.resultCode, result.data)
            } else {
                // Screen capture declined -> still start enabled Camera/Audio modules if any
                viewModel.startArmedAll()
                viewModel.showFeedback("Screen capture skipped; starting enabled Camera/Audio modules")
            }
        } else {
            if (result.resultCode == Activity.RESULT_OK && result.data != null) {
                viewModel.startScreenRecording(result.resultCode, result.data!!)
            } else {
                viewModel.showFeedback("Screen recording permission cancelled")
            }
        }
    }

    // Granting permissions ONLY updates permission state — NEVER auto-starts recording.
    val permissionsLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) {
        permissionTick++
        viewModel.showFeedback("Permissions updated. Use Start when ready.")
    }

    fun requestAllNeededPermissions() {
        val missing = mutableListOf<String>()
        if (!hasPerm(context, Manifest.permission.CAMERA)) {
            missing.add(Manifest.permission.CAMERA)
        }
        if (!hasPerm(context, Manifest.permission.RECORD_AUDIO)) {
            missing.add(Manifest.permission.RECORD_AUDIO)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            !hasPerm(context, Manifest.permission.POST_NOTIFICATIONS)
        ) {
            missing.add(Manifest.permission.POST_NOTIFICATIONS)
        }
        if (missing.isNotEmpty()) {
            permissionsLauncher.launch(missing.toTypedArray())
        } else {
            viewModel.showFeedback("All required permissions are already granted")
        }
    }

    LaunchedEffect(state.feedbackMessage) {
        val msg = state.feedbackMessage ?: return@LaunchedEffect
        snackbarHostState.showSnackbar(msg)
        viewModel.consumeFeedback()
    }

    val isLockedOrChanging = state.lockMode != LockMode.UNLOCKED || state.generatedRecoveryCode != null

    if (isLockedOrChanging) {
        LockScreen(
            lockMode = state.lockMode,
            biometricAvailable = biometricAvailable,
            biometricEnabled = state.settings.biometricEnabled,
            lockoutUntilEpochMs = state.settings.lockoutUntilEpochMs,
            generatedRecoveryCode = state.generatedRecoveryCode,
            onPatternSubmitted = { nodes, cb -> viewModel.onPatternSubmitted(nodes, cb) },
            onRequestBiometric = {
                BiometricAuthManager.authenticate(
                    activity = activity,
                    allowDeviceCredential = state.settings.allowDeviceCredentialFallback,
                    onSuccess = { label, isCredential ->
                        viewModel.onBiometricSuccess(label, isCredential)
                    },
                    onError = { _, _ -> }
                )
            },
            onEnterRecovery = { viewModel.enterRecoveryMode() },
            onSubmitRecoveryCode = { code, cb -> viewModel.submitRecoveryCode(code, cb) },
            onCancelSubMode = { viewModel.cancelSubLockMode() },
            onDismissRecoveryCode = { viewModel.dismissRecoveryCodeDialog() }
        )
        return
    }

    val editing = state.editingRecording
    if (editing != null) {
        MediaEditorScreen(
            recording = editing,
            isProcessing = state.isProcessingMedia,
            onBack = { viewModel.closeEditor() },
            onTrimSave = { startMs, endMs, title, alsoSaveToDevice ->
                viewModel.trimRecording(editing, startMs, endMs, title, alsoSaveToDevice)
            },
            onSplitSave = { markers, total, alsoSaveToDevice ->
                viewModel.splitRecording(editing, markers, total, alsoSaveToDevice)
            },
            onExport = { viewModel.exportRecording(editing) },
            onDelete = { viewModel.deleteRecording(editing) }
        )
        return
    }

    AsmitBackdrop(modifier = Modifier.fillMaxSize()) {
        Scaffold(
            containerColor = Color.Transparent,
            snackbarHost = { SnackbarHost(snackbarHostState) },
            bottomBar = {
                NavigationBar(
                    containerColor = DeepNavy.copy(alpha = 0.96f),
                    tonalElevation = 0.dp
                ) {
                    AsmitTab.entries.forEach { tab ->
                        val selected = tab == currentTab
                        NavigationBarItem(
                            selected = selected,
                            onClick = { currentTab = tab },
                            icon = {
                                Icon(
                                    imageVector = if (selected) tab.selectedIcon else tab.unselectedIcon,
                                    contentDescription = tab.label
                                )
                            },
                            label = { Text(tab.label) },
                            colors = NavigationBarItemDefaults.colors(
                                selectedIconColor = Color.White,
                                selectedTextColor = SilverText,
                                indicatorColor = ElectricPurple.copy(alpha = 0.30f),
                                unselectedIconColor = MutedSlate,
                                unselectedTextColor = MutedSlate
                            ),
                            modifier = Modifier.testTag(tab.testTag)
                        )
                    }
                }
            }
        ) { innerPadding ->
            Crossfade(
                targetState = currentTab,
                modifier = Modifier.fillMaxSize(),
                label = "mainTabFade"
            ) { tab ->
                when (tab) {
                    AsmitTab.DASHBOARD -> DashboardScreen(
                        state = state,
                        hasCameraPermission = hasCamera,
                        hasMicPermission = hasMic,
                        hasNotifPermission = hasNotif,
                        onGrantPermissionsOnly = { requestAllNeededPermissions() },
                        onToggleFrontModule = { viewModel.setEnableFrontCamera(it) },
                        onToggleRearModule = { viewModel.setEnableRearCamera(it) },
                        onToggleScreenModule = { viewModel.setEnableScreenRecord(it) },
                        onToggleAudioModule = { viewModel.setEnableAudioRecord(it) },
                        onStartArmedAll = {
                            if (state.settings.enableScreenRecord) {
                                val intent = createEntireScreenCaptureIntent(context)
                                if (intent != null) {
                                    pendingProjectionMode = "ARMED_ALL"
                                    projectionLauncher.launch(intent)
                                } else {
                                    viewModel.startArmedAll()
                                }
                            } else {
                                viewModel.startArmedAll()
                            }
                        },
                        onStartDualCamera = { viewModel.startDualCameraRecording() },
                        onStartFrontCamera = { viewModel.startCameraRecording(true) },
                        onStartRearCamera = { viewModel.startCameraRecording(false) },
                        onStartScreenRecord = {
                            createEntireScreenCaptureIntent(context)?.let {
                                pendingProjectionMode = "SCREEN_ONLY"
                                projectionLauncher.launch(it)
                            }
                        },
                        onStartAudioRecord = { viewModel.startAudioRecording() },
                        onPauseRecording = { viewModel.requestPauseActiveRecording() },
                        onResumeRecording = { viewModel.resumeActiveRecording() },
                        onStopRecording = { viewModel.requestStopActiveRecording() },
                        onLockNow = { viewModel.lockVaultNow() },
                        onOpenLibrary = { currentTab = AsmitTab.LIBRARY },
                        onOpenEvents = { currentTab = AsmitTab.EVENTS },
                        onOpenSettings = { currentTab = AsmitTab.SETTINGS },
                        onOpenRecording = { rec -> viewModel.openEditor(rec) },
                        contentPadding = innerPadding
                    )

                    AsmitTab.LIBRARY -> LibraryScreen(
                        recordings = state.recordings,
                        selectedTab = state.selectedLibraryTab,
                        mediaEditor = viewModel.mediaEditor,
                        storageManager = viewModel.storageManager,
                        onSelectTab = { viewModel.selectLibraryTab(it) },
                        onOpenEditor = { viewModel.openEditor(it) },
                        onRename = { id, title -> viewModel.renameRecording(id, title) },
                        onDelete = { viewModel.deleteRecording(it) },
                        onExport = { viewModel.exportRecording(it) },
                        contentPadding = innerPadding
                    )

                    AsmitTab.EVENTS -> SecurityLogScreen(
                        events = state.events,
                        recordings = state.recordings,
                        storageStats = state.storageStats,
                        hasCameraPermission = hasCamera,
                        hasMicPermission = hasMic,
                        hasNotifPermission = hasNotif,
                        onRequestPermissions = { requestAllNeededPermissions() },
                        onClearLog = { viewModel.clearSecurityLog() },
                        contentPadding = innerPadding
                    )

                    AsmitTab.SETTINGS -> SettingsScreen(
                        state = state,
                        onBiometricChanged = { viewModel.setBiometricEnabled(it) },
                        onAllowCredentialChanged = { viewModel.setAllowDeviceCredential(it) },
                        onTriggerOnPinChanged = { viewModel.setTriggerOnDevicePinFallback(it) },
                        onAutoStopOnLockChanged = { viewModel.setAutoStopOnPhoneLock(it) },
                        onRequirePatternToStopChanged = { viewModel.setRequirePatternToStop(it) },
                        onRecordAudioWithVideoChanged = { viewModel.setRecordAudioWithVideo(it) },
                        onThermalGuardChanged = { viewModel.setThermalGuard(it) },
                        onSegmentLimitSelected = { viewModel.setSegmentLimitMb(it) },
                        onChangePattern = { viewModel.startChangePatternFlow() },
                        onRegenerateRecovery = { viewModel.regenerateRecoveryCode() },
                        onMarkVivoBatteryReviewed = { viewModel.markVivoBatteryReviewed() },
                        onMarkVivoAutostartReviewed = { viewModel.markVivoAutostartReviewed() },
                        contentPadding = innerPadding
                    )
                }
            }
        }
    }
}

private fun createEntireScreenCaptureIntent(context: Context): android.content.Intent? {
    val mpm = context.getSystemService(MediaProjectionManager::class.java) ?: return null
    return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
        mpm.createScreenCaptureIntent(MediaProjectionConfig.createConfigForDefaultDisplay())
    } else {
        mpm.createScreenCaptureIntent()
    }
}

private fun hasPerm(context: Context, permission: String): Boolean =
    ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED
