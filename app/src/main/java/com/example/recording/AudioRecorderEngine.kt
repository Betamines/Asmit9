package com.example.recording

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMuxer
import android.media.MediaRecorder
import com.example.data.StorageManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.File
import java.nio.ByteBuffer
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.sqrt

data class EngineCompletion(
    val file: File,
    val durationMs: Long,
    val fileSizeBytes: Long,
    val width: Int,
    val height: Int,
    val videoCodec: String,
    val audioCodec: String,
    val bitrateBps: Int,
    val reachedSegmentLimit: Boolean,
    val interrupted: Boolean,
    val error: String? = null
)

/**
 * Hardware-friendly AAC-LC microphone recorder using AudioRecord + MediaCodec + MediaMuxer.
 * Guarantees clean .m4a moov atom finalization on stop, pause, or segment limit.
 */
class AudioRecorderEngine(
    private val scope: CoroutineScope,
    private val onProgress: (elapsedMs: Long, bytes: Long, audioLevel: Float) -> Unit,
    private val onFinished: (EngineCompletion) -> Unit
) {
    private val isRunning = AtomicBoolean(false)
    private val isPaused = AtomicBoolean(false)
    private val stopRequested = AtomicBoolean(false)
    private var workerJob: Job? = null

    private var activeFile: File? = null
    private var segmentLimitBytes: Long = 1024L * 1024L * 1024L

    @SuppressLint("MissingPermission")
    fun start(outputFile: File, maxBytes: Long) {
        if (!isRunning.compareAndSet(false, true)) return
        activeFile = outputFile
        segmentLimitBytes = maxBytes
        isPaused.set(false)
        stopRequested.set(false)

        workerJob = scope.launch(Dispatchers.IO) {
            var audioRecord: AudioRecord? = null
            var codec: MediaCodec? = null
            var muxer: MediaMuxer? = null
            var muxerStarted = false
            var trackIndex = -1
            var reachedLimit = false
            var errorMsg: String? = null
            var totalRecordedUs = 0L
            var totalSamples = 0L

            val sampleRate = 44100
            val channelCount = 1
            val bitrate = 96_000
            val minBuf = AudioRecord.getMinBufferSize(
                sampleRate,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT
            ).coerceAtLeast(4096)
            val bufferSize = minBuf * 2
            val safeLimit = (maxBytes - StorageManager.SEGMENT_SAFETY_MARGIN_BYTES)
                .coerceAtLeast(1024L * 1024L)

            try {
                audioRecord = AudioRecord(
                    MediaRecorder.AudioSource.MIC,
                    sampleRate,
                    AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT,
                    bufferSize
                )
                if (audioRecord.state != AudioRecord.STATE_INITIALIZED) {
                    error("Microphone hardware failed to initialize.")
                }

                val format = MediaFormat.createAudioFormat(
                    MediaFormat.MIMETYPE_AUDIO_AAC,
                    sampleRate,
                    channelCount
                ).apply {
                    setInteger(
                        MediaFormat.KEY_AAC_PROFILE,
                        MediaCodecInfo.CodecProfileLevel.AACObjectLC
                    )
                    setInteger(MediaFormat.KEY_BIT_RATE, bitrate)
                    setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, bufferSize)
                }

                codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC)
                codec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
                codec.start()

                muxer = MediaMuxer(outputFile.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
                audioRecord.startRecording()

                val pcmBuffer = ByteArray(4096)
                val bufferInfo = MediaCodec.BufferInfo()
                var lastReportMs = 0L

                while (isActive && !stopRequested.get()) {
                    if (isPaused.get()) {
                        Thread.sleep(40)
                        onProgress(totalRecordedUs / 1000L, outputFile.length(), 0f)
                        continue
                    }

                    val read = audioRecord.read(pcmBuffer, 0, pcmBuffer.size)
                    if (read > 0) {
                        val level = computeRmsLevel(pcmBuffer, read)
                        val inputIndex = codec.dequeueInputBuffer(10_000)
                        if (inputIndex >= 0) {
                            val inputBuf = codec.getInputBuffer(inputIndex)
                            inputBuf?.clear()
                            inputBuf?.put(pcmBuffer, 0, read)
                            val ptsUs = (totalSamples * 1_000_000L) / sampleRate
                            totalSamples += read / 2
                            totalRecordedUs = ptsUs
                            codec.queueInputBuffer(inputIndex, 0, read, ptsUs, 0)
                        }

                        var outIndex = codec.dequeueOutputBuffer(bufferInfo, 0)
                        while (outIndex >= 0 || outIndex == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                            if (outIndex == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                                if (!muxerStarted) {
                                    trackIndex = muxer.addTrack(codec.outputFormat)
                                    muxer.start()
                                    muxerStarted = true
                                }
                            } else {
                                val outBuf: ByteBuffer? = codec.getOutputBuffer(outIndex)
                                if (outBuf != null && muxerStarted &&
                                    (bufferInfo.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0 &&
                                    bufferInfo.size > 0
                                ) {
                                    outBuf.position(bufferInfo.offset)
                                    outBuf.limit(bufferInfo.offset + bufferInfo.size)
                                    muxer.writeSampleData(trackIndex, outBuf, bufferInfo)
                                }
                                codec.releaseOutputBuffer(outIndex, false)
                            }
                            outIndex = codec.dequeueOutputBuffer(bufferInfo, 0)
                        }

                        val nowMs = System.currentTimeMillis()
                        if (nowMs - lastReportMs >= 160L) {
                            lastReportMs = nowMs
                            val currentSize = outputFile.length()
                            onProgress(totalRecordedUs / 1000L, currentSize, level)
                            if (currentSize >= safeLimit) {
                                reachedLimit = true
                                stopRequested.set(true)
                            }
                        }
                    }
                }

                // Signal EOS to flush final AAC frames cleanly
                val eosIndex = codec.dequeueInputBuffer(20_000)
                if (eosIndex >= 0) {
                    val ptsUs = (totalSamples * 1_000_000L) / sampleRate
                    codec.queueInputBuffer(
                        eosIndex, 0, 0, ptsUs, MediaCodec.BUFFER_FLAG_END_OF_STREAM
                    )
                }
                var done = false
                var drainLoops = 0
                while (!done && drainLoops < 30) {
                    drainLoops++
                    val outIndex = codec.dequeueOutputBuffer(bufferInfo, 10_000)
                    if (outIndex == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED && !muxerStarted) {
                        trackIndex = muxer.addTrack(codec.outputFormat)
                        muxer.start()
                        muxerStarted = true
                    } else if (outIndex >= 0) {
                        val outBuf = codec.getOutputBuffer(outIndex)
                        if (outBuf != null && muxerStarted &&
                            (bufferInfo.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0 &&
                            bufferInfo.size > 0
                        ) {
                            outBuf.position(bufferInfo.offset)
                            outBuf.limit(bufferInfo.offset + bufferInfo.size)
                            muxer.writeSampleData(trackIndex, outBuf, bufferInfo)
                        }
                        codec.releaseOutputBuffer(outIndex, false)
                        if ((bufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                            done = true
                        }
                    }
                }
            } catch (_: CancellationException) {
                // Graceful cancellation
            } catch (e: Exception) {
                errorMsg = e.localizedMessage ?: "Audio recording interrupted"
            } finally {
                runCatching { audioRecord?.stop() }
                runCatching { audioRecord?.release() }
                runCatching { codec?.stop() }
                runCatching { codec?.release() }
                if (muxerStarted) {
                    runCatching { muxer?.stop() }
                }
                runCatching { muxer?.release() }
                isRunning.set(false)

                val finalSize = outputFile.takeIf { it.exists() }?.length() ?: 0L
                onFinished(
                    EngineCompletion(
                        file = outputFile,
                        durationMs = totalRecordedUs / 1000L,
                        fileSizeBytes = finalSize,
                        width = 0,
                        height = 0,
                        videoCodec = "None",
                        audioCodec = "AAC",
                        bitrateBps = bitrate,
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

    private fun computeRmsLevel(pcm: ByteArray, length: Int): Float {
        var sum = 0.0
        var count = 0
        var i = 0
        while (i + 1 < length) {
            val sample = ((pcm[i + 1].toInt() shl 8) or (pcm[i].toInt() and 0xFF)).toShort()
            val normalized = sample / 32768.0
            sum += normalized * normalized
            count++
            i += 2
        }
        if (count == 0) return 0f
        return (sqrt(sum / count) * 3.2).toFloat().coerceIn(0f, 1f)
    }
}
