package com.example.media

import android.content.Context
import android.graphics.Bitmap
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.media.MediaMuxer
import android.util.LruCache
import com.example.data.RecordingEntity
import com.example.data.RecordingStatus
import com.example.data.StorageManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.nio.ByteBuffer

data class MediaInfo(
    val durationMs: Long,
    val width: Int,
    val height: Int,
    val hasAudio: Boolean,
    val hasVideo: Boolean
)

/**
 * Lossless MediaExtractor + MediaMuxer editor for trimming & splitting ASMIT recordings.
 * Never modifies or deletes original recordings — always writes new files manually on save.
 */
class MediaEditor(
    private val context: Context,
    private val storageManager: StorageManager
) {
    private val thumbnailCache = LruCache<String, Bitmap>(48)

    suspend fun getThumbnail(filePath: String, frameTimeUs: Long = 1_000_000L): Bitmap? =
        withContext(Dispatchers.IO) {
            if (!storageManager.isConfinedRecordingPath(filePath)) return@withContext null
            val cacheKey = "$filePath:$frameTimeUs"
            thumbnailCache.get(cacheKey)?.let { return@withContext it }
            val file = File(filePath)
            if (!file.exists() || file.length() == 0L) return@withContext null

            val retriever = MediaMetadataRetriever()
            try {
                retriever.setDataSource(file.absolutePath)
                val frame = retriever.getFrameAtTime(
                    frameTimeUs,
                    MediaMetadataRetriever.OPTION_CLOSEST_SYNC
                ) ?: retriever.getFrameAtTime(0L)
                if (frame != null) {
                    val scaled = scaleDown(frame, 360)
                    thumbnailCache.put(cacheKey, scaled)
                    scaled
                } else null
            } catch (_: Exception) {
                null
            } finally {
                runCatching { retriever.release() }
            }
        }

    suspend fun probeMediaInfo(filePath: String): MediaInfo = withContext(Dispatchers.IO) {
        val file = File(filePath)
        if (!file.exists() || !storageManager.isConfinedRecordingPath(filePath)) {
            return@withContext MediaInfo(0L, 0, 0, false, false)
        }
        val retriever = MediaMetadataRetriever()
        try {
            retriever.setDataSource(file.absolutePath)
            val duration = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                ?.toLongOrNull() ?: 0L
            val width = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)
                ?.toIntOrNull() ?: 0
            val height = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)
                ?.toIntOrNull() ?: 0
            val hasAudio = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_AUDIO) == "yes"
            val hasVideo = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_VIDEO) == "yes"
            MediaInfo(duration, width, height, hasAudio, hasVideo)
        } catch (_: Exception) {
            MediaInfo(0L, 0, 0, false, false)
        } finally {
            runCatching { retriever.release() }
        }
    }

    /**
     * Losslessly trims a recording from [startMs] to [endMs] into a new vault file.
     * Original recording remains untouched.
     */
    suspend fun trimRecording(
        original: RecordingEntity,
        startMs: Long,
        endMs: Long,
        customTitle: String? = null
    ): Result<RecordingEntity> = withContext(Dispatchers.IO) {
        runCatching {
            require(endMs > startMs + 300L) { "Select a range of at least 0.3 seconds." }
            val src = File(original.filePath)
            require(storageManager.isConfinedRecordingPath(src.path) && src.exists()) {
                "Source recording file not found."
            }
            val dest = storageManager.createEditedFile(original, "TRIM")
            remuxRange(src, dest, startMs * 1000L, endMs * 1000L)

            val actualDuration = storageManager.probeDurationMs(dest).takeIf { it > 0L }
                ?: (endMs - startMs)
            val now = System.currentTimeMillis()
            val title = customTitle?.trim()?.take(80).takeUnless { it.isNullOrEmpty() }
                ?: "${original.title} (Trimmed)"

            RecordingEntity(
                title = title,
                category = original.category,
                filePath = dest.absolutePath,
                fileSizeBytes = dest.length(),
                durationMs = actualDuration,
                width = original.width,
                height = original.height,
                videoCodec = original.videoCodec,
                audioCodec = original.audioCodec,
                bitrateBps = original.bitrateBps,
                segmentIndex = 1,
                sessionId = "edit_${now % 100000}",
                startedAt = now,
                endedAt = now,
                status = RecordingStatus.EDITED.name,
                isEdited = true,
                originalRecordingId = original.id,
                notes = "Trimmed ${StorageManager.formatDuration(startMs)} - ${StorageManager.formatDuration(endMs)}"
            )
        }
    }

    /**
     * Losslessly splits a recording at one or more sorted split points (in milliseconds)
     * into multiple new vault files. Original remains untouched.
     */
    suspend fun splitRecording(
        original: RecordingEntity,
        splitPointsMs: List<Long>,
        totalDurationMs: Long
    ): Result<List<RecordingEntity>> = withContext(Dispatchers.IO) {
        runCatching {
            val src = File(original.filePath)
            require(storageManager.isConfinedRecordingPath(src.path) && src.exists()) {
                "Source recording file not found."
            }
            val cleanPoints = splitPointsMs
                .filter { it in 500L..(totalDurationMs - 500L) }
                .distinct()
                .sorted()
            require(cleanPoints.isNotEmpty()) {
                "Place at least one split marker inside the recording."
            }

            val boundaries = listOf(0L) + cleanPoints + listOf(totalDurationMs)
            val outputs = mutableListOf<RecordingEntity>()
            val now = System.currentTimeMillis()

            for (i in 0 until boundaries.lastIndex) {
                val segStart = boundaries[i]
                val segEnd = boundaries[i + 1]
                if (segEnd - segStart < 300L) continue
                val dest = storageManager.createEditedFile(original, "P${i + 1}")
                remuxRange(src, dest, segStart * 1000L, segEnd * 1000L)
                val actualDur = storageManager.probeDurationMs(dest).takeIf { it > 0L }
                    ?: (segEnd - segStart)
                outputs.add(
                    RecordingEntity(
                        title = "${original.title} - Part ${i + 1}",
                        category = original.category,
                        filePath = dest.absolutePath,
                        fileSizeBytes = dest.length(),
                        durationMs = actualDur,
                        width = original.width,
                        height = original.height,
                        videoCodec = original.videoCodec,
                        audioCodec = original.audioCodec,
                        bitrateBps = original.bitrateBps,
                        segmentIndex = i + 1,
                        sessionId = "split_${now % 100000}",
                        startedAt = now + i,
                        endedAt = now + i,
                        status = RecordingStatus.EDITED.name,
                        isEdited = true,
                        originalRecordingId = original.id,
                        notes = "Split part ${i + 1} (${StorageManager.formatDuration(segStart)} - ${StorageManager.formatDuration(segEnd)})"
                    )
                )
            }
            outputs
        }
    }

    private fun remuxRange(src: File, dest: File, startUs: Long, endUs: Long) {
        val extractor = MediaExtractor()
        var muxer: MediaMuxer? = null
        try {
            extractor.setDataSource(src.absolutePath)
            muxer = MediaMuxer(dest.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)

            val trackMap = HashMap<Int, Int>()
            var maxBufferSize = 256 * 1024

            for (i in 0 until extractor.trackCount) {
                val format = extractor.getTrackFormat(i)
                val mime = format.getString(MediaFormat.KEY_MIME) ?: continue
                if (mime.startsWith("video/") || mime.startsWith("audio/")) {
                    extractor.selectTrack(i)
                    val dstIndex = muxer.addTrack(format)
                    trackMap[i] = dstIndex
                    if (format.containsKey(MediaFormat.KEY_MAX_INPUT_SIZE)) {
                        maxBufferSize = maxOf(
                            maxBufferSize,
                            format.getInteger(MediaFormat.KEY_MAX_INPUT_SIZE)
                        )
                    }
                }
            }

            require(trackMap.isNotEmpty()) { "No playable audio or video tracks found." }

            // Preserve rotation metadata when present
            runCatching {
                val retriever = MediaMetadataRetriever()
                retriever.setDataSource(src.absolutePath)
                val rot = retriever.extractMetadata(
                    MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION
                )?.toIntOrNull()
                if (rot != null && rot != 0) muxer.setOrientationHint(rot)
                retriever.release()
            }

            muxer.start()
            val buffer = ByteBuffer.allocate(maxBufferSize)
            val info = MediaCodec.BufferInfo()

            if (startUs > 0L) {
                extractor.seekTo(startUs, MediaExtractor.SEEK_TO_CLOSEST_SYNC)
            }
            val basePts = extractor.sampleTime.coerceAtLeast(0L)

            while (true) {
                val trackIndex = extractor.sampleTrackIndex
                if (trackIndex < 0) break
                val sampleTime = extractor.sampleTime
                if (sampleTime > endUs) break

                val dstTrack = trackMap[trackIndex]
                if (dstTrack != null) {
                    val sampleSize = extractor.readSampleData(buffer, 0)
                    if (sampleSize < 0) break
                    info.offset = 0
                    info.size = sampleSize
                    info.presentationTimeUs = (sampleTime - basePts).coerceAtLeast(0L)
                    info.flags = extractor.sampleFlags
                    muxer.writeSampleData(dstTrack, buffer, info)
                }
                extractor.advance()
            }
            muxer.stop()
        } catch (e: Exception) {
            if (dest.exists()) dest.delete()
            throw e
        } finally {
            runCatching { extractor.release() }
            runCatching { muxer?.release() }
        }
    }

    private fun scaleDown(bitmap: Bitmap, maxDim: Int): Bitmap {
        val w = bitmap.width
        val h = bitmap.height
        if (maxOf(w, h) <= maxDim) return bitmap
        val ratio = maxDim.toFloat() / maxOf(w, h).toFloat()
        return Bitmap.createScaledBitmap(
            bitmap,
            (w * ratio).toInt().coerceAtLeast(1),
            (h * ratio).toInt().coerceAtLeast(1),
            true
        )
    }
}
