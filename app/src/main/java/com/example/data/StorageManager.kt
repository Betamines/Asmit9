package com.example.data

import android.content.ContentValues
import android.content.Context
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.StatFs
import android.provider.MediaStore
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class StorageStats(
    val totalDeviceBytes: Long = 0L,
    val availableDeviceBytes: Long = 0L,
    val vaultBytes: Long = 0L,
    val cameraBytes: Long = 0L,
    val screenBytes: Long = 0L,
    val audioBytes: Long = 0L,
    val recordingCount: Int = 0
) {
    val deviceUsedFraction: Float
        get() = if (totalDeviceBytes <= 0L) 0f
        else ((totalDeviceBytes - availableDeviceBytes).toFloat() / totalDeviceBytes.toFloat())
            .coerceIn(0f, 1f)

    val vaultShareFraction: Float
        get() = if (totalDeviceBytes <= 0L) 0f
        else (vaultBytes.toFloat() / totalDeviceBytes.toFloat()).coerceIn(0f, 1f)
}

class StorageManager(private val context: Context) {

    val recordingsDir: File
        get() = File(context.filesDir, "recordings").apply { if (!exists()) mkdirs() }

    val exportsDir: File
        get() = File(context.filesDir, "exports").apply { if (!exists()) mkdirs() }

    fun createSegmentFile(
        category: RecordingCategory,
        segmentIndex: Int,
        sessionShortId: String
    ): File {
        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        val prefix = when (category) {
            RecordingCategory.CAMERA_FRONT -> "ASMIT_CAMF"
            RecordingCategory.CAMERA_REAR -> "ASMIT_CAMR"
            RecordingCategory.CAMERA_DUAL -> "ASMIT_CAMD"
            RecordingCategory.SCREEN -> "ASMIT_SCR"
            RecordingCategory.AUDIO -> "ASMIT_AUD"
        }
        val ext = if (category == RecordingCategory.AUDIO) "m4a" else "mp4"
        return File(recordingsDir, "${prefix}_${stamp}_${sessionShortId}_S${segmentIndex}.$ext")
    }

    fun createEditedFile(original: RecordingEntity, suffix: String): File {
        val safeBase = original.title
            .replace(Regex("[^A-Za-z0-9._-]"), "_")
            .take(36)
            .ifBlank { "ASMIT_EDIT" }
        val stamp = SimpleDateFormat("HHmmss", Locale.US).format(Date())
        val ext = if (original.isAudioOnly) "m4a" else "mp4"
        return File(recordingsDir, "${safeBase}_${suffix}_${stamp}.$ext")
    }

    fun computeDeviceStorageStats(recordings: List<RecordingEntity>): StorageStats {
        val stat = runCatching { StatFs(context.filesDir.absolutePath) }.getOrNull()
        val total = stat?.totalBytes ?: 0L
        val available = stat?.availableBytes ?: 0L
        var cam = 0L
        var scr = 0L
        var aud = 0L
        recordings.forEach { rec ->
            when (rec.categoryEnum.libraryTab) {
                LibraryTab.CAMERA -> cam += rec.fileSizeBytes
                LibraryTab.SCREEN -> scr += rec.fileSizeBytes
                LibraryTab.AUDIO -> aud += rec.fileSizeBytes
            }
        }
        return StorageStats(
            totalDeviceBytes = total,
            availableDeviceBytes = available,
            vaultBytes = cam + scr + aud,
            cameraBytes = cam,
            screenBytes = scr,
            audioBytes = aud,
            recordingCount = recordings.size
        )
    }

    fun hasMinimumFreeSpace(minRequiredBytes: Long = MIN_SAFE_FREE_BYTES): Boolean {
        val stat = runCatching { StatFs(context.filesDir.absolutePath) }.getOrNull() ?: return true
        return stat.availableBytes >= minRequiredBytes
    }

    fun getSafeFreeBytes(): Long {
        return runCatching { StatFs(context.filesDir.absolutePath).availableBytes }.getOrDefault(0L)
    }

    /**
     * Checks whether a file path is strictly inside ASMIT's private recordings directory.
     */
    fun isConfinedRecordingPath(filePath: String): Boolean {
        return try {
            val base = recordingsDir.canonicalPath + File.separator
            File(filePath).canonicalPath.startsWith(base)
        } catch (_: Exception) {
            false
        }
    }

