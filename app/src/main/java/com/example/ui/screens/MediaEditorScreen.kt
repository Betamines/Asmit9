package com.example.ui.screens

import android.net.Uri
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.FileUpload
import androidx.compose.material.icons.outlined.GraphicEq
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.CallSplit
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentCut
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Save
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.RangeSlider
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import com.example.data.RecordingEntity
import com.example.data.StorageManager
import com.example.ui.components.AsmitBackdrop
import com.example.ui.components.GlassCard
import com.example.ui.theme.CrimsonLive
import com.example.ui.theme.CyberCyan
import com.example.ui.theme.ElectricBlue
import com.example.ui.theme.ElectricPurple
import com.example.ui.theme.EmeraldSafe
import com.example.ui.theme.MutedSlate
import com.example.ui.theme.NavyBorder
import com.example.ui.theme.NavyElevated
import com.example.ui.theme.NavySurface
import com.example.ui.theme.SilverText
import kotlinx.coroutines.delay
import java.io.File

/**
 * Full-featured Media3 ExoPlayer playback, timeline scrubbing, lossless trimming,
 * multi-part splitting, preview-before-save, and manual save-as-copy screen.
 */
@Composable
fun MediaEditorScreen(
    recording: RecordingEntity,
    isProcessing: Boolean,
    onBack: () -> Unit,
    onTrimSave: (startMs: Long, endMs: Long, customTitle: String?, alsoSaveToDevice: Boolean) -> Unit,
    onSplitSave: (splitPointsMs: List<Long>, totalDurationMs: Long, alsoSaveToDevice: Boolean) -> Unit,
    onExport: () -> Unit,
    onDelete: () -> Unit
) {
    BackHandler(onBack = onBack)

    val context = LocalContext.current
    val exoPlayer = remember(recording.filePath) {
        ExoPlayer.Builder(context).build().apply {
            val file = File(recording.filePath)
            if (file.exists()) {
                setMediaItem(MediaItem.fromUri(Uri.fromFile(file)))
                prepare()
            }
        }
    }

    var isPlaying by remember { mutableStateOf(false) }
    var positionMs by remember { mutableLongStateOf(0L) }
    var durationMs by remember { mutableLongStateOf(recording.durationMs.coerceAtLeast(1000L)) }
    var isPreviewingTrim by remember { mutableStateOf(false) }
    var trimStartMs by remember { mutableFloatStateOf(0f) }
    var trimEndMs by remember { mutableFloatStateOf(recording.durationMs.coerceAtLeast(1000L).toFloat()) }
    val splitMarkersMs = remember { mutableStateListOf<Long>() }
    var showSaveTrimDialog by remember { mutableStateOf(false) }
    var alsoSaveToDevice by remember { mutableStateOf(true) }
    var customTitle by remember { mutableStateOf("${recording.title} (Edited)") }
    var showDeleteConfirm by remember { mutableStateOf(false) }

    DisposableEffect(exoPlayer) {
        val listener = object : Player.Listener {
            override fun onIsPlayingChanged(playing: Boolean) {
                isPlaying = playing
            }
            override fun onPlaybackStateChanged(playbackState: Int) {
                val dur = exoPlayer.duration
                if (dur > 0L) {
                    durationMs = dur
                    if (trimEndMs <= 1000f || trimEndMs > dur.toFloat()) {
                        trimEndMs = dur.toFloat()
                    }
                }
            }
        }
        exoPlayer.addListener(listener)
        onDispose {
            exoPlayer.removeListener(listener)
            exoPlayer.release()
        }
    }

    LaunchedEffect(exoPlayer, isPlaying, isPreviewingTrim) {
        while (true) {
            val cur = exoPlayer.currentPosition.coerceAtLeast(0L)
            positionMs = cur
            if (isPreviewingTrim && cur >= trimEndMs.toLong()) {
                exoPlayer.pause()
                exoPlayer.seekTo(trimStartMs.toLong())
                isPreviewingTrim = false
            }
            delay(120L)
        }
    }

    AsmitBackdrop(modifier = Modifier.fillMaxSize()) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .windowInsetsPadding(WindowInsets.statusBars)
                .windowInsetsPadding(WindowInsets.navigationBars)
        ) {
            // Top bar
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(onClick = onBack, modifier = Modifier.testTag("editor_back_button")) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                        contentDescription = "Back to library",
                        tint = SilverText
                    )
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = recording.title,
                        style = MaterialTheme.typography.titleMedium,
                        color = SilverText,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = "${recording.categoryEnum.displayName} · ${StorageManager.formatBytes(recording.fileSizeBytes)}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MutedSlate
                    )
                }
                IconButton(onClick = onExport, modifier = Modifier.testTag("editor_export_button")) {
                    Icon(Icons.Outlined.FileUpload, contentDescription = "Export copy", tint = EmeraldSafe)
                }
                IconButton(onClick = { showDeleteConfirm = true }, modifier = Modifier.testTag("editor_delete_button")) {
                    Icon(Icons.Outlined.DeleteOutline, contentDescription = "Delete recording", tint = CrimsonLive)
                }
            }

            Column(
                modifier = Modifier
                    .weight(1f)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp)
            ) {
                // Playback surface
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(230.dp)
                        .clip(RoundedCornerShape(22.dp))
                        .background(Color.Black)
                        .border(1.dp, NavyBorder, RoundedCornerShape(22.dp)),
                    contentAlignment = Alignment.Center
                ) {
                    if (recording.isAudioOnly) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Box(
                                modifier = Modifier
                                    .size(76.dp)
                                    .clip(CircleShape)
                                    .background(
                                        Brush.linearGradient(listOf(ElectricPurple.copy(0.28f), CyberCyan.copy(0.28f)))
                                    )
                                    .border(1.dp, CyberCyan.copy(0.5f), CircleShape),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.GraphicEq,
                                    contentDescription = "Audio playback",
                                    tint = CyberCyan,
                                    modifier = Modifier.size(38.dp)
                                )
                            }
                            Spacer(Modifier.height(12.dp))
                            Text(
                                text = "AAC Audio · ${StorageManager.formatDuration(positionMs)} / ${StorageManager.formatDuration(durationMs)}",
                                style = MaterialTheme.typography.labelMedium,
                                color = SilverText
                            )
                        }
                    } else {
                        AndroidView(
                            factory = { ctx ->
                                PlayerView(ctx).apply {
                                    player = exoPlayer
                                    useController = false
                                    layoutParams = FrameLayout.LayoutParams(
                                        ViewGroup.LayoutParams.MATCH_PARENT,
                                        ViewGroup.LayoutParams.MATCH_PARENT
                                    )
                                }
                            },
                            modifier = Modifier.fillMaxSize()
                        )
                    }

                    if (isProcessing) {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .background(Color.Black.copy(alpha = 0.65f)),
                            contentAlignment = Alignment.Center
                        ) {
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                CircularProgressIndicator(color = ElectricPurple)
                                Spacer(Modifier.height(10.dp))
                                Text("Processing copy...", color = SilverText)
                            }
                        }
                    }
                }

                Spacer(Modifier.height(14.dp))

                // Scrubber + Play/Pause controls
                GlassCard {
                    Slider(
                        value = positionMs.toFloat().coerceIn(0f, durationMs.toFloat()),
                        onValueChange = { target ->
                            positionMs = target.toLong()
                            exoPlayer.seekTo(target.toLong())
                        },
                        valueRange = 0f..durationMs.toFloat().coerceAtLeast(1f),
                        colors = SliderDefaults.colors(
                            thumbColor = CyberCyan,
                            activeTrackColor = ElectricPurple,
                            inactiveTrackColor = NavyBorder
                        ),
                        modifier = Modifier.testTag("editor_timeline_slider")
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = StorageManager.formatDuration(positionMs),
                            style = MaterialTheme.typography.labelMedium,
                            color = SilverText
                        )
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Button(
                                onClick = {
                                    isPreviewingTrim = false
                                    if (isPlaying) exoPlayer.pause() else exoPlayer.play()
                                },
                                shape = CircleShape,
                                colors = ButtonDefaults.buttonColors(containerColor = ElectricPurple),
                                modifier = Modifier.testTag("editor_play_pause_button")
                            ) {
                                Icon(
                                    imageVector = if (isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                                    contentDescription = if (isPlaying) "Pause" else "Play"
                                )
                                Spacer(Modifier.width(6.dp))
                                Text(if (isPlaying) "Pause" else "Play")
                            }
                        }
                        Text(
                            text = StorageManager.formatDuration(durationMs),
                            style = MaterialTheme.typography.labelMedium,
                            color = MutedSlate
                        )
                    }
                }

                Spacer(Modifier.height(14.dp))

                // Trim Tool Card (preview before saving + original preserved)
                GlassCard {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Rounded.ContentCut, null, tint = ElectricPurple, modifier = Modifier.size(20.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(
                            "Trim Clip (Lossless)",
                            style = MaterialTheme.typography.titleMedium,
                            color = SilverText
                        )
                    }
                    Spacer(Modifier.height(4.dp))
                    Text(
                        "Saves a new file in your vault. Your original recording stays untouched.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MutedSlate
                    )
                    Spacer(Modifier.height(10.dp))

                    RangeSlider(
                        value = trimStartMs..trimEndMs.coerceAtLeast(trimStartMs),
                        onValueChange = { range ->
                            trimStartMs = range.start
                            trimEndMs = range.endInclusive
                        },
                        valueRange = 0f..durationMs.toFloat().coerceAtLeast(1f),
                        colors = SliderDefaults.colors(
                            thumbColor = ElectricPurple,
                            activeTrackColor = ElectricBlue,
                            inactiveTrackColor = NavyBorder
                        ),
                        modifier = Modifier.testTag("editor_trim_range_slider")
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            "In: ${StorageManager.formatDuration(trimStartMs.toLong())}",
                            style = MaterialTheme.typography.labelMedium,
                            color = CyberCyan
                        )
                        Text(
                            "Length: ${StorageManager.formatDuration((trimEndMs - trimStartMs).toLong())}",
                            style = MaterialTheme.typography.labelMedium,
                            color = SilverText
                        )
                        Text(
                            "Out: ${StorageManager.formatDuration(trimEndMs.toLong())}",
                            style = MaterialTheme.typography.labelMedium,
                            color = CyberCyan
                        )
                    }

                    Spacer(Modifier.height(12.dp))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        OutlinedButton(
                            onClick = {
                                exoPlayer.seekTo(trimStartMs.toLong())
                                isPreviewingTrim = true
                                exoPlayer.play()
                            },
                            modifier = Modifier
                                .weight(1f)
                                .testTag("editor_preview_trim_button")
                        ) {
                            Icon(Icons.Rounded.PlayArrow, null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Preview")
                        }
                        Button(
                            onClick = { showSaveTrimDialog = true },
                            enabled = !isProcessing && (trimEndMs - trimStartMs) >= 350f,
                            colors = ButtonDefaults.buttonColors(containerColor = ElectricBlue),
                            modifier = Modifier
                                .weight(1f)
                                .testTag("editor_save_trim_button")
                        ) {
                            Icon(Icons.Rounded.Save, null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Save Copy")
                        }
                    }
                }

                Spacer(Modifier.height(14.dp))

                // Split Tool Card (multi-part lossless split)
                GlassCard {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Rounded.CallSplit, null, tint = CyberCyan, modifier = Modifier.size(20.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(
                            "Split into Multiple Parts",
                            style = MaterialTheme.typography.titleMedium,
                            color = SilverText
                        )
                    }
                    Spacer(Modifier.height(4.dp))
                    Text(
                        "Scrub the playhead above and drop split markers. Produces ${splitMarkersMs.size + 1} separate clips.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MutedSlate
                    )
                    Spacer(Modifier.height(10.dp))

                    if (splitMarkersMs.isNotEmpty()) {
                        LazyRow(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            items(splitMarkersMs.sorted(), key = { it }) { marker ->
                                Surface(
                                    onClick = { splitMarkersMs.remove(marker) },
                                    shape = RoundedCornerShape(10.dp),
                                    color = NavyElevated,
                                    border = androidx.compose.foundation.BorderStroke(1.dp, CyberCyan.copy(0.45f))
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(
                                            StorageManager.formatDuration(marker),
                                            style = MaterialTheme.typography.labelMedium,
                                            color = CyberCyan
                                        )
                                        Spacer(Modifier.width(4.dp))
                                        Icon(Icons.Rounded.Close, "Remove marker", tint = MutedSlate, modifier = Modifier.size(14.dp))
                                    }
                                }
                            }
                        }
                        Spacer(Modifier.height(10.dp))
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        OutlinedButton(
                            onClick = {
                                val candidate = positionMs
                                if (candidate in 500L..(durationMs - 500L) && candidate !in splitMarkersMs) {
                                    splitMarkersMs.add(candidate)
                                }
                            },
                            modifier = Modifier
                                .weight(1f)
                                .testTag("editor_add_marker_button")
                        ) {
                            Icon(Icons.Rounded.Add, null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Mark @ ${StorageManager.formatDuration(positionMs)}")
                        }
                        Button(
                            onClick = {
                                onSplitSave(splitMarkersMs.toList(), durationMs, false)
                                splitMarkersMs.clear()
                            },
                            enabled = !isProcessing && splitMarkersMs.isNotEmpty(),
                            colors = ButtonDefaults.buttonColors(containerColor = CyberCyan, contentColor = Color.Black),
                            modifier = Modifier
                                .weight(1f)
                                .testTag("editor_save_split_button")
                        ) {
                            Icon(Icons.Rounded.CallSplit, null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Split to Vault")
                        }
                    }
                    Spacer(Modifier.height(10.dp))
                    OutlinedButton(
                        onClick = onExport,
                        enabled = !isProcessing,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("editor_save_to_device_button")
                    ) {
                        Icon(Icons.Outlined.FileUpload, null, tint = EmeraldSafe, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Save Current Clip to Device (Movies / Music)", color = SilverText)
                    }
                }

                Spacer(Modifier.height(24.dp))
            }
        }
    }

    if (showSaveTrimDialog) {
        AlertDialog(
            onDismissRequest = { showSaveTrimDialog = false },
            containerColor = NavyElevated,
            title = { Text("Save Edited Clip", color = SilverText) },
            text = {
                Column {
                    Text(
                        "Range: ${StorageManager.formatDuration(trimStartMs.toLong())} – ${StorageManager.formatDuration(trimEndMs.toLong())}. Original recording remains untouched in your local ASMIT vault.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MutedSlate
                    )
                    Spacer(Modifier.height(10.dp))
                    OutlinedTextField(
                        value = customTitle,
                        onValueChange = { customTitle = it },
                        singleLine = true,
                        label = { Text("New Clip Name") },
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = ElectricPurple,
                            unfocusedBorderColor = NavyBorder,
                            focusedTextColor = SilverText,
                            unfocusedTextColor = SilverText
                        ),
                        modifier = Modifier.fillMaxWidth()
                    )
                    Spacer(Modifier.height(10.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedButton(
                            onClick = { alsoSaveToDevice = false },
                            modifier = Modifier.weight(1f)
                        ) {
                            Text(
                                if (!alsoSaveToDevice) "✓ Local Vault Only" else "Local Vault Only",
                                color = if (!alsoSaveToDevice) CyberCyan else MutedSlate
                            )
                        }
                        OutlinedButton(
                            onClick = { alsoSaveToDevice = true },
                            modifier = Modifier.weight(1f)
                        ) {
                            Text(
                                if (alsoSaveToDevice) "✓ Vault + Device" else "Vault + Device",
                                color = if (alsoSaveToDevice) EmeraldSafe else MutedSlate
                            )
                        }
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        onTrimSave(trimStartMs.toLong(), trimEndMs.toLong(), customTitle, alsoSaveToDevice)
                        showSaveTrimDialog = false
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = ElectricPurple)
                ) {
                    Text("Save")
                }
            },
            dismissButton = {
                TextButton(onClick = { showSaveTrimDialog = false }) {
                    Text("Cancel", color = MutedSlate)
                }
            }
        )
    }

    if (showDeleteConfirm) {
        AlertDialog(
            onDismissRequest = { showDeleteConfirm = false },
            containerColor = NavyElevated,
            title = { Text("Delete Original Recording?", color = SilverText) },
            text = {
                Text(
                    "This permanently deletes \"${recording.title}\" from your ASMIT private vault.",
                    color = MutedSlate
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        showDeleteConfirm = false
                        onDelete()
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = CrimsonLive)
                ) {
                    Text("Delete")
                }
            },
            dismissButton = {
                TextButton(onClick = { showDeleteConfirm = false }) {
                    Text("Keep", color = SilverText)
                }
            }
        )
    }
}
