package com.example.data

import androidx.room.Entity
import androidx.room.PrimaryKey

enum class RecordingCategory {
    CAMERA_FRONT,
    CAMERA_REAR,
    CAMERA_DUAL,
    SCREEN,
    AUDIO;

    val libraryTab: LibraryTab
        get() = when (this) {
            CAMERA_FRONT, CAMERA_REAR, CAMERA_DUAL -> LibraryTab.CAMERA
            SCREEN -> LibraryTab.SCREEN
            AUDIO -> LibraryTab.AUDIO
        }

    val displayName: String
        get() = when (this) {
            CAMERA_FRONT -> "Front Camera"
            CAMERA_REAR -> "Rear Camera"
            CAMERA_DUAL -> "Front + Back Camera"
            SCREEN -> "Screen"
            AUDIO -> "Audio"
        }
}

enum class LibraryTab(val label: String) {
    CAMERA("Camera"),
    SCREEN("Screen"),
    AUDIO("Audio")
}

enum class RecordingStatus {
    COMPLETED,
    SEGMENT_LIMIT_REACHED,
    INTERRUPTED,
    EDITED
}

@Entity(tableName = "recordings")
data class RecordingEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val title: String,
    val category: String,
    val filePath: String,
    val fileSizeBytes: Long,
    val durationMs: Long,
    val width: Int,
    val height: Int,
    val videoCodec: String,
    val audioCodec: String,
    val bitrateBps: Int,
    val segmentIndex: Int,
    val sessionId: String,
    val startedAt: Long,
    val endedAt: Long,
    val status: String,
    val isEdited: Boolean = false,
    val originalRecordingId: Long? = null,
    val notes: String = ""
) {
    val categoryEnum: RecordingCategory
        get() = runCatching { RecordingCategory.valueOf(category) }
            .getOrDefault(RecordingCategory.CAMERA_REAR)

    val statusEnum: RecordingStatus
        get() = runCatching { RecordingStatus.valueOf(status) }
            .getOrDefault(RecordingStatus.COMPLETED)

    val isAudioOnly: Boolean
        get() = categoryEnum == RecordingCategory.AUDIO
}

enum class EventSeverity {
    INFO,
    SUCCESS,
    WARNING,
    ALERT
}

@Entity(tableName = "security_events")
data class SecurityEventEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val eventType: String,
    val title: String,
    val details: String,
    val severity: String = EventSeverity.INFO.name,
    val timestamp: Long = System.currentTimeMillis(),
    val relatedRecordingId: Long? = null
) {
    val severityEnum: EventSeverity
        get() = runCatching { EventSeverity.valueOf(severity) }
            .getOrDefault(EventSeverity.INFO)
}