    /**
     * Exports a selected private recording to MediaStore (Movies/ASMIT or Music/ASMIT).
     * Requires zero storage permissions on Android 10+ (scoped MediaStore).
     * Original recording remains untouched inside ASMIT's private vault.
     */
    suspend fun exportToMediaStore(recording: RecordingEntity): Result<Uri> =
        withContext(Dispatchers.IO) {
            runCatching {
                val srcFile = File(recording.filePath)
                require(isConfinedRecordingPath(srcFile.path) && srcFile.exists()) {
                    "Recording file is unavailable in vault."
                }
                val isAudio = recording.isAudioOnly
                val mime = if (isAudio) "audio/mp4" else "video/mp4"
                val ext = if (isAudio) "m4a" else "mp4"
                val cleanTitle = recording.title
                    .replace(Regex("[^A-Za-z0-9 _-]"), "_")
                    .trim()
                    .ifBlank { "ASMIT_Recording" }
                val fileName = "$cleanTitle.$ext"

                val collection = if (isAudio) {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                        MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
                    } else MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
                } else {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                        MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
                    } else MediaStore.Video.Media.EXTERNAL_CONTENT_URI
                }

                val values = ContentValues().apply {
                    put(MediaStore.MediaColumns.DISPLAY_NAME, fileName)
                    put(MediaStore.MediaColumns.MIME_TYPE, mime)
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                        val relPath = if (isAudio) {
                            "${Environment.DIRECTORY_MUSIC}/ASMIT"
                        } else {
                            "${Environment.DIRECTORY_MOVIES}/ASMIT"
                        }
                        put(MediaStore.MediaColumns.RELATIVE_PATH, relPath)
                        put(MediaStore.MediaColumns.IS_PENDING, 1)
                    }
                }

                val resolver = context.contentResolver
                val destUri = resolver.insert(collection, values)
                    ?: error("Could not create MediaStore entry.")

                try {
                    resolver.openOutputStream(destUri)?.use { out ->
                        FileInputStream(srcFile).use { input ->
                            input.copyTo(out, bufferSize = 64 * 1024)
                        }
                    } ?: error("Could not open export stream.")

                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                        values.clear()
                        values.put(MediaStore.MediaColumns.IS_PENDING, 0)
                        resolver.update(destUri, values, null, null)
                    }
                    destUri
                } catch (e: Exception) {
                    resolver.delete(destUri, null, null)
                    throw e
                }
            }
        }

    fun getShareUri(recording: RecordingEntity): Uri? {
        val file = File(recording.filePath)
        if (!isConfinedRecordingPath(file.path) || !file.exists()) return null
        return runCatching {
            FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        }.getOrNull()
    }

    fun probeDurationMs(file: File): Long {
        if (!file.exists() || file.length() == 0L) return 0L
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(file.absolutePath)
            retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                ?.toLongOrNull() ?: 0L
        } catch (_: Exception) {
            0L
        } finally {
            runCatching { retriever.release() }
        }
    }

    companion object {
        const val MIN_SAFE_FREE_BYTES = 150L * 1024L * 1024L // 150 MB floor to avoid corruption
        const val SEGMENT_SAFETY_MARGIN_BYTES = 6L * 1024L * 1024L // stop 6 MB before limit for moov flush

        fun formatBytes(bytes: Long): String {
            if (bytes <= 0L) return "0 B"
            val units = arrayOf("B", "KB", "MB", "GB", "TB")
            var value = bytes.toDouble()
            var index = 0
            while (value >= 1024.0 && index < units.lastIndex) {
                value /= 1024.0
                index++
            }
            return if (index >= 2) {
                String.format(Locale.US, "%.2f %s", value, units[index])
            } else {
                String.format(Locale.US, "%.0f %s", value, units[index])
            }
        }

        fun formatDuration(ms: Long): String {
            val totalSeconds = (ms.coerceAtLeast(0L) / 1000L)
            val hours = totalSeconds / 3600
            val minutes = (totalSeconds % 3600) / 60
            val seconds = totalSeconds % 60
            return if (hours > 0) {
                String.format(Locale.US, "%d:%02d:%02d", hours, minutes, seconds)
            } else {
                String.format(Locale.US, "%02d:%02d", minutes, seconds)
            }
        }
    }
}
