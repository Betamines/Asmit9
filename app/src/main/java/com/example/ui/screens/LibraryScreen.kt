package com.example.ui.screens

import android.content.Intent
import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Audiotrack
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.DriveFileRenameOutline
import androidx.compose.material.icons.outlined.FileUpload
import androidx.compose.material.icons.outlined.GraphicEq
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.ScreenShare
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.outlined.Videocam
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ContentCut
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.data.LibraryTab
import com.example.data.RecordingEntity
import com.example.data.RecordingStatus
import com.example.data.StorageManager
import com.example.media.MediaEditor
import com.example.ui.components.GlassCard
import com.example.ui.components.StatusPill
import com.example.ui.theme.AmberWarn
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
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun LibraryScreen(
    recordings: List<RecordingEntity>,
    selectedTab: LibraryTab,
    mediaEditor: MediaEditor,
    storageManager: StorageManager,
    onSelectTab: (LibraryTab) -> Unit,
    onOpenEditor: (RecordingEntity) -> Unit,
    onRename: (Long, String) -> Unit,
    onDelete: (RecordingEntity) -> Unit,
    onExport: (RecordingEntity) -> Unit,
    contentPadding: PaddingValues
) {
    val context = LocalContext.current
    var query by remember { mutableStateOf("") }
    var renameTarget by remember { mutableStateOf<RecordingEntity?>(null) }
    var renameInput by remember { mutableStateOf("") }
    var deleteTarget by remember { mutableStateOf<RecordingEntity?>(null) }

    val filtered = remember(recordings, selectedTab, query) {
        recordings
            .filter { it.categoryEnum.libraryTab == selectedTab }
            .filter {
                query.isBlank() ||
                    it.title.contains(query, ignoreCase = true) ||
                    it.notes.contains(query, ignoreCase = true)
            }
    }

    val counts = remember(recordings) {
        LibraryTab.entries.associateWith { tab ->
            recordings.count { it.categoryEnum.libraryTab == tab }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(top = contentPadding.calculateTopPadding())
    ) {
        Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
            Text(
                text = "Private Vault",
                style = MaterialTheme.typography.headlineMedium,
                color = SilverText
            )
            Text(
                text = "Originals stay untouched until you choose to delete them",
                style = MaterialTheme.typography.bodySmall,
                color = MutedSlate
            )
            Spacer(Modifier.height(14.dp))

            // 3 dedicated category tabs: Camera, Screen, Audio
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(16.dp))
                    .background(Color(0xFF0A0F1D))
                    .border(1.dp, NavyBorder, RoundedCornerShape(16.dp))
                    .padding(4.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                LibraryTab.entries.forEach { tab ->
                    val selected = tab == selectedTab
                    val count = counts[tab] ?: 0
                    val icon = when (tab) {
                        LibraryTab.CAMERA -> Icons.Outlined.Videocam
                        LibraryTab.SCREEN -> Icons.Outlined.ScreenShare
                        LibraryTab.AUDIO -> Icons.Outlined.Audiotrack
                    }
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(12.dp))
                            .background(
                                if (selected) Brush.linearGradient(
                                    listOf(ElectricPurple.copy(alpha = 0.35f), ElectricBlue.copy(alpha = 0.35f))
                                ) else Brush.linearGradient(listOf(Color.Transparent, Color.Transparent))
                            )
                            .border(
                                width = if (selected) 1.dp else 0.dp,
                                color = if (selected) ElectricPurple.copy(alpha = 0.6f) else Color.Transparent,
                                shape = RoundedCornerShape(12.dp)
                            )
                            .clickable { onSelectTab(tab) }
                            .padding(vertical = 12.dp, horizontal = 4.dp)
                            .testTag("library_tab_${tab.name.lowercase()}"),
                        contentAlignment = Alignment.Center
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp)
                        ) {
                            Icon(
                                imageVector = icon,
                                contentDescription = tab.label,
                                tint = if (selected) Color.White else MutedSlate,
                                modifier = Modifier.size(16.dp)
                            )
                            Text(
                                text = "${tab.label} ($count)",
                                style = MaterialTheme.typography.labelLarge,
                                color = if (selected) Color.White else MutedSlate,
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }

            Spacer(Modifier.height(10.dp))

            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                placeholder = { Text("Search ${selectedTab.label.lowercase()} recordings...", color = MutedSlate) },
                leadingIcon = {
                    Icon(Icons.Rounded.Search, contentDescription = "Search", tint = MutedSlate)
                },
                singleLine = true,
                shape = RoundedCornerShape(14.dp),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = ElectricPurple,
                    unfocusedBorderColor = NavyBorder,
                    focusedContainerColor = NavySurface,
                    unfocusedContainerColor = NavySurface,
                    focusedTextColor = SilverText,
                    unfocusedTextColor = SilverText
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("library_search_input")
            )
        }

        if (filtered.isEmpty()) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(bottom = contentPadding.calculateBottomPadding() + 32.dp)
                    .padding(horizontal = 32.dp),
                contentAlignment = Alignment.Center
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Box(
                        modifier = Modifier
                            .size(68.dp)
                            .clip(RoundedCornerShape(20.dp))
                            .background(NavySurface)
                            .border(1.dp, NavyBorder, RoundedCornerShape(20.dp)),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.FolderOpen,
                            contentDescription = "Empty vault",
                            tint = ElectricPurple,
                            modifier = Modifier.size(32.dp)
                        )
                    }
                    Spacer(Modifier.height(16.dp))
                    Text(
                        text = "No ${selectedTab.label.lowercase()} recordings yet",
                        style = MaterialTheme.typography.titleLarge,
                        color = SilverText
                    )
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = "Authorized recordings started from the Dashboard are stored privately here with H.264/AAC encoding.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MutedSlate
                    )
                }
            }
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(
                    start = 16.dp,
                    end = 16.dp,
                    top = 4.dp,
                    bottom = contentPadding.calculateBottomPadding() + 24.dp
                ),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                items(filtered, key = { it.id }) { rec ->
                    RecordingCard(
                        recording = rec,
                        mediaEditor = mediaEditor,
                        onOpen = { onOpenEditor(rec) },
                        onRename = {
                            renameTarget = rec
                            renameInput = rec.title
                        },
                        onExport = { onExport(rec) },
                        onShare = {
                            storageManager.getShareUri(rec)?.let { uri ->
                                val share = Intent(Intent.ACTION_SEND).apply {
                                    type = if (rec.isAudioOnly) "audio/mp4" else "video/mp4"
                                    putExtra(Intent.EXTRA_STREAM, uri)
                                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                }
                                context.startActivity(Intent.createChooser(share, "Share recording"))
                            }
                        },
                        onDelete = { deleteTarget = rec }
                    )
                }
            }
        }
    }

    renameTarget?.let { target ->
        AlertDialog(
            onDismissRequest = { renameTarget = null },
            containerColor = NavyElevated,
            title = { Text("Rename Recording", color = SilverText) },
            text = {
                OutlinedTextField(
                    value = renameInput,
                    onValueChange = { renameInput = it },
                    singleLine = true,
                    label = { Text("Title") },
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = ElectricPurple,
                        unfocusedBorderColor = NavyBorder,
                        focusedTextColor = SilverText,
                        unfocusedTextColor = SilverText
                    ),
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        onRename(target.id, renameInput)
                        renameTarget = null
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = ElectricPurple)
                ) {
                    Text("Save")
                }
            },
            dismissButton = {
                TextButton(onClick = { renameTarget = null }) {
                    Text("Cancel", color = MutedSlate)
                }
            }
        )
    }

    deleteTarget?.let { target ->
        AlertDialog(
            onDismissRequest = { deleteTarget = null },
            containerColor = NavyElevated,
            title = { Text("Delete Recording?", color = SilverText) },
            text = {
                Text(
                    "\"${target.title}\" (${StorageManager.formatBytes(target.fileSizeBytes)}) will be permanently removed from your ASMIT vault.",
                    color = MutedSlate
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        onDelete(target)
                        deleteTarget = null
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = CrimsonLive)
                ) {
                    Text("Delete")
                }
            },
            dismissButton = {
                TextButton(onClick = { deleteTarget = null }) {
                    Text("Keep", color = SilverText)
                }
            }
        )
    }
}

