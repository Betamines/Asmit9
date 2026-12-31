package com.example.service

import android.Manifest
import android.app.Activity
import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.PowerManager
import androidx.camera.core.Preview
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleService
import androidx.lifecycle.lifecycleScope
import com.example.AsmitApp
import com.example.MainActivity
import com.example.R
import com.example.data.EventSeverity
import com.example.data.RecordingCategory
import com.example.data.RecordingEntity
import com.example.data.RecordingStatus
import com.example.data.StorageManager
import com.example.recording.AudioRecorderEngine
import com.example.recording.CameraRecorderEngine
import com.example.recording.DualCameraRecorderEngine
import com.example.recording.EngineCompletion
import com.example.recording.RecordingController
import com.example.recording.RecordingPhase
import com.example.recording.ScreenRecorderEngine
import com.example.recording.VivoOptimizer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.util.UUID

/**
 * Android 14/15/16 compliant foreground service supporting:
 * - Single-module captures (Front Camera, Rear Camera, Combined Front+Back Dual Camera, Screen, Audio)
 * - Multi-module Armed Security Capture:
 *     1 Combined Front+Back Camera MP4 (simultaneous split-screen or seamless single-file alternation)
 *     + 1 Entire-Screen MP4
 * - Automatic safe stop & save to local app vault when the phone locks (ACTION_SCREEN_OFF)
 */
class SecurityRecordingService : LifecycleService() {

    private val app: AsmitApp
        get() = application as AsmitApp

    private var audioEngine: AudioRecorderEngine? = null
    private var cameraEngine: CameraRecorderEngine? = null
    private var dualCameraEngine: DualCameraRecorderEngine? = null
    private var screenEngine: ScreenRecorderEngine? = null
    private var wakeLock: PowerManager.WakeLock? = null

    private var activeSessionId: String = ""
    private var activeStartedAt: Long = 0L
    private var lastNotifUpdateMs: Long = 0L

    private var cameraSegmentIndex: Int = 1
    private var screenSegmentIndex: Int = 1
    private var audioSegmentIndex: Int = 1
    private var sessionSegmentLimitBytes: Long = 1024L * 1024L * 1024L
    private var sessionBitrate: Int = 1_600_000
    private var sessionWithAudio: Boolean = true
    private var activeCameraBytes: Long = 0L
    private var activeScreenBytes: Long = 0L
    private var activeAudioBytes: Long = 0L
    private var activeElapsedMs: Long = 0L

