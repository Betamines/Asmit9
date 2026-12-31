package com.example.recording

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.SurfaceTexture
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMuxer
import android.media.MediaRecorder
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLContext
import android.opengl.EGLDisplay
import android.opengl.EGLExt
import android.opengl.EGLSurface
import android.opengl.GLES11Ext
import android.opengl.GLES20
import android.opengl.Matrix
import android.os.Handler
import android.os.HandlerThread
import android.view.Surface
import androidx.camera.core.CameraSelector
import androidx.camera.core.ConcurrentCamera
import androidx.camera.core.Preview
import androidx.camera.core.UseCaseGroup
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleOwner
import com.example.data.StorageManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Records BOTH Front and Rear cameras into ONE single 480p H.264/AAC MP4 file.
 *
 * - On devices exposing CameraX ConcurrentCamera (Front + Back simultaneously), renders
 *   Rear Camera (top half) + Front Camera (bottom half) live via OpenGL ES into one H.264 stream.
 * - On devices whose Camera HAL restricts to one active lens at a time, automatically alternates
 *   Front <-> Rear into the SAME continuous MediaCodec/MediaMuxer stream so there is still only
 *   one combined Front+Back camera video file.
 */
class DualCameraRecorderEngine(
    private val context: Context,
    private val scope: CoroutineScope,
    private val onProgress: (elapsedMs: Long, bytes: Long) -> Unit,
    private val onFinished: (EngineCompletion) -> Unit
) {
    private val isRunning = AtomicBoolean(false)
    private val isPaused = AtomicBoolean(false)
    private val stopRequested = AtomicBoolean(false)

    private var workerJob: Job? = null
    private var switchJob: Job? = null
    private var cameraProvider: ProcessCameraProvider? = null

    @Volatile
    private var usingConcurrentMode = false

    @Volatile
    private var activeSequentialFront = true

    @SuppressLint("MissingPermission")
    fun start(
        lifecycleOwner: LifecycleOwner,
        outputFile: File,
        withAudio: Boolean,
        maxBytes: Long,
        targetBitrateBps: Int,
        targetFps: Int = 30,
        sequentialSwitchSeconds: Int = 10
    ) {
        if (!isRunning.compareAndSet(false, true)) return
        isPaused.set(false)
        stopRequested.set(false)
        usingConcurrentMode = false
        activeSequentialFront = true

        val outWidth = 480
        val outHeight = 800
        val safeLimit = (maxBytes - StorageManager.SEGMENT_SAFETY_MARGIN_BYTES)
            .coerceAtLeast(2L * 1024L * 1024L)

        val glThread = HandlerThread("ASMIT-DualCam-GL").apply { start() }
        val glHandler = Handler(glThread.looper)
        val glExecutor = Executors.newSingleThreadExecutor()

        workerJob = scope.launch(Dispatchers.IO) {
            var videoEncoder: MediaCodec? = null
            var audioEncoder: MediaCodec? = null
            var audioRecord: AudioRecord? = null
            var muxer: MediaMuxer? = null
            var encoderSurface: Surface? = null

            var eglDisplay: EGLDisplay = EGL14.EGL_NO_DISPLAY
            var eglContext: EGLContext = EGL14.EGL_NO_CONTEXT
            var eglSurface: EGLSurface = EGL14.EGL_NO_SURFACE
            var stFront: SurfaceTexture? = null
            var stBack: SurfaceTexture? = null
            var glProgram = 0
            var texFrontId = 0
            var texBackId = 0

            val muxerLock = Any()
            var muxerStarted = false
            var videoTrack = -1
            var audioTrack = -1
            var addedTracks = 0
            var expectedTracks = 1

            var reachedLimit = false
            var errorMsg: String? = null
            var elapsedMs = 0L
            val startWallMs = System.currentTimeMillis()
            var pausedAccumMs = 0L
            var pauseStartedMs = 0L

            try {
                val vFormat = MediaFormat.createVideoFormat(
                    MediaFormat.MIMETYPE_VIDEO_AVC,
                    outWidth,
                    outHeight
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
                encoderSurface = videoEncoder.createInputSurface()
                videoEncoder.start()

                muxer = MediaMuxer(outputFile.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)

                // Optional synchronized AAC audio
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
                        expectedTracks = 2
                    } else {
                        runCatching { ar.release() }
                    }
                }

                // Initialize EGL14 + GLES20 + 2 SurfaceTextures on glHandler
                val initLock = Object()
                var glReady = false
                var glError: Throwable? = null
                val frontAvailable = AtomicBoolean(false)
                val backAvailable = AtomicBoolean(false)

                glHandler.post {
                    try {
                        eglDisplay = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
                        val version = IntArray(2)
                        EGL14.eglInitialize(eglDisplay, version, 0, version, 1)

                        val attribList = intArrayOf(
                            EGL14.EGL_RED_SIZE, 8,
                            EGL14.EGL_GREEN_SIZE, 8,
                            EGL14.EGL_BLUE_SIZE, 8,
                            EGL14.EGL_ALPHA_SIZE, 8,
                            EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT,
                            0x3142, 1, // EGL_RECORDABLE_ANDROID
                            EGL14.EGL_NONE
                        )
                        val configs = arrayOfNulls<EGLConfig>(1)
                        val numConfigs = IntArray(1)
                        EGL14.eglChooseConfig(eglDisplay, attribList, 0, configs, 0, 1, numConfigs, 0)
                        val ctxAttribs = intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE)
                        eglContext = EGL14.eglCreateContext(
                            eglDisplay, configs[0], EGL14.EGL_NO_CONTEXT, ctxAttribs, 0
                        )
                        val surfAttribs = intArrayOf(EGL14.EGL_NONE)
                        eglSurface = EGL14.eglCreateWindowSurface(
                            eglDisplay, configs[0], encoderSurface, surfAttribs, 0
                        )
                        EGL14.eglMakeCurrent(eglDisplay, eglSurface, eglSurface, eglContext)

                        glProgram = buildOesProgram()
                        val texIds = IntArray(2)
                        GLES20.glGenTextures(2, texIds, 0)
                        texFrontId = texIds[0]
                        texBackId = texIds[1]
                        configureExternalTexture(texFrontId)
                        configureExternalTexture(texBackId)

                        stFront = SurfaceTexture(texFrontId).apply {
                            setOnFrameAvailableListener({ frontAvailable.set(true) }, glHandler)
                        }
                        stBack = SurfaceTexture(texBackId).apply {
                            setOnFrameAvailableListener({ backAvailable.set(true) }, glHandler)
                        }
                        glReady = true
                    } catch (t: Throwable) {
                        glError = t
                    } finally {
                        synchronized(initLock) { initLock.notifyAll() }
                    }
                }

                synchronized(initLock) {
                    while (!glReady && glError == null) {
                        initLock.wait(3000)
                        if (!glReady && glError == null) break
                    }
                }
                glError?.let { throw it }
                if (!glReady) error("Timed out initializing dual-camera compositor.")

                // Bind CameraX (Concurrent Front+Back if supported; otherwise seamless alternating)
                val mainExecutor = ContextCompat.getMainExecutor(context)
                val providerFuture = ProcessCameraProvider.getInstance(context)
                providerFuture.addListener({
                    try {
                        val provider = providerFuture.get()
                        cameraProvider = provider
                        val concurrentPairs = provider.availableConcurrentCameraInfos
                        val dualPair = concurrentPairs.firstOrNull { pair ->
                            pair.any { it.lensFacing == CameraSelector.LENS_FACING_FRONT } &&
                                pair.any { it.lensFacing == CameraSelector.LENS_FACING_BACK }
                        }

                        if (dualPair != null) {
                            usingConcurrentMode = true
                            val frontInfo = dualPair.first { it.lensFacing == CameraSelector.LENS_FACING_FRONT }
                            val backInfo = dualPair.first { it.lensFacing == CameraSelector.LENS_FACING_BACK }

                            val frontPreview = Preview.Builder().build().also { preview ->
                                preview.setSurfaceProvider(glExecutor) { req ->
                                    val st = stFront ?: return@setSurfaceProvider
                                    st.setDefaultBufferSize(req.resolution.width, req.resolution.height)
                                    val s = Surface(st)
                                    req.provideSurface(s, glExecutor) { s.release() }
                                }
                            }
                            val backPreview = Preview.Builder().build().also { preview ->
                                preview.setSurfaceProvider(glExecutor) { req ->
                                    val st = stBack ?: return@setSurfaceProvider
                                    st.setDefaultBufferSize(req.resolution.width, req.resolution.height)
                                    val s = Surface(st)
                                    req.provideSurface(s, glExecutor) { s.release() }
                                }
                            }

                            provider.unbindAll()
                            val configs = listOf(
                                ConcurrentCamera.SingleCameraConfig(
                                    frontInfo.cameraSelector,
                                    UseCaseGroup.Builder().addUseCase(frontPreview).build(),
                                    lifecycleOwner
                                ),
                                ConcurrentCamera.SingleCameraConfig(
                                    backInfo.cameraSelector,
                                    UseCaseGroup.Builder().addUseCase(backPreview).build(),
                                    lifecycleOwner
                                )
                            )
                            provider.bindToLifecycle(configs)
                        } else {
                            usingConcurrentMode = false
                            bindSequentialLens(
                                provider = provider,
                                lifecycleOwner = lifecycleOwner,
                                useFront = true,
                                stFront = stFront,
                                stBack = stBack,
                                glExecutor = glExecutor
                            )
                            switchJob = scope.launch {
                                val intervalMs = (sequentialSwitchSeconds * 1000L).coerceIn(5000L, 60000L)
                                while (isActive && !stopRequested.get()) {
                                    delay(intervalMs)
                                    if (stopRequested.get()) break
                                    if (!isPaused.get()) {
                                        val nextFront = !activeSequentialFront
                                        activeSequentialFront = nextFront
                                        ContextCompat.getMainExecutor(context).execute {
                                            if (!stopRequested.get()) {
                                                bindSequentialLens(
                                                    provider = provider,
                                                    lifecycleOwner = lifecycleOwner,
                                                    useFront = nextFront,
                                                    stFront = stFront,
                                                    stBack = stBack,
                                                    glExecutor = glExecutor
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    } catch (e: Exception) {
                        errorMsg = e.localizedMessage ?: "Dual camera initialization failed"
                        stopRequested.set(true)
                    }
                }, mainExecutor)

                // Start Audio worker if initialized
                if (audioRecord != null && audioEncoder != null) {
                    val ar = audioRecord
                    val aEnc = audioEncoder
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
                                val inIdx = aEnc.dequeueInputBuffer(10_000)
                                if (inIdx >= 0) {
                                    val buf = aEnc.getInputBuffer(inIdx)
                                    buf?.clear()
                                    buf?.put(pcm, 0, read)
                                    val ptsUs = (samplesWritten * 1_000_000L) / sampleRate
                                    samplesWritten += read / 2
                                    aEnc.queueInputBuffer(inIdx, 0, read, ptsUs, 0)
                                }
                            }
                            var outIdx = aEnc.dequeueOutputBuffer(aInfo, 0)
                            while (outIdx >= 0 || outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                                if (outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                                    synchronized(muxerLock) {
                                        if (audioTrack < 0) {
                                            audioTrack = muxer.addTrack(aEnc.outputFormat)
                                            addedTracks++
                                            if (!muxerStarted && addedTracks >= expectedTracks) {
                                                muxer.start()
                                                muxerStarted = true
                                            }
                                        }
                                    }
                                } else {
                                    val outBuf = aEnc.getOutputBuffer(outIdx)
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
                                    aEnc.releaseOutputBuffer(outIdx, false)
                                }
                                outIdx = aEnc.dequeueOutputBuffer(aInfo, 0)
                            }
                        }
                    }
                }

                // Steady 30fps GL render loop feeding MediaCodec Surface
                val quadVerts = createQuadBuffer()
                val quadTex = createTexBuffer()
                val texMatrix = FloatArray(16)
                val renderRunnable = object : Runnable {
                    override fun run() {
                        if (stopRequested.get()) return
                        if (!isPaused.get()) {
                            runCatching {
                                if (frontAvailable.getAndSet(false)) stFront?.updateTexImage()
                                if (backAvailable.getAndSet(false)) stBack?.updateTexImage()

                                GLES20.glClearColor(0.02f, 0.03f, 0.05f, 1f)
                                GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)

                                if (usingConcurrentMode) {
                                    // Top half: Rear Camera, Bottom half: Front Camera
                                    stBack?.getTransformMatrix(texMatrix)
                                    drawOesViewport(
                                        glProgram, texBackId, texMatrix, quadVerts, quadTex,
                                        0, outHeight / 2 + 1, outWidth, outHeight / 2 - 1
                                    )
                                    stFront?.getTransformMatrix(texMatrix)
                                    drawOesViewport(
                                        glProgram, texFrontId, texMatrix, quadVerts, quadTex,
                                        0, 0, outWidth, outHeight / 2 - 1
                                    )
                                } else {
                                    if (activeSequentialFront) {
                                        stFront?.getTransformMatrix(texMatrix)
                                        drawOesViewport(
                                            glProgram, texFrontId, texMatrix, quadVerts, quadTex,
                                            0, 0, outWidth, outHeight
                                        )
                                    } else {
                                        stBack?.getTransformMatrix(texMatrix)
                                        drawOesViewport(
                                            glProgram, texBackId, texMatrix, quadVerts, quadTex,
                                            0, 0, outWidth, outHeight
                                        )
                                    }
                                }

                                val ptsNs = ((System.currentTimeMillis() - startWallMs - pausedAccumMs)
                                    .coerceAtLeast(0L)) * 1_000_000L
                                EGLExt.eglPresentationTimeANDROID(eglDisplay, eglSurface, ptsNs)
                                EGL14.eglSwapBuffers(eglDisplay, eglSurface)
                            }
                        }
                        if (!stopRequested.get()) {
                            glHandler.postDelayed(this, (1000L / targetFps).coerceAtLeast(25L))
                        }
                    }
                }
                glHandler.post(renderRunnable)

                // Drain VideoEncoder -> MediaMuxer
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
                                if (!muxerStarted && addedTracks >= expectedTracks) {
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
                errorMsg = e.localizedMessage ?: "Dual camera recording interrupted"
            } finally {
                stopRequested.set(true)
                switchJob?.cancel()
                ContextCompat.getMainExecutor(context).execute {
                    runCatching { cameraProvider?.unbindAll() }
                }

                glHandler.post {
                    runCatching { stFront?.release() }
                    runCatching { stBack?.release() }
                    if (glProgram != 0) runCatching { GLES20.glDeleteProgram(glProgram) }
                    if (eglDisplay != EGL14.EGL_NO_DISPLAY) {
                        EGL14.eglMakeCurrent(
                            eglDisplay, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT
                        )
                        if (eglSurface != EGL14.EGL_NO_SURFACE) EGL14.eglDestroySurface(eglDisplay, eglSurface)
                        if (eglContext != EGL14.EGL_NO_CONTEXT) EGL14.eglDestroyContext(eglDisplay, eglContext)
                        EGL14.eglTerminate(eglDisplay)
                    }
                    glThread.quitSafely()
                }
                glExecutor.shutdown()

                runCatching { audioRecord?.stop() }
                runCatching { audioRecord?.release() }
                runCatching { audioEncoder?.stop() }
                runCatching { audioEncoder?.release() }
                runCatching { videoEncoder?.stop() }
                runCatching { videoEncoder?.release() }
                runCatching { encoderSurface?.release() }

                if (muxerStarted) runCatching { muxer?.stop() }
                runCatching { muxer?.release() }

                isRunning.set(false)
                val finalSize = outputFile.takeIf { it.exists() }?.length() ?: 0L
                onFinished(
                    EngineCompletion(
                        file = outputFile,
                        durationMs = elapsedMs,
                        fileSizeBytes = finalSize,
                        width = outWidth,
                        height = outHeight,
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

    private fun bindSequentialLens(
        provider: ProcessCameraProvider,
        lifecycleOwner: LifecycleOwner,
        useFront: Boolean,
        stFront: SurfaceTexture?,
        stBack: SurfaceTexture?,
        glExecutor: java.util.concurrent.Executor
    ) {
        runCatching {
            provider.unbindAll()
            val selector = if (useFront) CameraSelector.DEFAULT_FRONT_CAMERA else CameraSelector.DEFAULT_BACK_CAMERA
            val preview = Preview.Builder().build().also { p ->
                p.setSurfaceProvider(glExecutor) { req ->
                    val st = (if (useFront) stFront else stBack) ?: return@setSurfaceProvider
                    st.setDefaultBufferSize(req.resolution.width, req.resolution.height)
                    val s = Surface(st)
                    req.provideSurface(s, glExecutor) { s.release() }
                }
            }
            provider.bindToLifecycle(lifecycleOwner, selector, preview)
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

    private fun configureExternalTexture(texId: Int) {
        GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, texId)
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
    }

    private fun drawOesViewport(
        program: Int,
        texId: Int,
        texMatrix: FloatArray,
        vertBuf: FloatBuffer,
        texBuf: FloatBuffer,
        x: Int,
        y: Int,
        w: Int,
        h: Int
    ) {
        GLES20.glViewport(x, y, w, h)
        GLES20.glUseProgram(program)

        val posLoc = GLES20.glGetAttribLocation(program, "aPosition")
        val texLoc = GLES20.glGetAttribLocation(program, "aTexCoord")
        val matLoc = GLES20.glGetUniformLocation(program, "uTexMatrix")
        val sampLoc = GLES20.glGetUniformLocation(program, "sTexture")

        vertBuf.position(0)
        GLES20.glEnableVertexAttribArray(posLoc)
        GLES20.glVertexAttribPointer(posLoc, 2, GLES20.GL_FLOAT, false, 0, vertBuf)

        texBuf.position(0)
        GLES20.glEnableVertexAttribArray(texLoc)
        GLES20.glVertexAttribPointer(texLoc, 2, GLES20.GL_FLOAT, false, 0, texBuf)

        GLES20.glUniformMatrix4fv(matLoc, 1, false, texMatrix, 0)
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, texId)
        GLES20.glUniform1i(sampLoc, 0)

        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)

        GLES20.glDisableVertexAttribArray(posLoc)
        GLES20.glDisableVertexAttribArray(texLoc)
    }

    private fun buildOesProgram(): Int {
        val vs = """
            attribute vec4 aPosition;
            attribute vec4 aTexCoord;
            uniform mat4 uTexMatrix;
            varying vec2 vTexCoord;
            void main() {
                gl_Position = aPosition;
                vTexCoord = (uTexMatrix * aTexCoord).xy;
            }
        """.trimIndent()
        val fs = """
            #extension GL_OES_EGL_image_external : require
            precision mediump float;
            varying vec2 vTexCoord;
            uniform samplerExternalOES sTexture;
            void main() {
                gl_FragColor = texture2D(sTexture, vTexCoord);
            }
        """.trimIndent()
        val vShader = compileShader(GLES20.GL_VERTEX_SHADER, vs)
        val fShader = compileShader(GLES20.GL_FRAGMENT_SHADER, fs)
        return GLES20.glCreateProgram().also { prog ->
            GLES20.glAttachShader(prog, vShader)
            GLES20.glAttachShader(prog, fShader)
            GLES20.glLinkProgram(prog)
        }
    }

    private fun compileShader(type: Int, src: String): Int =
        GLES20.glCreateShader(type).also { s ->
            GLES20.glShaderSource(s, src)
            GLES20.glCompileShader(s)
        }

    private fun createQuadBuffer(): FloatBuffer {
        val coords = floatArrayOf(-1f, -1f, 1f, -1f, -1f, 1f, 1f, 1f)
        return ByteBuffer.allocateDirect(coords.size * 4)
            .order(ByteOrder.nativeOrder())
            .asFloatBuffer()
            .apply { put(coords); position(0) }
    }

    private fun createTexBuffer(): FloatBuffer {
        val coords = floatArrayOf(0f, 0f, 1f, 0f, 0f, 1f, 1f, 1f)
        return ByteBuffer.allocateDirect(coords.size * 4)
            .order(ByteOrder.nativeOrder())
            .asFloatBuffer()
            .apply { put(coords); position(0) }
    }
}
