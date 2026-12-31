package com.example.recording

import com.example.data.RecordingCategory

enum class RecordingPhase {
    IDLE,
    PREPARING,
    RECORDING,
    PAUSED,
    STOPPING,
    ERROR
}

data class RecordingState(
    val phase: RecordingPhase = RecordingPhase.IDLE,
    val category: RecordingCategory? = null,
    val activeModulesLabel: String = "",
    val sessionId: String = "",
    val segmentIndex: Int = 1,
    val elapsedMs: Long = 0L,
    val recordedBytes: Long = 0L,
    val segmentLimitBytes: Long = 1024L * 1024L * 1024L,
    val audioLevel: Float = 0f,
    val thermalNotice: String? = null,
    val statusMessage: String = "Ready",
    val errorMessage: String? = null,
    val activeFilePath: String? = null,
    val withAudio: Boolean = true,
    val isMultiModuleSession: Boolean = false
) {
    val isActive: Boolean
        get() = phase == RecordingPhase.RECORDING ||
            phase == RecordingPhase.PAUSED ||
            phase == RecordingPhase.PREPARING ||
            phase == RecordingPhase.STOPPING

    val segmentFraction: Float
        get() = if (segmentLimitBytes <= 0L) 0f
        else (recordedBytes.toFloat() / segmentLimitBytes.toFloat()).coerceIn(0f, 1f)
}

data class SegmentLimitOption(
    val label: String,
    val megabytes: Int,
    val hint: String
) {
    companion object {
        val ALL = listOf(
            SegmentLimitOption("250 MB", 250, "~20 min @ 480p"),
            SegmentLimitOption("500 MB", 500, "~40 min @ 480p"),
            SegmentLimitOption("1 GB", 1024, "Default · ~85 min"),
            SegmentLimitOption("2 GB", 2048, "Extended · ~170 min")
        )
    }
}

object RecordingController {
    val state = kotlinx.coroutines.flow.MutableStateFlow(RecordingState())

    fun resetToIdle(message: String = "Ready") {
        state.value = RecordingState(statusMessage = message)
    }

    fun update(transform: (RecordingState) -> RecordingState) {
        state.value = transform(state.value)
    }
}
