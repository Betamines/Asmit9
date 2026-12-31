package com.example.ui.viewmodel

import android.app.Activity
import android.app.Application
import android.content.Intent
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.AsmitApp
import com.example.data.EventSeverity
import com.example.data.LibraryTab
import com.example.data.RecordingEntity
import com.example.data.SecurityEventEntity
import com.example.data.StorageManager
import com.example.data.StorageStats
import com.example.media.MediaEditor
import com.example.recording.DeviceTelemetry
import com.example.recording.RecordingController
import com.example.recording.RecordingState
import com.example.recording.VivoOptimizer
import com.example.security.AuthPreferencesRepository
import com.example.security.SecuritySettings
import com.example.service.SecurityRecordingService
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

enum class LockMode {
    SETUP_CREATE,
    SETUP_CONFIRM,
    LOCKED,
    UNLOCKED,
    RECOVERY,
    VERIFY_FOR_STOP,
    CHANGE_PATTERN_VERIFY,
    CHANGE_PATTERN_CREATE,
    CHANGE_PATTERN_CONFIRM
}

data class AsmitUiState(
    val settings: SecuritySettings = SecuritySettings(),
    val recordings: List<RecordingEntity> = emptyList(),
    val events: List<SecurityEventEntity> = emptyList(),
    val storageStats: StorageStats = StorageStats(),
    val recordingState: RecordingState = RecordingState(),
    val telemetry: DeviceTelemetry = DeviceTelemetry(),
    val lockMode: LockMode = LockMode.LOCKED,
    val generatedRecoveryCode: String? = null,
    val selectedLibraryTab: LibraryTab = LibraryTab.CAMERA,
    val editingRecording: RecordingEntity? = null,
    val feedbackMessage: String? = null,
    val isProcessingMedia: Boolean = false,
    val pendingStopAction: String? = null
)

class AsmitViewModel(application: Application) : AndroidViewModel(application) {

    private val app = application as AsmitApp
    private val repository = app.container.repository
    private val authPrefs: AuthPreferencesRepository = app.container.authPreferences
    val storageManager: StorageManager = app.container.storageManager
    val mediaEditor: MediaEditor = app.container.mediaEditor

    private val _lockMode = MutableStateFlow(LockMode.LOCKED)
    val lockMode: StateFlow<LockMode> = _lockMode.asStateFlow()

    private val _generatedRecoveryCode = MutableStateFlow<String?>(null)
    private val _selectedLibraryTab = MutableStateFlow(LibraryTab.CAMERA)
    private val _editingRecording = MutableStateFlow<RecordingEntity?>(null)
    private val _feedbackMessage = MutableStateFlow<String?>(null)
    private val _isProcessingMedia = MutableStateFlow(false)
    private val _pendingStopAction = MutableStateFlow<String?>(null)
    private val _telemetry = MutableStateFlow(VivoOptimizer.readTelemetry(application))

    private var stagedPatternNodes: List<Int> = emptyList()
    private var initialLockResolved = false

    private val baseDataFlow = combine(
        authPrefs.settingsFlow,
        repository.recordings,
        repository.securityEvents,
        RecordingController.state,
        _telemetry
    ) { settings, recs, events, recState, telemetry ->
        if (!initialLockResolved) {
            initialLockResolved = true
            _lockMode.value = if (settings.isPatternConfigured) {
                LockMode.LOCKED
            } else {
                LockMode.SETUP_CREATE
            }
        }
        BaseSnapshot(settings, recs, events, recState, telemetry)
    }

    private val uiExtrasFlow = combine(
        _lockMode,
        _generatedRecoveryCode,
        _selectedLibraryTab,
        _editingRecording,
        combine(_feedbackMessage, _isProcessingMedia, _pendingStopAction) { msg, busy, pending ->
            Triple(msg, busy, pending)
        }
    ) { lock, code, tab, editing, extras ->
        UiExtras(lock, code, tab, editing, extras.first, extras.second, extras.third)
    }