@Composable
private fun RecordingCard(
    recording: RecordingEntity,
    mediaEditor: MediaEditor,
    onOpen: () -> Unit,
    onRename: () -> Unit,
    onExport: () -> Unit,
    onShare: () -> Unit,
    onDelete: () -> Unit
) {
    var menuExpanded by remember { mutableStateOf(false) }
    var thumbnail by remember(recording.filePath) { mutableStateOf<Bitmap?>(null) }

    LaunchedEffect(recording.filePath) {
        if (!recording.isAudioOnly) {
            thumbnail = mediaEditor.getThumbnail(recording.filePath)
        }
    }

    val dateLabel = remember(recording.startedAt) {
        SimpleDateFormat("MMM d · HH:mm", Locale.US).format(Date(recording.startedAt))
    }

    val statusColor = when (recording.statusEnum) {
        RecordingStatus.COMPLETED -> EmeraldSafe
        RecordingStatus.EDITED -> CyberCyan
        RecordingStatus.SEGMENT_LIMIT_REACHED -> AmberWarn
        RecordingStatus.INTERRUPTED -> CrimsonLive
    }

    GlassCard(
        onClick = onOpen,
        modifier = Modifier
            .fillMaxWidth()
            .testTag("recording_card_${recording.id}")
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            // Thumbnail preview or waveform emblem
            Box(
                modifier = Modifier
                    .size(width = 92.dp, height = 66.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(Color(0xFF0A1020))
                    .border(1.dp, NavyBorder, RoundedCornerShape(12.dp)),
                contentAlignment = Alignment.Center
            ) {
                val bmp = thumbnail
                if (bmp != null) {
                    Image(
                        bitmap = bmp.asImageBitmap(),
                        contentDescription = recording.title,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize()
                    )
                } else {
                    Icon(
                        imageVector = if (recording.isAudioOnly) Icons.Outlined.GraphicEq
                        else Icons.Outlined.Videocam,
                        contentDescription = recording.categoryEnum.displayName,
                        tint = if (recording.isAudioOnly) CyberCyan else ElectricPurple,
                        modifier = Modifier.size(28.dp)
                    )
                }
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(4.dp)
                        .clip(RoundedCornerShape(6.dp))
                        .background(Color.Black.copy(alpha = 0.78f))
                        .padding(horizontal = 5.dp, vertical = 2.dp)
                ) {
                    Text(
                        text = StorageManager.formatDuration(recording.durationMs),
                        style = MaterialTheme.typography.labelSmall,
                        color = Color.White
                    )
                }
            }

            Spacer(Modifier.width(12.dp))

            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = recording.title,
                    style = MaterialTheme.typography.titleMedium,
                    color = SilverText,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(Modifier.height(3.dp))
                Text(
                    text = "$dateLabel · ${StorageManager.formatBytes(recording.fileSizeBytes)}",
                    style = MaterialTheme.typography.labelMedium,
                    color = MutedSlate,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(Modifier.height(6.dp))
                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    StatusPill(
                        label = when (recording.statusEnum) {
                            RecordingStatus.COMPLETED -> "Verified"
                            RecordingStatus.EDITED -> "Edited"
                            RecordingStatus.SEGMENT_LIMIT_REACHED -> "Seg Limit"
                            RecordingStatus.INTERRUPTED -> "Recovered"
                        },
                        color = statusColor
                    )
                    Text(
                        text = if (recording.isAudioOnly) recording.audioCodec
                        else "${recording.height}p ${recording.videoCodec}",
                        style = MaterialTheme.typography.labelSmall,
                        color = ElectricBlue,
                        maxLines = 1,
                        softWrap = false
                    )
                }
            }

            Box {
                IconButton(
                    onClick = { menuExpanded = true },
                    modifier = Modifier.testTag("recording_menu_${recording.id}")
                ) {
                    Icon(
                        imageVector = Icons.Outlined.MoreVert,
                        contentDescription = "Recording options",
                        tint = MutedSlate
                    )
                }
                DropdownMenu(
                    expanded = menuExpanded,
                    onDismissRequest = { menuExpanded = false },
                    modifier = Modifier.background(NavyElevated)
                ) {
                    DropdownMenuItem(
                        text = { Text("Play & Edit", color = SilverText) },
                        leadingIcon = { Icon(Icons.Rounded.ContentCut, null, tint = ElectricPurple) },
                        onClick = { menuExpanded = false; onOpen() }
                    )
                    DropdownMenuItem(
                        text = { Text("Rename", color = SilverText) },
                        leadingIcon = { Icon(Icons.Outlined.DriveFileRenameOutline, null, tint = ElectricBlue) },
                        onClick = { menuExpanded = false; onRename() }
                    )
                    DropdownMenuItem(
                        text = { Text("Export copy", color = SilverText) },
                        leadingIcon = { Icon(Icons.Outlined.FileUpload, null, tint = EmeraldSafe) },
                        onClick = { menuExpanded = false; onExport() }
                    )
                    DropdownMenuItem(
                        text = { Text("Share", color = SilverText) },
                        leadingIcon = { Icon(Icons.Outlined.Share, null, tint = CyberCyan) },
                        onClick = { menuExpanded = false; onShare() }
                    )
                    DropdownMenuItem(
                        text = { Text("Delete", color = CrimsonLive) },
                        leadingIcon = { Icon(Icons.Outlined.DeleteOutline, null, tint = CrimsonLive) },
                        onClick = { menuExpanded = false; onDelete() }
                    )
                }
            }
        }
    }
}
