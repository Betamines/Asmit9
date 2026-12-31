package com.example.recording

import android.annotation.SuppressLint
import android.content.Context
import androidx.camera.core.CameraSelector
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.video.FallbackStrategy
import androidx.camera.video.FileOutputOptions
import androidx.camera.video.Quality
import androidx.camera.video.QualitySelector
import androidx.camera.video.Recorder
import androidx.camera.video.Recording
import androidx.camera.video.VideoCapture
import androidx.camera.video.VideoRecordEvent
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleOwner
import com.example.data.StorageManager
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean

/**
 * CameraX 480p (SD) H.264/AAC video recording engine for front & rear lenses.
 * Optimized for Vivo T3 Pro 5G lifecycle safety, low thermal load, and strict segment limits.
 */
class CameraRecorderEngine(
    private val context: Context,
    private val onProgress: (elapsedMs: Long, bytes: Long) -> Unit,
    private val onFinished: (EngineCompletion) -> Unit
) {
    private var cameraProvider: ProcessCameraProvider? = null
    private var activeRecording: Recording? = null
    private var videoCapture: VideoCapture<Recorder>? = null
    private val limitTriggered = AtomicBoolean(false)
    private val active = AtomicBoolean(false)
    private var lastElapsedMs = 0L
    private var lastBytes = 0L
    private var currentFile: File? = null

    @SuppressLint("MissingPermission")
    fun start(
        lifecycleOwner: LifecycleOwner,
        outputFile: File,
        useFrontCamera: Boolean,
        withAudio: Boolean,
        maxBytes: Long,
        targetBitrateBps: Int,
        surfaceProvider: Preview.SurfaceProvider? = null
    ) {
        if (!active.compareAndSet(false, true)) return
        limitTriggered.set(false)
        currentFile = outputFile
        lastElapsedMs = 0L
        lastBytes = 0L

        val safeLimit = (maxBytes - StorageManager.SEGMENT_SAFETY_MARGIN_BYTES)
            .coerceAtLeast(2L * 1024L * 1024L)
        val executor = ContextCompat.getMainExecutor(context)
        val providerFuture = ProcessCameraProvider.getInstance(context)

        providerFuture.addListener({
            try {
                val provider = providerFuture.get()
                cameraProvider = provider

                val qualitySelector = QualitySelector.from(
                    Quality.SD, // 480p (720x480 / 854x480 class)
                    FallbackStrategy.lowerQualityOrHigherThan(Quality.SD)
                )

                val recorder = Recorder.Builder()
                    .setQualitySelector(qualitySelector)
                    .setTargetVideoEncodingBitRate(targetBitrateBps)
                    .build()

                val capture = VideoCapture.withOutput(recorder)
                videoCapture = capture

                val cameraSelector = if (useFrontCamera) {
                    CameraSelector.DEFAULT_FRONT_CAMERA
                } else {
                    CameraSelector.DEFAULT_BACK_CAMERA
                }

                provider.unbindAll()

                if (surfaceProvider != null) {
                    val preview = Preview.Builder().build().also {
                        it.setSurfaceProvider(surfaceProvider)
                    }
                    provider.bindToLifecycle(lifecycleOwner, cameraSelector, preview, capture)
                } else {
                    provider.bindToLifecycle(lifecycleOwner, cameraSelector, capture)
                }

                val fileOptions = FileOutputOptions.Builder(outputFile)
                    .setFileSizeLimit(safeLimit)
                    .build()

                val pending = recorder.prepareRecording(context, fileOptions).apply {
                    if (withAudio) withAudioEnabled()
                }

                activeRecording = pending.start(executor) { event ->
                    when (event) {
                        is VideoRecordEvent.Status -> {
                            val elapsed = event.recordingStats.recordedDurationNanos / 1_000_000L
                            val bytes = event.recordingStats.numBytesRecorded
                            lastElapsedMs = elapsed
                            lastBytes = bytes
                            onProgress(elapsed, bytes)
                            if (bytes >= safeLimit && limitTriggered.compareAndSet(false, true)) {
                                activeRecording?.stop()
                            }
                        }

                        is VideoRecordEvent.Finalize -> {
                            val reachedLimit = limitTriggered.get() ||
                                event.error == VideoRecordEvent.Finalize.ERROR_FILE_SIZE_LIMIT_REACHED
                            val hasError = event.hasError() && !reachedLimit
                            val errMsg = if (hasError) {
                                event.cause?.localizedMessage ?: "Camera recording error (${event.error})"
                            } else null

                            val finalElapsed = (event.recordingStats.recordedDurationNanos / 1_000_000L)
                                .takeIf { it > 0L } ?: lastElapsedMs
                            val finalBytes = outputFile.takeIf { it.exists() }?.length()
                                ?: event.recordingStats.numBytesRecorded

                            releaseCamera()
                            active.set(false)
                            onFinished(
                                EngineCompletion(
                                    file = outputFile,
                                    durationMs = finalElapsed,
                                    fileSizeBytes = finalBytes,
                                    width = 640,
                                    height = 480,
                                    videoCodec = "H.264",
                                    audioCodec = if (withAudio) "AAC" else "None",
                                    bitrateBps = targetBitrateBps,
                                    reachedSegmentLimit = reachedLimit,
                                    interrupted = hasError,
                                    error = errMsg
                                )
                            )
                        }
                    }
                }
            } catch (e: Exception) {
                releaseCamera()
                active.set(false)
                onFinished(
                    EngineCompletion(
                        file = outputFile,
                        durationMs = lastElapsedMs,
                        fileSizeBytes = outputFile.takeIf { it.exists() }?.length() ?: 0L,
                        width = 640,
                        height = 480,
                        videoCodec = "H.264",
                        audioCodec = if (withAudio) "AAC" else "None",
                        bitrateBps = targetBitrateBps,
                        reachedSegmentLimit = false,
                        interrupted = true,
                        error = e.localizedMessage ?: "Unable to start camera recording (camera may be in use)."
                    )
                )
            }
        }, executor)
    }

    fun pause() {
        runCatching { activeRecording?.pause() }
    }

    fun resume() {
        runCatching { activeRecording?.resume() }
    }

    fun stop() {
        runCatching { activeRecording?.stop() }
    }

    fun isActive(): Boolean = active.get()

    private fun releaseCamera() {
        runCatching { activeRecording = null }
        runCatching { cameraProvider?.unbindAll() }
        videoCapture = null
    }
}
