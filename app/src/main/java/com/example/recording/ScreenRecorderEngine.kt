package com.example.recording

import android.annotation.SuppressLint
import android.content.Context
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMuxer
import android.media.MediaRecorder
import android.media.projection.MediaProjection
import android.os.Handler
import android.os.Looper
import android.util.DisplayMetrics
import android.view.Surface
import com.example.data.StorageManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.roundToInt

/**
 * Compliant MediaProjection + MediaCodec (H.264 480p) + optional AudioRecord (AAC) screen recorder.
 * Respects Android 14/15/16 MediaProjection callbacks, thermal throttling bitrates, and safe
 * segment limits with synchronized audio/video PTS timestamps.
 */
class ScreenRecorderEngine(
    private val context: Context,
    private val scope: CoroutineScope,
    private val onProgress: (elapsedMs: Long, bytes: Long) -> Unit,
    private val onFinished: (EngineCompletion) -> Unit
) {
    private val isRunning = AtomicBoolean(false)
    private val isPaused = AtomicBoolean(false)
    private val stopRequested = AtomicBoolean(false)
    private var workerJob: Job? = null

    private var virtualDisplay: VirtualDisplay? = null
    private var projectionCallback: MediaProjection.Callback? = null

    @SuppressLint("MissingPermission")
    fun start(
        mediaProjection: MediaProjection,
        outputFile: File,
        withAudio: Boolean,
        maxBytes: Long,
        targetBitrateBps: Int,
        targetFps: Int
    ) {
        if (!isRunning.compareAndSet(false, true)) return
        isPaused.set(false)
        stopRequested.set(false)

        val (width, height, densityDpi) = compute480pDimensions()
        val safeLimit = (maxBytes - StorageManager.SEGMENT_SAFETY_MARGIN_BYTES)
            .coerceAtLeast(2L * 1024L * 1024L)

        // Android 14+ requires registering a callback BEFORE creating VirtualDisplay
        val cb = object : MediaProjection.Callback() {
            override fun onStop() {
                stopRequested.set(true)
            }
        }
        projectionCallback = cb
        mediaProjection.registerCallback(cb, Handler(Looper.getMainLooper()))

        workerJob = scope.launch(Dispatchers.IO) {
            var videoEncoder: MediaCodec? = null
            var audioEncoder: MediaCodec? = null
            var audioRecord: AudioRecord? = null
            var muxer: MediaMuxer? = null
            var inputSurface: Surface? = null

            val muxerLock = Any()
            var muxerStarted = false
            var videoTrack = -1
            var audioTrack = -1
            val expectedTracks = if (withAudio) 2 else 1
            var addedTracks = 0

            var reachedLimit = false
            var errorMsg: String? = null
            var elapsedMs = 0L
            var startWallMs = System.currentTimeMillis()
            var pausedAccumMs = 0L
            var pauseStartedMs = 0L

            try {
                // Configure H.264 480p video encoder
                val vFormat = MediaFormat.createVideoFormat(
                    MediaFormat.MIMETYPE_VIDEO_AVC,
                    width,
                    height
                ).apply {
                    setInteger(
                        MediaFormat.KEY_COLOR_FORMAT,
                        MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface
                    )
                    setInteger(MediaFormat.KEY_BIT_RATE, targetBitrateBps)
                    setInteger(MediaFormat.KEY_FRAME_RATE, targetFps)
                    setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 2)
                }

                videoEncoder = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
                videoEncoder.configure(vFormat, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
                inputSurface = videoEncoder.createInputSurface()
                videoEncoder.start()

                muxer = MediaMuxer(outputFile.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)

                // Optional synchronized AAC microphone track
                val sampleRate = 44100
                val audioBitrate = 96_000
                var audioJob: Job? = null

                if (withAudio) {
                    val minBuf = AudioRecord.getMinBufferSize(
                        sampleRate,
                        AudioFormat.CHANNEL_IN_MONO,
                        AudioFormat.ENCODING_PCM_16BIT
                    ).coerceAtLeast(4096) * 2
                    val ar = AudioRecord(
                        MediaRecorder.AudioSource.MIC,
                        sampleRate,
                        AudioFormat.CHANNEL_IN_MONO,
                        AudioFormat.ENCODING_PCM_16BIT,
                        minBuf
                    )
                    if (ar.state == AudioRecord.STATE_INITIALIZED) {
                        audioRecord = ar
                        val aFormat = MediaFormat.createAudioFormat(
                            MediaFormat.MIMETYPE_AUDIO_AAC,
                            sampleRate,
                            1
                        ).apply {
                            setInteger(
                                MediaFormat.KEY_AAC_PROFILE,
                                MediaCodecInfo.CodecProfileLevel.AACObjectLC
                            )
                            setInteger(MediaFormat.KEY_BIT_RATE, audioBitrate)
                            setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, minBuf)
                        }
                        audioEncoder = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC)
                        audioEncoder.configure(aFormat, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
                        audioEncoder.start()
                        ar.startRecording()

                        audioJob = launch(Dispatchers.IO) {
                            val pcm = ByteArray(4096)
                            val aInfo = MediaCodec.BufferInfo()
                            var samplesWritten = 0L
                            while (isActive && !stopRequested.get()) {
                                if (isPaused.get()) {
                                    Thread.sleep(30)
                                    continue
                                }
                                val read = ar.read(pcm, 0, pcm.size)
                                if (read > 0) {
                                    val inIdx = audioEncoder.dequeueInputBuffer(10_000)
                                    if (inIdx >= 0) {
                                        val buf = audioEncoder.getInputBuffer(inIdx)
                                        buf?.clear()
                                        buf?.put(pcm, 0, read)
                                        val ptsUs = (samplesWritten * 1_000_000L) / sampleRate
                                        samplesWritten += read / 2
                                        audioEncoder.queueInputBuffer(inIdx, 0, read, ptsUs, 0)
                                    }
                                }
                                var outIdx = audioEncoder.dequeueOutputBuffer(aInfo, 0)
                                while (outIdx >= 0 || outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                                    if (outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                                        synchronized(muxerLock) {
                                            if (audioTrack < 0) {
                                                audioTrack = muxer.addTrack(audioEncoder.outputFormat)
                                                addedTracks++
                                                if (!muxerStarted && addedTracks >= expectedTracks) {
                                                    muxer.start()
                                                    muxerStarted = true
                                                }
                                            }
                                        }
                                    } else {
                                        val outBuf = audioEncoder.getOutputBuffer(outIdx)
                                        if (outBuf != null && muxerStarted &&
                                            (aInfo.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0 &&
                                            aInfo.size > 0
                                        ) {
                                            outBuf.position(aInfo.offset)
                                            outBuf.limit(aInfo.offset + aInfo.size)
                                            synchronized(muxerLock) {
                                                muxer.writeSampleData(audioTrack, outBuf, aInfo)
                                            }
                                        }
                                        audioEncoder.releaseOutputBuffer(outIdx, false)
                                    }
                                    outIdx = audioEncoder.dequeueOutputBuffer(aInfo, 0)
                                }
                            }
                        }
                    }
                }

                val effectiveExpectedTracks = if (audioEncoder != null) 2 else 1

                virtualDisplay = mediaProjection.createVirtualDisplay(
                    "ASMIT_ScreenCapture",
                    width,
                    height,
                    densityDpi,
                    DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
                    inputSurface,
                    null,
                    null
                )

                val vInfo = MediaCodec.BufferInfo()
                var baseVideoPtsUs = -1L
                var lastReportMs = 0L

                while (isActive && !stopRequested.get()) {
                    if (isPaused.get()) {
                        if (pauseStartedMs == 0L) pauseStartedMs = System.currentTimeMillis()
                        Thread.sleep(40)
                        continue
                    } else if (pauseStartedMs != 0L) {
                        pausedAccumMs += System.currentTimeMillis() - pauseStartedMs
                        pauseStartedMs = 0L
                    }

                    val outIdx = videoEncoder.dequeueOutputBuffer(vInfo, 10_000)
                    if (outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                        synchronized(muxerLock) {
                            if (videoTrack < 0) {
                                videoTrack = muxer.addTrack(videoEncoder.outputFormat)
                                addedTracks++
                                if (!muxerStarted && addedTracks >= effectiveExpectedTracks) {
                                    muxer.start()
                                    muxerStarted = true
                                }
                            }
                        }
                    } else if (outIdx >= 0) {
                        val outBuf = videoEncoder.getOutputBuffer(outIdx)
                        if (outBuf != null && muxerStarted &&
                            (vInfo.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0 &&
                            vInfo.size > 0
                        ) {
                            if (baseVideoPtsUs < 0L) baseVideoPtsUs = vInfo.presentationTimeUs
                            vInfo.presentationTimeUs = (vInfo.presentationTimeUs - baseVideoPtsUs)
                                .coerceAtLeast(0L)
                            outBuf.position(vInfo.offset)
                            outBuf.limit(vInfo.offset + vInfo.size)
                            synchronized(muxerLock) {
                                muxer.writeSampleData(videoTrack, outBuf, vInfo)
                            }
                        }
                        videoEncoder.releaseOutputBuffer(outIdx, false)
                    }

                    val now = System.currentTimeMillis()
                    if (now - lastReportMs >= 200L) {
                        lastReportMs = now
                        elapsedMs = (now - startWallMs - pausedAccumMs).coerceAtLeast(0L)
                        val bytes = outputFile.length()
                        onProgress(elapsedMs, bytes)
                        if (bytes >= safeLimit) {
                            reachedLimit = true
                            stopRequested.set(true)
                        }
                    }
                }

                runCatching { videoEncoder.signalEndOfInputStream() }
                audioJob?.join()
            } catch (_: CancellationException) {
                // Graceful stop
            } catch (e: Exception) {
                errorMsg = e.localizedMessage ?: "Screen recording interrupted"
            } finally {
                runCatching { virtualDisplay?.release() }
                virtualDisplay = null
                runCatching { projectionCallback?.let { mediaProjection.unregisterCallback(it) } }
                projectionCallback = null
                runCatching { mediaProjection.stop() }

                runCatching { audioRecord?.stop() }
                runCatching { audioRecord?.release() }
                runCatching { audioEncoder?.stop() }
                runCatching { audioEncoder?.release() }
                runCatching { videoEncoder?.stop() }
                runCatching { videoEncoder?.release() }
                runCatching { inputSurface?.release() }

                if (muxerStarted) {
                    runCatching { muxer?.stop() }
                }
                runCatching { muxer?.release() }

                isRunning.set(false)
                val finalSize = outputFile.takeIf { it.exists() }?.length() ?: 0L
                onFinished(
                    EngineCompletion(
                        file = outputFile,
                        durationMs = elapsedMs,
                        fileSizeBytes = finalSize,
                        width = width,
                        height = height,
                        videoCodec = "H.264",
                        audioCodec = if (audioEncoder != null) "AAC" else "None",
                        bitrateBps = targetBitrateBps,
                        reachedSegmentLimit = reachedLimit,
                        interrupted = errorMsg != null,
                        error = errorMsg
                    )
                )
            }
        }
    }

    fun pause() {
        isPaused.set(true)
    }

    fun resume() {
        isPaused.set(false)
    }

    fun stop() {
        stopRequested.set(true)
    }

    fun isActive(): Boolean = isRunning.get()

    private fun compute480pDimensions(): Triple<Int, Int, Int> {
        val dm: DisplayMetrics = context.resources.displayMetrics
        val rawW = dm.widthPixels.coerceAtLeast(480)
        val rawH = dm.heightPixels.coerceAtLeast(480)
        val dpi = dm.densityDpi.coerceAtLeast(160)

        val shortEdgeTarget = 480
        val scale = shortEdgeTarget.toFloat() / minOf(rawW, rawH).toFloat()
        // H.264 encoders require even dimensions (multiple of 2, best multiple of 16)
        val w = ((rawW * scale).roundToInt() / 16).coerceAtLeast(30) * 16
        val h = ((rawH * scale).roundToInt() / 16).coerceAtLeast(30) * 16
        return Triple(w, h, dpi)
    }
}