    private var screenOffReceiverRegistered = false
    private val screenOffReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action == Intent.ACTION_SCREEN_OFF && RecordingController.state.value.isActive) {
                lifecycleScope.launch {
                    val autoStop = app.container.authPreferences.settingsFlow.first().autoStopOnPhoneLock
                    if (autoStop) {
                        app.container.repository.logEvent(
                            eventType = "AUTO_STOP_PHONE_LOCK",
                            title = "Stopped automatically on phone lock",
                            details = "Saved active segments to local ASMIT vault",
                            severity = EventSeverity.INFO
                        )
                        stopActiveSession()
                    }
                }
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        super.onStartCommand(intent, flags, startId)
        when (intent?.action) {
            ACTION_START_AUDIO -> startAudioSession()
            ACTION_START_CAMERA -> {
                val front = intent.getBooleanExtra(EXTRA_FRONT_CAMERA, true)
                val withAudio = intent.getBooleanExtra(EXTRA_WITH_AUDIO, true)
                startCameraSession(front, withAudio)
            }
            ACTION_START_DUAL_CAMERA -> {
                val withAudio = intent.getBooleanExtra(EXTRA_WITH_AUDIO, true)
                startDualCameraOnlySession(withAudio)
            }
            ACTION_START_SCREEN -> {
                val resultCode = intent.getIntExtra(EXTRA_PROJECTION_RESULT_CODE, Activity.RESULT_CANCELED)
                val data = extractProjectionData(intent)
                val withAudio = intent.getBooleanExtra(EXTRA_WITH_AUDIO, true)
                startScreenSession(resultCode, data, withAudio)
            }
            ACTION_START_ARMED_ALL -> {
                val resultCode = intent.getIntExtra(EXTRA_PROJECTION_RESULT_CODE, Activity.RESULT_CANCELED)
                val data = extractProjectionData(intent)
                startArmedMultiSession(resultCode, data)
            }
            ACTION_PAUSE -> pauseActiveSession()
            ACTION_RESUME -> resumeActiveSession()
            ACTION_STOP -> stopActiveSession()
        }
        return START_NOT_STICKY
    }

    @Suppress("DEPRECATION")
    private fun extractProjectionData(intent: Intent): Intent? {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent.getParcelableExtra(EXTRA_PROJECTION_DATA, Intent::class.java)
        } else {
            intent.getParcelableExtra(EXTRA_PROJECTION_DATA)
        }
    }

    private fun startArmedMultiSession(projectionResultCode: Int, projectionData: Intent?) {
        if (RecordingController.state.value.isActive) return
        if (!app.container.storageManager.hasMinimumFreeSpace()) {
            reportErrorAndStop("Low storage (< 150 MB free). Free space before recording.")
            return
        }

        lifecycleScope.launch {
            val settings = app.container.authPreferences.settingsFlow.first()
            val hasCam = hasPermission(Manifest.permission.CAMERA)
            val hasMic = hasPermission(Manifest.permission.RECORD_AUDIO)

            val runFront = settings.enableFrontCamera && hasCam
            val runRear = settings.enableRearCamera && hasCam
            val runDual = runFront && runRear
            val runScreen = settings.enableScreenRecord &&
                projectionResultCode == Activity.RESULT_OK && projectionData != null
            val runAudioOnly = !runFront && !runRear && !runScreen &&
                settings.enableAudioRecord && hasMic

            if (!runFront && !runRear && !runScreen && !runAudioOnly) {
                reportErrorAndStop("Enable at least one module and grant its permission first.")
                return@launch
            }

            val telemetry = VivoOptimizer.readTelemetry(this@SecurityRecordingService)
            sessionSegmentLimitBytes = settings.segmentLimitMb.toLong() * 1024L * 1024L
            sessionBitrate = if (settings.thermalGuardEnabled) telemetry.recommendedVideoBitrateBps else 1_600_000
            val fps = if (settings.thermalGuardEnabled) telemetry.recommendedFps else 30
            sessionWithAudio = (settings.recordAudioWithVideo || settings.enableAudioRecord) && hasMic

            activeSessionId = UUID.randomUUID().toString().take(6).uppercase()
            activeStartedAt = System.currentTimeMillis()
            cameraSegmentIndex = 1
            screenSegmentIndex = 1
            audioSegmentIndex = 1
            activeCameraBytes = 0L
            activeScreenBytes = 0L
            activeAudioBytes = 0L
            activeElapsedMs = 0L

            val labels = buildList {
                if (runDual) add("Front+Back (1 Video)")
                else if (runFront) add("Front Cam")
                else if (runRear) add("Rear Cam")
                if (runScreen) add("Entire Screen")
                if (sessionWithAudio || runAudioOnly) add("Audio")
            }.joinToString(" · ")

            var fgTypes = 0
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                if (runFront || runRear) fgTypes = fgTypes or ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA
                if (runScreen) fgTypes = fgTypes or ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
                if (sessionWithAudio || runAudioOnly) fgTypes = fgTypes or ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
            }

            startForegroundExplicit(fgTypes, "Recording: $labels")
            acquireWakeLock()
            registerScreenOffReceiverIfNeeded(settings.autoStopOnPhoneLock)

            val primaryCat = when {
                runDual -> RecordingCategory.CAMERA_DUAL
                runFront -> RecordingCategory.CAMERA_FRONT
                runRear -> RecordingCategory.CAMERA_REAR
                runScreen -> RecordingCategory.SCREEN
                else -> RecordingCategory.AUDIO
            }

            val thermalNotice = if (telemetry.isThermallyThrottled && settings.thermalGuardEnabled) {
                "Thermal guard active: ${fps} fps @ ${sessionBitrate / 1000} kbps"
            } else null

            RecordingController.update {
                it.copy(
                    phase = RecordingPhase.RECORDING,
                    category = primaryCat,
                    activeModulesLabel = labels,
                    sessionId = activeSessionId,
                    segmentIndex = 1,
                    elapsedMs = 0L,
                    recordedBytes = 0L,
                    segmentLimitBytes = sessionSegmentLimitBytes,
                    withAudio = sessionWithAudio,
                    thermalNotice = thermalNotice,
                    errorMessage = null,
                    isMultiModuleSession = true,
                    statusMessage = "Recording: $labels"
                )
            }

            app.container.repository.logEvent(
                eventType = "ARMED_SESSION_STARTED",
                title = "Security recording started",
                details = "Modules: $labels · Saved locally to ASMIT Vault",
                severity = EventSeverity.INFO
            )

            // 1) Screen Recording (1 MP4)
            if (runScreen && projectionData != null) {
                val projectionManager = getSystemService(MediaProjectionManager::class.java)
                val projection = runCatching {
                    projectionManager?.getMediaProjection(projectionResultCode, projectionData)
                }.getOrNull()
                if (projection != null) {
                    val scrFile = app.container.storageManager.createSegmentFile(
                        RecordingCategory.SCREEN, screenSegmentIndex, activeSessionId
                    )
                    val screenMic = sessionWithAudio && !runFront && !runRear
                    val sEngine = ScreenRecorderEngine(
                        context = this@SecurityRecordingService,
                        scope = lifecycleScope,
                        onProgress = { elapsed, bytes ->
                            activeScreenBytes = bytes
                            activeElapsedMs = maxOf(activeElapsedMs, elapsed)
                            updateAggregateProgress(labels)
                        },
                        onFinished = { completion ->
                            handleSubEngineFinished(completion, RecordingCategory.SCREEN, screenSegmentIndex)
                        }
                    )
                    screenEngine = sEngine
                    sEngine.start(projection, scrFile, screenMic, sessionSegmentLimitBytes, sessionBitrate, fps)
                }
            }

            // 2) Camera Recording: Dual (1 combined Front+Back MP4) or Single lens
            if (runDual) {
                val dualFile = app.container.storageManager.createSegmentFile(
                    RecordingCategory.CAMERA_DUAL, cameraSegmentIndex, activeSessionId
                )
                val dEngine = DualCameraRecorderEngine(
                    context = this@SecurityRecordingService,
                    scope = lifecycleScope,
                    onProgress = { elapsed, bytes ->
                        activeCameraBytes = bytes
                        activeElapsedMs = maxOf(activeElapsedMs, elapsed)
                        updateAggregateProgress(labels)
                    },
                    onFinished = { completion ->
                        handleSubEngineFinished(completion, RecordingCategory.CAMERA_DUAL, cameraSegmentIndex)
                    }
                )
                dualCameraEngine = dEngine
                dEngine.start(
                    lifecycleOwner = this@SecurityRecordingService,
                    outputFile = dualFile,
                    withAudio = sessionWithAudio,
                    maxBytes = sessionSegmentLimitBytes,
                    targetBitrateBps = sessionBitrate,
                    targetFps = fps,
                    sequentialSwitchSeconds = settings.cameraCycleSeconds
                )
            } else if (runFront || runRear) {
                val cat = if (runFront) RecordingCategory.CAMERA_FRONT else RecordingCategory.CAMERA_REAR
                val camFile = app.container.storageManager.createSegmentFile(
                    cat, cameraSegmentIndex, activeSessionId
                )
                val cEngine = CameraRecorderEngine(
                    context = this@SecurityRecordingService,
                    onProgress = { elapsed, bytes ->
                        activeCameraBytes = bytes
                        activeElapsedMs = maxOf(activeElapsedMs, elapsed)
                        updateAggregateProgress(labels)
                    },
                    onFinished = { completion ->
                        handleSubEngineFinished(completion, cat, cameraSegmentIndex)
                    }
                )
                cameraEngine = cEngine
                cEngine.start(
                    lifecycleOwner = this@SecurityRecordingService,
                    outputFile = camFile,
                    useFrontCamera = runFront,
                    withAudio = sessionWithAudio,
                    maxBytes = sessionSegmentLimitBytes,
                    targetBitrateBps = sessionBitrate,
                    surfaceProvider = pendingPreviewSurfaceProvider
                )
            }

            // 3) Audio-only fallback
            if (runAudioOnly) {
                val audFile = app.container.storageManager.createSegmentFile(
                    RecordingCategory.AUDIO, audioSegmentIndex, activeSessionId
                )
                val aEngine = AudioRecorderEngine(
                    scope = lifecycleScope,
                    onProgress = { elapsed, bytes, level ->
                        activeAudioBytes = bytes
                        activeElapsedMs = maxOf(activeElapsedMs, elapsed)
                        RecordingController.update { it.copy(audioLevel = level) }
                        updateAggregateProgress(labels)
                    },
                    onFinished = { completion ->
                        handleSubEngineFinished(completion, RecordingCategory.AUDIO, audioSegmentIndex)
                    }
                )
                audioEngine = aEngine
                aEngine.start(audFile, sessionSegmentLimitBytes)
            }
        }
    }

    private fun startDualCameraOnlySession(withAudioRequested: Boolean) {
        if (!hasPermission(Manifest.permission.CAMERA)) {
            reportErrorAndStop("Camera permission is required.")
            return
        }
        if (RecordingController.state.value.isActive) return
        if (!app.container.storageManager.hasMinimumFreeSpace()) {
            reportErrorAndStop("Low storage (< 150 MB free). Free space before recording.")
            return
        }

        val withAudio = withAudioRequested && hasPermission(Manifest.permission.RECORD_AUDIO)
        lifecycleScope.launch {
            val settings = app.container.authPreferences.settingsFlow.first()
            val telemetry = VivoOptimizer.readTelemetry(this@SecurityRecordingService)
            sessionSegmentLimitBytes = settings.segmentLimitMb.toLong() * 1024L * 1024L
            sessionBitrate = if (settings.thermalGuardEnabled) telemetry.recommendedVideoBitrateBps else 1_600_000
            val fps = if (settings.thermalGuardEnabled) telemetry.recommendedFps else 30

            activeSessionId = UUID.randomUUID().toString().take(6).uppercase()
            activeStartedAt = System.currentTimeMillis()
            cameraSegmentIndex = 1
            activeCameraBytes = 0L
            activeScreenBytes = 0L
            activeAudioBytes = 0L
            activeElapsedMs = 0L

            var fgType = 0
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                fgType = ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA
                if (withAudio) fgType = fgType or ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
            }
            startForegroundExplicit(fgType, "Recording Front + Back (1 Video)...")
            acquireWakeLock()
            registerScreenOffReceiverIfNeeded(settings.autoStopOnPhoneLock)

            val file = app.container.storageManager.createSegmentFile(
                RecordingCategory.CAMERA_DUAL, cameraSegmentIndex, activeSessionId
            )
            RecordingController.update {
                it.copy(
                    phase = RecordingPhase.RECORDING,
                    category = RecordingCategory.CAMERA_DUAL,
                    activeModulesLabel = "Front + Back Camera",
                    sessionId = activeSessionId,
                    segmentIndex = 1,
                    elapsedMs = 0L,
                    recordedBytes = 0L,
                    segmentLimitBytes = sessionSegmentLimitBytes,
                    activeFilePath = file.absolutePath,
                    withAudio = withAudio,
                    isMultiModuleSession = false,
                    errorMessage = null,
                    statusMessage = "Recording Front + Back in 1 video · 480p H.264"
                )
            }

            app.container.repository.logEvent(
                eventType = "SESSION_STARTED",
                title = "Front + Back Camera recording started",
                details = "Session $activeSessionId · Combined 1-file 480p H.264",
                severity = EventSeverity.INFO
            )

            val dEngine = DualCameraRecorderEngine(
                context = this@SecurityRecordingService,
                scope = lifecycleScope,
                onProgress = { elapsed, bytes ->
                    activeCameraBytes = bytes
                    activeElapsedMs = elapsed
                    updateAggregateProgress("Front + Back")
                },
                onFinished = { completion ->
                    handleSubEngineFinished(completion, RecordingCategory.CAMERA_DUAL, cameraSegmentIndex)
                }
            )
            dualCameraEngine = dEngine
            dEngine.start(
                lifecycleOwner = this@SecurityRecordingService,
                outputFile = file,
                withAudio = withAudio,
                maxBytes = sessionSegmentLimitBytes,
                targetBitrateBps = sessionBitrate,
                targetFps = fps,
                sequentialSwitchSeconds = settings.cameraCycleSeconds
            )
        }
    }

    private fun updateAggregateProgress(labelPrefix: String) {
        val totalBytes = activeCameraBytes + activeScreenBytes + activeAudioBytes
        RecordingController.update {
            it.copy(
                elapsedMs = activeElapsedMs,
                recordedBytes = totalBytes
            )
        }
        val titleText = if (labelPrefix.isNotBlank()) labelPrefix else "Security Session"
        maybeUpdateNotification("$titleText · ${StorageManager.formatDuration(activeElapsedMs)} · ${StorageManager.formatBytes(totalBytes)}")
    }

    private fun startAudioSession() {
        if (!hasPermission(Manifest.permission.RECORD_AUDIO)) {
            reportErrorAndStop("Microphone permission is required for audio recording.")
            return
        }
        if (RecordingController.state.value.isActive) return
        if (!app.container.storageManager.hasMinimumFreeSpace()) {
            reportErrorAndStop("Low storage (< 150 MB free). Free space before recording.")
            return
        }

        lifecycleScope.launch {
            val settings = app.container.authPreferences.settingsFlow.first()
            sessionSegmentLimitBytes = settings.segmentLimitMb.toLong() * 1024L * 1024L
            activeSessionId = UUID.randomUUID().toString().take(6).uppercase()
            activeStartedAt = System.currentTimeMillis()
            audioSegmentIndex = 1
            activeCameraBytes = 0L
            activeScreenBytes = 0L
            activeAudioBytes = 0L

            val fgType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
            } else 0
            startForegroundExplicit(fgType, "Starting audio recording...")
            acquireWakeLock()
            registerScreenOffReceiverIfNeeded(settings.autoStopOnPhoneLock)

            val file = app.container.storageManager.createSegmentFile(
                RecordingCategory.AUDIO, audioSegmentIndex, activeSessionId
            )

            RecordingController.update {
                it.copy(
                    phase = RecordingPhase.RECORDING,
                    category = RecordingCategory.AUDIO,
                    activeModulesLabel = "Audio",
                    sessionId = activeSessionId,
                    segmentIndex = 1,
                    elapsedMs = 0L,
                    recordedBytes = 0L,
                    segmentLimitBytes = sessionSegmentLimitBytes,
                    activeFilePath = file.absolutePath,
                    withAudio = true,
                    isMultiModuleSession = false,
                    errorMessage = null,
                    statusMessage = "Recording audio (AAC 96 kbps)"
                )
            }

            app.container.repository.logEvent(
                eventType = "SESSION_STARTED",
                title = "Audio recording started",
                details = "Session $activeSessionId · Saved to local app vault",
                severity = EventSeverity.INFO
            )

            val engine = AudioRecorderEngine(
                scope = lifecycleScope,
                onProgress = { elapsed, bytes, level ->
                    RecordingController.update {
                        it.copy(elapsedMs = elapsed, recordedBytes = bytes, audioLevel = level)
                    }
                    maybeUpdateNotification("Audio · ${StorageManager.formatDuration(elapsed)} · ${StorageManager.formatBytes(bytes)}")
                },
                onFinished = { completion ->
                    handleSubEngineFinished(completion, RecordingCategory.AUDIO, audioSegmentIndex)
                }
            )
            audioEngine = engine
            engine.start(file, sessionSegmentLimitBytes)
        }
    }

    private fun startCameraSession(frontCamera: Boolean, withAudioRequested: Boolean) {
        if (!hasPermission(Manifest.permission.CAMERA)) {
            reportErrorAndStop("Camera permission is required for camera recording.")
            return
        }
        if (RecordingController.state.value.isActive) return
        if (!app.container.storageManager.hasMinimumFreeSpace()) {
            reportErrorAndStop("Low storage (< 150 MB free). Free space before recording.")
            return
        }

        val withAudio = withAudioRequested && hasPermission(Manifest.permission.RECORD_AUDIO)
        val category = if (frontCamera) RecordingCategory.CAMERA_FRONT else RecordingCategory.CAMERA_REAR

        lifecycleScope.launch {
            val settings = app.container.authPreferences.settingsFlow.first()
            val telemetry = VivoOptimizer.readTelemetry(this@SecurityRecordingService)
            sessionSegmentLimitBytes = settings.segmentLimitMb.toLong() * 1024L * 1024L
            sessionBitrate = if (settings.thermalGuardEnabled) telemetry.recommendedVideoBitrateBps else 1_600_000
            activeSessionId = UUID.randomUUID().toString().take(6).uppercase()
            activeStartedAt = System.currentTimeMillis()
            cameraSegmentIndex = 1
            activeCameraBytes = 0L
            activeScreenBytes = 0L
            activeAudioBytes = 0L

            var fgType = 0
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                fgType = ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA
                if (withAudio) fgType = fgType or ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
            }
            startForegroundExplicit(fgType, "Starting ${category.displayName} (480p H.264)...")
            acquireWakeLock()
            registerScreenOffReceiverIfNeeded(settings.autoStopOnPhoneLock)

            val file = app.container.storageManager.createSegmentFile(
                category, cameraSegmentIndex, activeSessionId
            )

            val thermalNotice = if (telemetry.isThermallyThrottled && settings.thermalGuardEnabled) {
                "Thermal guard active: stepped bitrate to ${sessionBitrate / 1000} kbps"
            } else null

            RecordingController.update {
                it.copy(
                    phase = RecordingPhase.RECORDING,
                    category = category,
                    activeModulesLabel = category.displayName,
                    sessionId = activeSessionId,
                    segmentIndex = 1,
                    elapsedMs = 0L,
                    recordedBytes = 0L,
                    segmentLimitBytes = sessionSegmentLimitBytes,
                    activeFilePath = file.absolutePath,
                    withAudio = withAudio,
                    isMultiModuleSession = false,
                    thermalNotice = thermalNotice,
                    errorMessage = null,
                    statusMessage = "Recording ${category.displayName} · 480p H.264"
                )
            }

            app.container.repository.logEvent(
                eventType = "SESSION_STARTED",
                title = "${category.displayName} recording started",
                details = "Session $activeSessionId · 480p H.264 · Saved to local app vault",
                severity = EventSeverity.INFO
            )

            val engine = CameraRecorderEngine(
                context = this@SecurityRecordingService,
                onProgress = { elapsed, bytes ->
                    RecordingController.update {
                        it.copy(elapsedMs = elapsed, recordedBytes = bytes)
                    }
                    maybeUpdateNotification("${category.displayName} · ${StorageManager.formatDuration(elapsed)} · ${StorageManager.formatBytes(bytes)}")
                },
                onFinished = { completion ->
                    handleSubEngineFinished(completion, category, cameraSegmentIndex)
                }
            )
            cameraEngine = engine
            engine.start(
                lifecycleOwner = this@SecurityRecordingService,
                outputFile = file,
                useFrontCamera = frontCamera,
                withAudio = withAudio,
                maxBytes = sessionSegmentLimitBytes,
                targetBitrateBps = sessionBitrate,
                surfaceProvider = pendingPreviewSurfaceProvider
            )
        }
    }

    private fun startScreenSession(resultCode: Int, data: Intent?, withAudioRequested: Boolean) {
        if (resultCode != Activity.RESULT_OK || data == null) {
            reportErrorAndStop("Screen capture authorization was cancelled.")
            return
        }
        if (RecordingController.state.value.isActive) return
        if (!app.container.storageManager.hasMinimumFreeSpace()) {
            reportErrorAndStop("Low storage (< 150 MB free). Free space before recording.")
            return
        }

        val withAudio = withAudioRequested && hasPermission(Manifest.permission.RECORD_AUDIO)

        lifecycleScope.launch {
            val settings = app.container.authPreferences.settingsFlow.first()
            val telemetry = VivoOptimizer.readTelemetry(this@SecurityRecordingService)
            sessionSegmentLimitBytes = settings.segmentLimitMb.toLong() * 1024L * 1024L
            sessionBitrate = if (settings.thermalGuardEnabled) telemetry.recommendedVideoBitrateBps else 1_600_000
            val fps = if (settings.thermalGuardEnabled) telemetry.recommendedFps else 30
            activeSessionId = UUID.randomUUID().toString().take(6).uppercase()
            activeStartedAt = System.currentTimeMillis()
            screenSegmentIndex = 1
            activeCameraBytes = 0L
            activeScreenBytes = 0L
            activeAudioBytes = 0L

            var fgType = 0
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                fgType = ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
                if (withAudio) fgType = fgType or ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
            }
            startForegroundExplicit(fgType, "Preparing entire-screen capture (480p H.264)...")
            acquireWakeLock()
            registerScreenOffReceiverIfNeeded(settings.autoStopOnPhoneLock)

            val projectionManager = getSystemService(MediaProjectionManager::class.java)
            val mediaProjection = runCatching {
                projectionManager?.getMediaProjection(resultCode, data)
            }.getOrNull()

            if (mediaProjection == null) {
                reportErrorAndStop("Could not obtain MediaProjection session.")
                return@launch
            }

            val file = app.container.storageManager.createSegmentFile(
                RecordingCategory.SCREEN, screenSegmentIndex, activeSessionId
            )

            val thermalNotice = if (telemetry.isThermallyThrottled && settings.thermalGuardEnabled) {
                "Thermal guard active: ${fps} fps @ ${sessionBitrate / 1000} kbps"
            } else null

            RecordingController.update {
                it.copy(
                    phase = RecordingPhase.RECORDING,
                    category = RecordingCategory.SCREEN,
                    activeModulesLabel = "Entire Screen",
                    sessionId = activeSessionId,
                    segmentIndex = 1,
                    elapsedMs = 0L,
                    recordedBytes = 0L,
                    segmentLimitBytes = sessionSegmentLimitBytes,
                    activeFilePath = file.absolutePath,
                    withAudio = withAudio,
                    isMultiModuleSession = false,
                    thermalNotice = thermalNotice,
                    errorMessage = null,
                    statusMessage = "Recording entire screen · 480p H.264"
                )
            }

            app.container.repository.logEvent(
                eventType = "SESSION_STARTED",
                title = "Screen recording started",
                details = "Session $activeSessionId · 480p H.264 · Saved to local app vault",
                severity = EventSeverity.INFO
            )

            val engine = ScreenRecorderEngine(
                context = this@SecurityRecordingService,
                scope = lifecycleScope,
                onProgress = { elapsed, bytes ->
                    RecordingController.update {
                        it.copy(elapsedMs = elapsed, recordedBytes = bytes)
                    }
                    maybeUpdateNotification("Screen · ${StorageManager.formatDuration(elapsed)} · ${StorageManager.formatBytes(bytes)}")
                },
                onFinished = { completion ->
                    handleSubEngineFinished(completion, RecordingCategory.SCREEN, screenSegmentIndex)
                }
            )
            screenEngine = engine
            engine.start(mediaProjection, file, withAudio, sessionSegmentLimitBytes, sessionBitrate, fps)
        }
    }

    private fun pauseActiveSession() {
        val current = RecordingController.state.value
        if (current.phase != RecordingPhase.RECORDING) return
        audioEngine?.pause()
        cameraEngine?.pause()
        dualCameraEngine?.pause()
        screenEngine?.pause()
        RecordingController.update { it.copy(phase = RecordingPhase.PAUSED, statusMessage = "Paused", audioLevel = 0f) }
        updateNotification("Paused · ${current.activeModulesLabel.ifBlank { current.category?.displayName ?: "Session" }}")
    }

    private fun resumeActiveSession() {
        val current = RecordingController.state.value
        if (current.phase != RecordingPhase.PAUSED) return
        audioEngine?.resume()
        cameraEngine?.resume()
        dualCameraEngine?.resume()
        screenEngine?.resume()
        RecordingController.update {
            it.copy(
                phase = RecordingPhase.RECORDING,
                statusMessage = "Recording ${current.activeModulesLabel.ifBlank { current.category?.displayName ?: "" }}"
            )
        }
        updateNotification("Resumed · ${current.activeModulesLabel.ifBlank { current.category?.displayName ?: "Session" }}")
    }

    private fun stopActiveSession() {
        if (!RecordingController.state.value.isActive) {
            cleanupAndStopSelf()
            return
        }
        RecordingController.update {
            it.copy(phase = RecordingPhase.STOPPING, statusMessage = "Saving to local vault...")
        }
        audioEngine?.stop()
        cameraEngine?.stop()
        dualCameraEngine?.stop()
        screenEngine?.stop()
    }

    private fun handleSubEngineFinished(
        completion: EngineCompletion,
        category: RecordingCategory,
        segmentIndex: Int
    ) {
        when (category) {
            RecordingCategory.CAMERA_FRONT, RecordingCategory.CAMERA_REAR -> cameraEngine = null
            RecordingCategory.CAMERA_DUAL -> dualCameraEngine = null
            RecordingCategory.SCREEN -> screenEngine = null
            RecordingCategory.AUDIO -> audioEngine = null
        }

        lifecycleScope.launch(Dispatchers.IO) {
            val file = completion.file
            val hasUsableFile = file.exists() && completion.fileSizeBytes > 1024L
            val status = when {
                completion.reachedSegmentLimit -> RecordingStatus.SEGMENT_LIMIT_REACHED
                completion.interrupted -> RecordingStatus.INTERRUPTED
                else -> RecordingStatus.COMPLETED
            }

            if (hasUsableFile) {
                val duration = completion.durationMs.takeIf { it > 0L }
                    ?: app.container.storageManager.probeDurationMs(file)
                val title = "${category.displayName} $activeSessionId · Seg $segmentIndex"
                val id = app.container.repository.insertRecording(
                    RecordingEntity(
                        title = title,
                        category = category.name,
                        filePath = file.absolutePath,
                        fileSizeBytes = completion.fileSizeBytes,
                        durationMs = duration,
                        width = completion.width,
                        height = completion.height,
                        videoCodec = completion.videoCodec,
                        audioCodec = completion.audioCodec,
                        bitrateBps = completion.bitrateBps,
                        segmentIndex = segmentIndex,
                        sessionId = activeSessionId,
                        startedAt = activeStartedAt,
                        endedAt = System.currentTimeMillis(),
                        status = status.name,
                        notes = when {
                            completion.reachedSegmentLimit -> "Stopped safely at configured segment limit"
                            completion.error != null -> completion.error
                            else -> "Saved locally in ASMIT vault"
                        }
                    )
                )

                val eventTitle = when (status) {
                    RecordingStatus.SEGMENT_LIMIT_REACHED -> "Segment limit reached safely"
                    RecordingStatus.INTERRUPTED -> "Recording interrupted"
                    else -> "${category.displayName} saved locally"
                }
                val severity = when (status) {
                    RecordingStatus.SEGMENT_LIMIT_REACHED -> EventSeverity.WARNING
                    RecordingStatus.INTERRUPTED -> EventSeverity.ALERT
                    else -> EventSeverity.SUCCESS
                }
                app.container.repository.logEvent(
                    eventType = "SESSION_${status.name}",
                    title = eventTitle,
                    details = "${StorageManager.formatDuration(duration)} · ${StorageManager.formatBytes(completion.fileSizeBytes)}",
                    severity = severity,
                    relatedRecordingId = id
                )

                if (completion.reachedSegmentLimit) {
                    postSecurityNotice(
                        "Segment limit reached",
                        "ASMIT stopped ${category.displayName} segment $segmentIndex safely in your local vault."
                    )
                }
            } else if (completion.error != null) {
                app.container.repository.logEvent(
                    eventType = "SESSION_ERROR",
                    title = "${category.displayName} interrupted",
                    details = completion.error,
                    severity = EventSeverity.ALERT
                )
            }

            checkAllEnginesStopped(completion.error, hasUsableFile)
        }
    }

    private fun checkAllEnginesStopped(lastError: String? = null, hasUsableFile: Boolean = true) {
        val anyActive = (cameraEngine?.isActive() == true) ||
            (dualCameraEngine?.isActive() == true) ||
            (screenEngine?.isActive() == true) ||
            (audioEngine?.isActive() == true)
        if (!anyActive) {
            if (lastError != null && !hasUsableFile) {
                RecordingController.update {
                    it.copy(
                        phase = RecordingPhase.ERROR,
                        errorMessage = lastError,
                        statusMessage = lastError,
                        audioLevel = 0f
                    )
                }
            } else {
                RecordingController.resetToIdle("Saved cleanly to local ASMIT vault")
            }
            cleanupAndStopSelf()
        }
    }

    private fun reportErrorAndStop(message: String) {
        RecordingController.update {
            it.copy(phase = RecordingPhase.ERROR, errorMessage = message, statusMessage = message)
        }
        cleanupAndStopSelf()
    }

    private fun cleanupAndStopSelf() {
        audioEngine = null
        cameraEngine = null
        dualCameraEngine = null
        screenEngine = null
        unregisterScreenOffReceiver()
        releaseWakeLock()
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun registerScreenOffReceiverIfNeeded(enabled: Boolean) {
        if (!enabled || screenOffReceiverRegistered) return
        val filter = IntentFilter(Intent.ACTION_SCREEN_OFF)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            registerReceiver(screenOffReceiver, filter, RECEIVER_NOT_EXPORTED)
        } else {
            registerReceiver(screenOffReceiver, filter)
        }
        screenOffReceiverRegistered = true
    }

    private fun unregisterScreenOffReceiver() {
        if (!screenOffReceiverRegistered) return
        runCatching { unregisterReceiver(screenOffReceiver) }
        screenOffReceiverRegistered = false
    }

    private fun startForegroundExplicit(fgTypes: Int, text: String) {
        val notification = buildRecordingNotification(text)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && fgTypes != 0) {
            startForeground(NOTIF_ID_RECORDING, notification, fgTypes)
        } else {
            startForeground(NOTIF_ID_RECORDING, notification)
        }
    }

    private fun maybeUpdateNotification(text: String) {
        val now = System.currentTimeMillis()
        if (now - lastNotifUpdateMs >= 1500L) {
            lastNotifUpdateMs = now
            updateNotification(text)
        }
    }

    private fun updateNotification(text: String) {
        val nm = getSystemService(NotificationManager::class.java) ?: return
        nm.notify(NOTIF_ID_RECORDING, buildRecordingNotification(text))
    }

    private fun buildRecordingNotification(contentText: String): Notification {
        val openIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val openPending = PendingIntent.getActivity(
            this, 0, openIntent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        val stopIntent = Intent(this, SecurityRecordingService::class.java).apply {
            action = ACTION_STOP
        }
        val stopPending = PendingIntent.getService(
            this, 1, stopIntent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        val isPaused = RecordingController.state.value.phase == RecordingPhase.PAUSED
        val toggleIntent = Intent(this, SecurityRecordingService::class.java).apply {
            action = if (isPaused) ACTION_RESUME else ACTION_PAUSE
        }
        val togglePending = PendingIntent.getService(
            this, 2, toggleIntent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        return NotificationCompat.Builder(this, AsmitApp.CHANNEL_RECORDING)
            .setSmallIcon(R.drawable.ic_stat_asmit)
            .setContentTitle(getString(R.string.notif_recording_title))
            .setContentText(contentText)
            .setOngoing(true)
            .setSilent(true)
            .setContentIntent(openPending)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .addAction(
                0,
                if (isPaused) getString(R.string.notif_recording_resume)
                else getString(R.string.notif_recording_pause),
                togglePending
            )
            .addAction(0, getString(R.string.notif_recording_stop), stopPending)
            .build()
    }

    private fun postSecurityNotice(title: String, body: String) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            !hasPermission(Manifest.permission.POST_NOTIFICATIONS)
        ) return
        val nm = getSystemService(NotificationManager::class.java) ?: return
        val notification = NotificationCompat.Builder(this, AsmitApp.CHANNEL_SECURITY)
            .setSmallIcon(R.drawable.ic_stat_asmit)
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setAutoCancel(true)
            .build()
        nm.notify(NOTIF_ID_SECURITY, notification)
    }

    private fun acquireWakeLock() {
        if (wakeLock?.isHeld == true) return
        val pm = getSystemService(PowerManager::class.java) ?: return
        wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "ASMIT::RecordingLock").apply {
            acquire(2 * 60 * 60 * 1000L)
        }
    }

    private fun releaseWakeLock() {
        runCatching {
            if (wakeLock?.isHeld == true) wakeLock?.release()
        }
        wakeLock = null
    }

    private fun hasPermission(permission: String): Boolean =
        ContextCompat.checkSelfPermission(this, permission) == PackageManager.PERMISSION_GRANTED

    override fun onDestroy() {
        audioEngine?.stop()
        cameraEngine?.stop()
        dualCameraEngine?.stop()
        screenEngine?.stop()
        unregisterScreenOffReceiver()
        releaseWakeLock()
        super.onDestroy()
    }

    companion object {
        const val ACTION_START_AUDIO = "com.asmit.action.START_AUDIO"
        const val ACTION_START_CAMERA = "com.asmit.action.START_CAMERA"
        const val ACTION_START_DUAL_CAMERA = "com.asmit.action.START_DUAL_CAMERA"
        const val ACTION_START_SCREEN = "com.asmit.action.START_SCREEN"
        const val ACTION_START_ARMED_ALL = "com.asmit.action.START_ARMED_ALL"
        const val ACTION_PAUSE = "com.asmit.action.PAUSE"
        const val ACTION_RESUME = "com.asmit.action.RESUME"
        const val ACTION_STOP = "com.asmit.action.STOP"

        const val EXTRA_FRONT_CAMERA = "extra_front_camera"
        const val EXTRA_WITH_AUDIO = "extra_with_audio"
        const val EXTRA_PROJECTION_RESULT_CODE = "extra_projection_result_code"
        const val EXTRA_PROJECTION_DATA = "extra_projection_data"

        private const val NOTIF_ID_RECORDING = 4101
        private const val NOTIF_ID_SECURITY = 4102

        @Volatile
        var pendingPreviewSurfaceProvider: Preview.SurfaceProvider? = null

        fun startAudio(context: Context) {
            val intent = Intent(context, SecurityRecordingService::class.java).apply {
                action = ACTION_START_AUDIO
            }
            ContextCompat.startForegroundService(context, intent)
        }

        fun startCamera(context: Context, frontCamera: Boolean, withAudio: Boolean) {
            val intent = Intent(context, SecurityRecordingService::class.java).apply {
                action = ACTION_START_CAMERA
                putExtra(EXTRA_FRONT_CAMERA, frontCamera)
                putExtra(EXTRA_WITH_AUDIO, withAudio)
            }
            ContextCompat.startForegroundService(context, intent)
        }

        fun startDualCamera(context: Context, withAudio: Boolean) {
            val intent = Intent(context, SecurityRecordingService::class.java).apply {
                action = ACTION_START_DUAL_CAMERA
                putExtra(EXTRA_WITH_AUDIO, withAudio)
            }
            ContextCompat.startForegroundService(context, intent)
        }

        fun startScreen(context: Context, resultCode: Int, data: Intent, withAudio: Boolean) {
            val intent = Intent(context, SecurityRecordingService::class.java).apply {
                action = ACTION_START_SCREEN
                putExtra(EXTRA_PROJECTION_RESULT_CODE, resultCode)
                putExtra(EXTRA_PROJECTION_DATA, data)
                putExtra(EXTRA_WITH_AUDIO, withAudio)
            }
            ContextCompat.startForegroundService(context, intent)
        }

        fun startArmedAll(context: Context, resultCode: Int = Activity.RESULT_CANCELED, data: Intent? = null) {
            val intent = Intent(context, SecurityRecordingService::class.java).apply {
                action = ACTION_START_ARMED_ALL
                putExtra(EXTRA_PROJECTION_RESULT_CODE, resultCode)
                if (data != null) putExtra(EXTRA_PROJECTION_DATA, data)
            }
            ContextCompat.startForegroundService(context, intent)
        }

        fun pause(context: Context) {
            val intent = Intent(context, SecurityRecordingService::class.java).apply {
                action = ACTION_PAUSE
            }
            context.startService(intent)
        }

        fun resume(context: Context) {
            val intent = Intent(context, SecurityRecordingService::class.java).apply {
                action = ACTION_RESUME
            }
            context.startService(intent)
        }

        fun stop(context: Context) {
            val intent = Intent(context, SecurityRecordingService::class.java).apply {
                action = ACTION_STOP
            }
            context.startService(intent)
        }
    }
}
