package com.example.data

import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext
import java.io.File

class AsmitRepository(
    private val dao: AsmitDao,
    val storageManager: StorageManager
) {
    val recordings: Flow<List<RecordingEntity>> = dao.observeAllRecordings()
    val securityEvents: Flow<List<SecurityEventEntity>> = dao.observeSecurityEvents()
    val totalVaultBytes: Flow<Long> = dao.observeTotalVaultBytes()

    suspend fun getRecordingById(id: Long): RecordingEntity? = dao.getRecordingById(id)

    suspend fun insertRecording(recording: RecordingEntity): Long = dao.insertRecording(recording)

    suspend fun updateRecording(recording: RecordingEntity) = dao.updateRecording(recording)

    suspend fun renameRecording(id: Long, newTitle: String) {
        val clean = newTitle.trim().take(80)
        if (clean.isNotEmpty()) {
            dao.renameRecording(id, clean)
            logEvent(
                eventType = "RECORDING_RENAMED",
                title = "Recording renamed",
                details = "Updated title to \"$clean\"",
                severity = EventSeverity.INFO,
                relatedRecordingId = id
            )
        }
    }

    suspend fun deleteRecording(recording: RecordingEntity): Boolean = withContext(Dispatchers.IO) {
        if (storageManager.isConfinedRecordingPath(recording.filePath)) {
            val file = File(recording.filePath)
            if (file.exists()) {
                file.delete()
            }
        }
        dao.deleteRecording(recording)
        logEvent(
            eventType = "RECORDING_DELETED",
            title = "Recording removed",
            details = "Manually deleted \"${recording.title}\" (${StorageManager.formatBytes(recording.fileSizeBytes)})",
            severity = EventSeverity.WARNING
        )
        true
    }

    suspend fun exportRecording(recording: RecordingEntity): Result<Uri> {
        val result = storageManager.exportToMediaStore(recording)
        if (result.isSuccess) {
            logEvent(
                eventType = "RECORDING_EXPORTED",
                title = "Recording exported",
                details = "Saved copy of \"${recording.title}\" to device media library",
                severity = EventSeverity.SUCCESS,
                relatedRecordingId = recording.id
            )
        }
        return result
    }

    suspend fun logEvent(
        eventType: String,
        title: String,
        details: String,
        severity: EventSeverity = EventSeverity.INFO,
        relatedRecordingId: Long? = null
    ) {
        dao.insertSecurityEvent(
            SecurityEventEntity(
                eventType = eventType,
                title = title,
                details = details,
                severity = severity.name,
                timestamp = System.currentTimeMillis(),
                relatedRecordingId = relatedRecordingId
            )
        )
    }

    suspend fun clearSecurityEvents() = dao.clearSecurityEvents()

    /**
     * Recovers any non-empty orphaned segments left behind by a sudden OS kill on Vivo Funtouch OS
     * without ever deleting existing recordings.
     */
    suspend fun recoverOrphanedSegments() = withContext(Dispatchers.IO) {
        val dir = storageManager.recordingsDir
        val files = dir.listFiles() ?: return@withContext
        for (file in files) {
            if (!file.isFile) continue
            val ext = file.extension.lowercase()
            if (ext != "mp4" && ext != "m4a") continue
            if (file.length() < 4096L) continue // ignore incomplete zero-length temp header
            val existing = dao.getRecordingByPath(file.absolutePath)
            if (existing == null) {
                val category = when {
                    file.name.startsWith("ASMIT_CAMF") -> RecordingCategory.CAMERA_FRONT
                    file.name.startsWith("ASMIT_CAMR") -> RecordingCategory.CAMERA_REAR
                    file.name.startsWith("ASMIT_CAMD") -> RecordingCategory.CAMERA_DUAL
                    file.name.startsWith("ASMIT_SCR") -> RecordingCategory.SCREEN
                    file.name.startsWith("ASMIT_AUD") || ext == "m4a" -> RecordingCategory.AUDIO
                    else -> RecordingCategory.CAMERA_REAR
                }
                val duration = storageManager.probeDurationMs(file)
                val now = file.lastModified().takeIf { it > 0L } ?: System.currentTimeMillis()
                val recId = dao.insertRecording(
                    RecordingEntity(
                        title = file.nameWithoutExtension,
                        category = category.name,
                        filePath = file.absolutePath,
                        fileSizeBytes = file.length(),
                        durationMs = duration,
                        width = if (category == RecordingCategory.AUDIO) 0 else 854,
                        height = if (category == RecordingCategory.AUDIO) 0 else 480,
                        videoCodec = if (category == RecordingCategory.AUDIO) "None" else "H.264",
                        audioCodec = "AAC",
                        bitrateBps = if (category == RecordingCategory.AUDIO) 96_000 else 1_500_000,
                        segmentIndex = 1,
                        sessionId = "recovered",
                        startedAt = now - duration,
                        endedAt = now,
                        status = RecordingStatus.INTERRUPTED.name,
                        notes = "Recovered safely after app/service interruption"
                    )
                )
                logEvent(
                    eventType = "SEGMENT_RECOVERED",
                    title = "Interrupted segment recovered",
                    details = "Preserved ${file.name} (${StorageManager.formatBytes(file.length())})",
                    severity = EventSeverity.WARNING,
                    relatedRecordingId = recId
                )
            }
        }
    }
}