    val uiState: StateFlow<AsmitUiState> = combine(baseDataFlow, uiExtrasFlow) { base, extras ->
        AsmitUiState(
            settings = base.settings,
            recordings = base.recordings,
            events = base.events,
            storageStats = storageManager.computeDeviceStorageStats(base.recordings),
            recordingState = base.recordingState,
            telemetry = base.telemetry,
            lockMode = extras.lockMode,
            generatedRecoveryCode = extras.generatedRecoveryCode,
            selectedLibraryTab = extras.selectedTab,
            editingRecording = extras.editingRecording,
            feedbackMessage = extras.feedbackMessage,
            isProcessingMedia = extras.isProcessingMedia,
            pendingStopAction = extras.pendingStopAction
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = AsmitUiState()
    )

    init {
        viewModelScope.launch {
            repository.recoverOrphanedSegments()
        }
        viewModelScope.launch {
            while (true) {
                _telemetry.value = VivoOptimizer.readTelemetry(app)
                delay(10_000L)
            }
        }
    }

    fun refreshTelemetry() {
        _telemetry.value = VivoOptimizer.readTelemetry(app)
    }

    fun consumeFeedback() {
        _feedbackMessage.value = null
    }

    fun showFeedback(msg: String) {
        _feedbackMessage.value = msg
    }

    fun selectLibraryTab(tab: LibraryTab) {
        _selectedLibraryTab.value = tab
    }

    fun openEditor(recording: RecordingEntity) {
        _editingRecording.value = recording
    }

    fun closeEditor() {
        _editingRecording.value = null
    }

    fun lockVaultNow() {
        if (uiState.value.settings.isPatternConfigured) {
            _pendingStopAction.value = null
            _lockMode.value = LockMode.LOCKED
        }
    }

    fun enterRecoveryMode() {
        _lockMode.value = LockMode.RECOVERY
    }

    fun cancelSubLockMode() {
        _pendingStopAction.value = null
        stagedPatternNodes = emptyList()
        _lockMode.value = when {
            !uiState.value.settings.isPatternConfigured -> LockMode.SETUP_CREATE
            _lockMode.value == LockMode.VERIFY_FOR_STOP ||
                _lockMode.value == LockMode.CHANGE_PATTERN_VERIFY ||
                _lockMode.value == LockMode.CHANGE_PATTERN_CREATE ||
                _lockMode.value == LockMode.CHANGE_PATTERN_CONFIRM -> LockMode.UNLOCKED
            else -> LockMode.LOCKED
        }
    }

    fun startChangePatternFlow() {
        stagedPatternNodes = emptyList()
        _lockMode.value = if (uiState.value.settings.isPatternConfigured) {
            LockMode.CHANGE_PATTERN_VERIFY
        } else {
            LockMode.SETUP_CREATE
        }
    }

    fun dismissRecoveryCodeDialog() {
        _generatedRecoveryCode.value = null
        _lockMode.value = LockMode.UNLOCKED
    }

    fun onPatternSubmitted(nodes: List<Int>, onResult: (success: Boolean, message: String?) -> Unit) {
        viewModelScope.launch {
            when (_lockMode.value) {
                LockMode.SETUP_CREATE -> {
                    if (nodes.size < 4) {
                        onResult(false, "Connect at least 4 dots")
                        return@launch
                    }
                    stagedPatternNodes = nodes
                    _lockMode.value = LockMode.SETUP_CONFIRM
                    onResult(true, "Draw the same pattern to confirm")
                }

                LockMode.SETUP_CONFIRM -> {
                    if (nodes == stagedPatternNodes) {
                        val code = authPrefs.setPatternAndGenerateRecovery(nodes)
                        stagedPatternNodes = emptyList()
                        _generatedRecoveryCode.value = code
                        repository.logEvent(
                            eventType = "PATTERN_CONFIGURED",
                            title = "Custom pattern lock created",
                            details = "3x3 pattern encrypted with Android Keystore and recovery code generated",
                            severity = EventSeverity.SUCCESS
                        )
                        onResult(true, "Pattern saved")
                    } else {
                        stagedPatternNodes = emptyList()
                        _lockMode.value = LockMode.SETUP_CREATE
                        onResult(false, "Patterns did not match. Try again.")
                    }
                }

                LockMode.CHANGE_PATTERN_CREATE -> {
                    if (nodes.size < 4) {
                        onResult(false, "Connect at least 4 dots")
                        return@launch
                    }
                    stagedPatternNodes = nodes
                    _lockMode.value = LockMode.CHANGE_PATTERN_CONFIRM
                    onResult(true, "Confirm your new pattern")
                }

                LockMode.CHANGE_PATTERN_CONFIRM -> {
                    if (nodes == stagedPatternNodes) {
                        val code = authPrefs.setPatternAndGenerateRecovery(nodes)
                        stagedPatternNodes = emptyList()
                        _generatedRecoveryCode.value = code
                        repository.logEvent(
                            eventType = "PATTERN_UPDATED",
                            title = "Pattern lock updated",
                            details = "A fresh recovery code was generated",
                            severity = EventSeverity.SUCCESS
                        )
                        onResult(true, "Pattern updated")
                    } else {
                        stagedPatternNodes = emptyList()
                        _lockMode.value = LockMode.CHANGE_PATTERN_CREATE
                        onResult(false, "Patterns did not match. Try again.")
                    }
                }

                LockMode.LOCKED -> {
                    val ok = authPrefs.verifyPattern(nodes)
                    if (ok) {
                        _lockMode.value = LockMode.UNLOCKED
                        repository.logEvent(
                            eventType = "VAULT_UNLOCKED",
                            title = "Vault unlocked via Pattern",
                            details = "Authorized access granted",
                            severity = EventSeverity.INFO
                        )
                        onResult(true, null)
                    } else {
                        onResult(false, "Incorrect pattern")
                    }
                }

                LockMode.CHANGE_PATTERN_VERIFY -> {
                    val ok = authPrefs.verifyPattern(nodes)
                    if (ok) {
                        _lockMode.value = LockMode.CHANGE_PATTERN_CREATE
                        onResult(true, "Now draw your new pattern")
                    } else {
                        onResult(false, "Incorrect current pattern")
                    }
                }

                LockMode.VERIFY_FOR_STOP -> {
                    val ok = authPrefs.verifyPattern(nodes)
                    if (ok) {
                        val action = _pendingStopAction.value
                        _pendingStopAction.value = null
                        _lockMode.value = LockMode.UNLOCKED
                        if (action == "PAUSE") {
                            SecurityRecordingService.pause(app)
                        } else {
                            SecurityRecordingService.stop(app)
                        }
                        repository.logEvent(
                            eventType = "RECORDING_AUTHORIZED_${action ?: "STOP"}",
                            title = "Active recording ${if (action == "PAUSE") "paused" else "stopped"}",
                            details = "Confirmed with ASMIT pattern lock",
                            severity = EventSeverity.SUCCESS
                        )
                        onResult(true, null)
                    } else {
                        onResult(false, "Incorrect pattern")
                    }
                }

                else -> onResult(true, null)
            }
        }
    }

    /**
     * Handles reliable BiometricPrompt results:
     * - Biometric (Fingerprint/Face) NEVER triggers intruder recording.
     * - Device Credential (PIN) triggers an authorized security session ONLY when Android's
     *   BiometricPrompt reports AUTHENTICATION_RESULT_TYPE_DEVICE_CREDENTIAL and the user
     *   opted in via Settings -> Trigger Security Session on Device PIN Fallback.
     */
    fun onBiometricSuccess(methodLabel: String, isDeviceCredential: Boolean) {
        viewModelScope.launch {
            authPrefs.resetFailedAttempts()
            if (_lockMode.value == LockMode.VERIFY_FOR_STOP) {
                val action = _pendingStopAction.value
                _pendingStopAction.value = null
                _lockMode.value = LockMode.UNLOCKED
                if (action == "PAUSE") {
                    SecurityRecordingService.pause(app)
                } else {
                    SecurityRecordingService.stop(app)
                }
                repository.logEvent(
                    eventType = "RECORDING_AUTHORIZED_${action ?: "STOP"}",
                    title = "Active recording ${if (action == "PAUSE") "paused" else "stopped"}",
                    details = "Authorized via $methodLabel",
                    severity = EventSeverity.SUCCESS
                )
            } else {
                _lockMode.value = LockMode.UNLOCKED
                val shouldTriggerSession = isDeviceCredential &&
                    uiState.value.settings.triggerOnDevicePinFallback &&
                    !uiState.value.recordingState.isActive
                repository.logEvent(
                    eventType = if (shouldTriggerSession) "DEVICE_CREDENTIAL_SESSION" else "VAULT_UNLOCKED",
                    title = "Vault unlocked via $methodLabel",
                    details = if (shouldTriggerSession) {
                        "Device PIN fallback reliably verified — armed camera/audio modules started"
                    } else {
                        "Biometric verification does not trigger recording"
                    },
                    severity = if (shouldTriggerSession) EventSeverity.WARNING else EventSeverity.INFO
                )
                if (shouldTriggerSession) {
                    SecurityRecordingService.startArmedAll(app)
                    _feedbackMessage.value = "Device PIN detected — security session started"
                }
            }
        }
    }

    fun submitRecoveryCode(code: String, onResult: (Boolean, String) -> Unit) {
        viewModelScope.launch {
            val valid = authPrefs.verifyRecoveryCode(code)
            if (valid) {
                stagedPatternNodes = emptyList()
                _lockMode.value = LockMode.SETUP_CREATE
                repository.logEvent(
                    eventType = "PATTERN_RESET_RECOVERY",
                    title = "Pattern reset via recovery code",
                    details = "User authorized pattern reset",
                    severity = EventSeverity.WARNING
                )
                onResult(true, "Recovery code verified. Create a new pattern.")
            } else {
                onResult(false, "Invalid recovery code. Check formatting and try again.")
            }
        }
    }

    fun regenerateRecoveryCode() {
        viewModelScope.launch {
            val code = authPrefs.regenerateRecoveryCode()
            _generatedRecoveryCode.value = code
            repository.logEvent(
                eventType = "RECOVERY_REGENERATED",
                title = "Recovery code regenerated",
                details = "Previous recovery code has been invalidated",
                severity = EventSeverity.INFO
            )
        }
    }

    // Recording actions
    fun startArmedAll(projectionResultCode: Int = Activity.RESULT_CANCELED, projectionData: Intent? = null) {
        SecurityRecordingService.startArmedAll(app, projectionResultCode, projectionData)
    }

    fun startAudioRecording() {
        SecurityRecordingService.startAudio(app)
    }

    fun startCameraRecording(frontCamera: Boolean) {
        val withAudio = uiState.value.settings.recordAudioWithVideo
        SecurityRecordingService.startCamera(app, frontCamera, withAudio)
    }

    fun startDualCameraRecording() {
        val withAudio = uiState.value.settings.recordAudioWithVideo
        SecurityRecordingService.startDualCamera(app, withAudio)
    }

    fun startScreenRecording(resultCode: Int, data: Intent) {
        val withAudio = uiState.value.settings.recordAudioWithVideo
        SecurityRecordingService.startScreen(app, resultCode, data, withAudio)
    }

    fun requestPauseActiveRecording() {
        if (uiState.value.settings.requirePatternToStopRecording &&
            uiState.value.settings.isPatternConfigured
        ) {
            _pendingStopAction.value = "PAUSE"
            _lockMode.value = LockMode.VERIFY_FOR_STOP
        } else {
            SecurityRecordingService.pause(app)
        }
    }

    fun resumeActiveRecording() {
        SecurityRecordingService.resume(app)
    }

    fun requestStopActiveRecording() {
        if (uiState.value.settings.requirePatternToStopRecording &&
            uiState.value.settings.isPatternConfigured
        ) {
            _pendingStopAction.value = "STOP"
            _lockMode.value = LockMode.VERIFY_FOR_STOP
        } else {
            SecurityRecordingService.stop(app)
        }
    }

    // Library actions
    fun renameRecording(id: Long, newTitle: String) {
        viewModelScope.launch {
            repository.renameRecording(id, newTitle)
            _editingRecording.value?.let { current ->
                if (current.id == id) {
                    _editingRecording.value = current.copy(title = newTitle.trim())
                }
            }
            _feedbackMessage.value = "Recording renamed"
        }
    }

    fun deleteRecording(recording: RecordingEntity) {
        viewModelScope.launch {
            repository.deleteRecording(recording)
            if (_editingRecording.value?.id == recording.id) {
                _editingRecording.value = null
            }
            _feedbackMessage.value = "Recording deleted"
        }
    }

    fun exportRecording(recording: RecordingEntity) {
        viewModelScope.launch {
            _isProcessingMedia.value = true
            val result = repository.exportRecording(recording)
            _isProcessingMedia.value = false
            _feedbackMessage.value = if (result.isSuccess) {
                val dest = if (recording.isAudioOnly) "Music/ASMIT" else "Movies/ASMIT"
                "Saved copy to device ($dest)"
            } else {
                result.exceptionOrNull()?.localizedMessage ?: "Export failed"
            }
        }
    }

    fun trimRecording(
        original: RecordingEntity,
        startMs: Long,
        endMs: Long,
        customTitle: String?,
        alsoSaveToDevice: Boolean = false
    ) {
        viewModelScope.launch {
            _isProcessingMedia.value = true
            val result = mediaEditor.trimRecording(original, startMs, endMs, customTitle)
            result.onSuccess { edited ->
                val newId = repository.insertRecording(edited)
                val savedEntity = edited.copy(id = newId)
                repository.logEvent(
                    eventType = "RECORDING_TRIMMED",
                    title = "Trimmed clip saved",
                    details = "Saved \"${edited.title}\" (${StorageManager.formatDuration(edited.durationMs)}) — original preserved",
                    severity = EventSeverity.SUCCESS,
                    relatedRecordingId = newId
                )
                if (alsoSaveToDevice) {
                    val exp = repository.exportRecording(savedEntity)
                    _feedbackMessage.value = if (exp.isSuccess) {
                        "Edited copy saved to Vault & Device"
                    } else {
                        "Saved to Vault; device export failed"
                    }
                } else {
                    _feedbackMessage.value = "Trimmed copy saved to local Vault. Original unchanged."
                }
            }.onFailure { err ->
                _feedbackMessage.value = err.localizedMessage ?: "Could not trim recording"
            }
            _isProcessingMedia.value = false
        }
    }

    fun splitRecording(
        original: RecordingEntity,
        splitPointsMs: List<Long>,
        totalDurationMs: Long,
        alsoSaveToDevice: Boolean = false
    ) {
        viewModelScope.launch {
            _isProcessingMedia.value = true
            val result = mediaEditor.splitRecording(original, splitPointsMs, totalDurationMs)
            result.onSuccess { parts ->
                parts.forEach { part ->
                    val newId = repository.insertRecording(part)
                    if (alsoSaveToDevice) {
                        repository.exportRecording(part.copy(id = newId))
                    }
                }
                repository.logEvent(
                    eventType = "RECORDING_SPLIT",
                    title = "Recording split into ${parts.size} parts",
                    details = "Source \"${original.title}\" preserved unchanged",
                    severity = EventSeverity.SUCCESS,
                    relatedRecordingId = original.id
                )
                _feedbackMessage.value = if (alsoSaveToDevice) {
                    "Saved ${parts.size} split parts to Vault & Device"
                } else {
                    "Saved ${parts.size} split parts to local Vault. Original unchanged."
                }
            }.onFailure { err ->
                _feedbackMessage.value = err.localizedMessage ?: "Could not split recording"
            }
            _isProcessingMedia.value = false
        }
    }

    fun clearSecurityLog() {
        viewModelScope.launch {
            repository.clearSecurityEvents()
            _feedbackMessage.value = "Security log cleared"
        }
    }

    // Settings updates
    fun setBiometricEnabled(enabled: Boolean) = viewModelScope.launch {
        authPrefs.updateBiometricEnabled(enabled)
    }

    fun setAllowDeviceCredential(enabled: Boolean) = viewModelScope.launch {
        authPrefs.updateAllowDeviceCredential(enabled)
    }

    fun setTriggerOnDevicePinFallback(enabled: Boolean) = viewModelScope.launch {
        authPrefs.updateTriggerOnDevicePinFallback(enabled)
    }

    fun setRequirePatternToStop(enabled: Boolean) = viewModelScope.launch {
        authPrefs.updateRequirePatternToStop(enabled)
    }

    fun setEnableFrontCamera(enabled: Boolean) = viewModelScope.launch {
        authPrefs.updateEnableFrontCamera(enabled)
    }

    fun setEnableRearCamera(enabled: Boolean) = viewModelScope.launch {
        authPrefs.updateEnableRearCamera(enabled)
    }

    fun setEnableScreenRecord(enabled: Boolean) = viewModelScope.launch {
        authPrefs.updateEnableScreenRecord(enabled)
    }

    fun setEnableAudioRecord(enabled: Boolean) = viewModelScope.launch {
        authPrefs.updateEnableAudioRecord(enabled)
    }

    fun setAutoStopOnPhoneLock(enabled: Boolean) = viewModelScope.launch {
        authPrefs.updateAutoStopOnPhoneLock(enabled)
    }

    fun setCameraCycleSeconds(seconds: Int) = viewModelScope.launch {
        authPrefs.updateCameraCycleSeconds(seconds)
    }

    fun setRecordAudioWithVideo(enabled: Boolean) = viewModelScope.launch {
        authPrefs.updateRecordAudioWithVideo(enabled)
    }

    fun setThermalGuard(enabled: Boolean) = viewModelScope.launch {
        authPrefs.updateThermalGuard(enabled)
    }

    fun setSegmentLimitMb(limitMb: Int) = viewModelScope.launch {
        authPrefs.updateSegmentLimitMb(limitMb)
        repository.logEvent(
            eventType = "SETTING_SEGMENT_LIMIT",
            title = "Segment limit updated",
            details = "Configured maximum segment size to $limitMb MB",
            severity = EventSeverity.INFO
        )
    }

    fun markVivoBatteryReviewed() = viewModelScope.launch {
        authPrefs.markVivoBatteryReviewed(true)
    }

    fun markVivoAutostartReviewed() = viewModelScope.launch {
        authPrefs.markVivoAutostartReviewed(true)
    }

    private data class BaseSnapshot(
        val settings: SecuritySettings,
        val recordings: List<RecordingEntity>,
        val events: List<SecurityEventEntity>,
        val recordingState: RecordingState,
        val telemetry: DeviceTelemetry
    )

    private data class UiExtras(
        val lockMode: LockMode,
        val generatedRecoveryCode: String?,
        val selectedTab: LibraryTab,
        val editingRecording: RecordingEntity?,
        val feedbackMessage: String?,
        val isProcessingMedia: Boolean,
        val pendingStopAction: String?
    )
}
