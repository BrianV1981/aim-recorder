package com.aim.recorder.ui.screens

import android.media.MediaPlayer
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.BookmarkAdd
import androidx.compose.material.icons.outlined.GraphicEq
import androidx.compose.material.icons.outlined.Pause
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Save
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Stop
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.aim.recorder.capture.RecordingSourceType
import com.aim.recorder.storage.RecordedEntry
import com.aim.recorder.storage.RecordingBookmark
import com.aim.recorder.storage.RecordingStorageManager
import com.aim.recorder.storage.SidecarStorageContract
import com.aim.recorder.ui.components.AimGlassCard
import com.aim.recorder.ui.components.AimMonospacePill
import com.aim.recorder.ui.components.AimSectionLabel
import com.aim.recorder.ui.theme.InterFontFamily
import com.aim.recorder.ui.theme.JetBrainsMonoFamily
import com.aim.recorder.ui.theme.LocalAimTokens
import kotlinx.coroutines.delay
import java.io.File
import java.util.Locale

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun RecordingsFeedScreen(
    storagePath: String,
    recordings: List<RecordedEntry>,
    onRefresh: () -> Unit
) {
    val tokens = LocalAimTokens.current
    var searchQuery by remember { mutableStateOf("") }
    var selectedFilter by remember { mutableStateOf<RecordingSourceType?>(null) }
    var expandedPath by remember { mutableStateOf<String?>(null) }

    var playingPath by remember { mutableStateOf<String?>(null) }
    var isPlayerPlaying by remember { mutableStateOf(false) }
    var currentPosMs by remember { mutableIntStateOf(0) }
    var totalDurMs by remember { mutableIntStateOf(1) }
    var mediaPlayer by remember { mutableStateOf<MediaPlayer?>(null) }

    val stopPlayback = {
        runCatching {
            mediaPlayer?.stop()
            mediaPlayer?.release()
        }
        mediaPlayer = null
        playingPath = null
        isPlayerPlaying = false
        currentPosMs = 0
    }

    val startOrSeekPlayback: (File, Int?) -> Unit = { file, seekToMs ->
        val path = file.absolutePath
        if (playingPath == path && mediaPlayer != null) {
            val mp = mediaPlayer!!
            if (seekToMs != null) {
                runCatching {
                    mp.seekTo(seekToMs.coerceIn(0, mp.duration.coerceAtLeast(1)))
                    if (!mp.isPlaying) mp.start()
                    isPlayerPlaying = true
                    currentPosMs = mp.currentPosition
                }
            } else {
                if (mp.isPlaying) {
                    mp.pause()
                    isPlayerPlaying = false
                } else {
                    mp.start()
                    isPlayerPlaying = true
                }
            }
        } else {
            stopPlayback()
            runCatching {
                val mp = MediaPlayer().apply {
                    setDataSource(path)
                    setOnCompletionListener {
                        isPlayerPlaying = false
                        currentPosMs = duration
                    }
                    prepare()
                    totalDurMs = duration.coerceAtLeast(1)
                    if (seekToMs != null) {
                        seekTo(seekToMs.coerceIn(0, totalDurMs))
                    }
                    start()
                }
                mediaPlayer = mp
                playingPath = path
                isPlayerPlaying = true
                currentPosMs = mp.currentPosition
            }
        }
    }

    LaunchedEffect(playingPath, isPlayerPlaying) {
        while (playingPath != null && isPlayerPlaying) {
            val mp = mediaPlayer
            if (mp != null) {
                runCatching {
                    currentPosMs = mp.currentPosition
                    totalDurMs = mp.duration.coerceAtLeast(1)
                }
            }
            delay(200L)
        }
    }

    DisposableEffect(Unit) {
        onDispose { stopPlayback() }
    }

    val filtered = remember(recordings, searchQuery, selectedFilter) {
        RecordingStorageManager.filterAndSearch(recordings, searchQuery, selectedFilter)
    }

    val storageManager = remember(storagePath) { RecordingStorageManager(File(storagePath)) }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Spacer(modifier = Modifier.height(6.dp))
            AimGlassCard {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    AimSectionLabel(text = "Recordings (${filtered.size})")
                    IconButton(
                        onClick = onRefresh,
                        modifier = Modifier.size(28.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Refresh,
                            contentDescription = "Refresh",
                            tint = tokens.accentSecondary,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
                Spacer(modifier = Modifier.height(8.dp))
                OutlinedTextField(
                    value = searchQuery,
                    onValueChange = { searchQuery = it },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    label = { Text("Search calls, notes, marks") },
                    leadingIcon = {
                        Icon(Icons.Outlined.Search, contentDescription = null, modifier = Modifier.size(18.dp))
                    }
                )
                Spacer(modifier = Modifier.height(10.dp))
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    FilterChipItem(
                        label = "All",
                        selected = selectedFilter == null,
                        onClick = { selectedFilter = null }
                    )
                    FilterChipItem(
                        label = "Calls",
                        selected = selectedFilter == RecordingSourceType.CELLULAR,
                        onClick = { selectedFilter = RecordingSourceType.CELLULAR }
                    )
                    FilterChipItem(
                        label = "VoIP",
                        selected = selectedFilter == RecordingSourceType.VOIP,
                        onClick = { selectedFilter = RecordingSourceType.VOIP }
                    )
                    FilterChipItem(
                        label = "Memos",
                        selected = selectedFilter == RecordingSourceType.VOICE_MEMO,
                        onClick = { selectedFilter = RecordingSourceType.VOICE_MEMO }
                    )
                }
            }
        }

        if (filtered.isEmpty()) {
            item {
                AimGlassCard {
                    Text(
                        text = if (recordings.isEmpty()) {
                            "No recordings found yet in $storagePath. Record a Field Memo in Studio or place a call."
                        } else {
                            "No recordings match your current search or filter."
                        },
                        fontFamily = InterFontFamily,
                        fontSize = 13.sp,
                        color = tokens.textMuted
                    )
                }
            }
        }

        items(filtered, key = { it.audioFile.absolutePath }) { entry ->
            val path = entry.audioFile.absolutePath
            val isExpanded = expandedPath == path
            val isThisLoaded = playingPath == path
            val meta = entry.metadata
            var notesDraft by remember(path, meta?.notes) { mutableStateOf(meta?.notes.orEmpty()) }
            var savedToast by remember(path) { mutableStateOf(false) }

            AimGlassCard(
                highlighted = isThisLoaded || isExpanded,
                modifier = Modifier.clickable {
                    expandedPath = if (isExpanded) null else path
                }
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.Outlined.GraphicEq,
                        contentDescription = null,
                        tint = if (isThisLoaded && isPlayerPlaying) tokens.accent else tokens.accentSecondary,
                        modifier = Modifier.size(20.dp)
                    )
                    Spacer(modifier = Modifier.width(10.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = meta?.contactName?.takeIf { it.isNotBlank() }
                                ?: meta?.phoneNumber?.takeIf { it.isNotBlank() }
                                ?: entry.audioFile.nameWithoutExtension,
                            fontFamily = InterFontFamily,
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 14.sp,
                            color = tokens.textPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        val dur = meta?.let { formatMs(it.durationMs) } ?: "--:--"
                        val kb = (entry.sizeBytes / 1024L).coerceAtLeast(1L)
                        val marks = meta?.bookmarks?.size ?: 0
                        Text(
                            text = "${meta?.sourceType?.uppercase(Locale.US) ?: "AUDIO"} · $dur · ${kb} KB · $marks marks",
                            fontFamily = JetBrainsMonoFamily,
                            fontSize = 10.sp,
                            color = tokens.textMuted
                        )
                    }
                    IconButton(
                        onClick = {
                            expandedPath = path
                            startOrSeekPlayback(entry.audioFile, null)
                        },
                        modifier = Modifier.size(34.dp)
                    ) {
                        Icon(
                            imageVector = if (isThisLoaded && isPlayerPlaying) {
                                Icons.Outlined.Pause
                            } else {
                                Icons.Outlined.PlayArrow
                            },
                            contentDescription = "Play or pause",
                            tint = tokens.accent
                        )
                    }
                }

                if (isExpanded) {
                    Spacer(modifier = Modifier.height(10.dp))
                    val sliderMax = if (isThisLoaded) totalDurMs.toFloat() else (meta?.durationMs ?: 1000L).coerceAtLeast(1L).toFloat()
                    val sliderVal = if (isThisLoaded) currentPosMs.toFloat().coerceIn(0f, sliderMax) else 0f

                    Slider(
                        value = sliderVal,
                        onValueChange = { target ->
                            startOrSeekPlayback(entry.audioFile, target.toInt())
                        },
                        valueRange = 0f..sliderMax,
                        colors = SliderDefaults.colors(
                            thumbColor = tokens.accent,
                            activeTrackColor = tokens.accent
                        )
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "${formatMs(sliderVal.toLong())} / ${formatMs(sliderMax.toLong())}",
                            fontFamily = JetBrainsMonoFamily,
                            fontSize = 11.sp,
                            color = tokens.textSecondary
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            if (meta != null) {
                                OutlinedButton(
                                    onClick = {
                                        val offset = if (isThisLoaded) currentPosMs.toLong() else 0L
                                        val nextIndex = meta.bookmarks.size + 1
                                        val updatedMarks = meta.bookmarks + RecordingBookmark(
                                            offsetMs = offset,
                                            label = "Mark #$nextIndex",
                                            createdAtIso = SidecarStorageContract.formatUtcIsoTimestamp(System.currentTimeMillis())
                                        )
                                        storageManager.updateSidecarNotesAndBookmarks(entry, notesDraft, updatedMarks)
                                        onRefresh()
                                    },
                                    shape = RoundedCornerShape(8.dp)
                                ) {
                                    Icon(Icons.Outlined.BookmarkAdd, contentDescription = null, modifier = Modifier.size(14.dp))
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Text("+Mark", fontSize = 11.sp)
                                }
                            }
                            if (isThisLoaded) {
                                OutlinedButton(
                                    onClick = stopPlayback,
                                    shape = RoundedCornerShape(8.dp)
                                ) {
                                    Icon(Icons.Outlined.Stop, contentDescription = null, modifier = Modifier.size(14.dp))
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Text("Stop", fontSize = 11.sp)
                                }
                            }
                        }
                    }

                    if (meta != null && meta.bookmarks.isNotEmpty()) {
                        Spacer(modifier = Modifier.height(8.dp))
                        Text(
                            text = "BOOKMARK JUMP MARKERS",
                            fontFamily = JetBrainsMonoFamily,
                            fontSize = 10.sp,
                            color = tokens.accent
                        )
                        Spacer(modifier = Modifier.height(6.dp))
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            meta.bookmarks.forEach { mark ->
                                AimMonospacePill(
                                    text = "${formatMs(mark.offsetMs)} · ${mark.label}",
                                    accentColor = tokens.accentSecondary,
                                    modifier = Modifier.clickable {
                                        startOrSeekPlayback(entry.audioFile, mark.offsetMs.toInt())
                                    }
                                )
                            }
                        }
                    }

                    if (meta != null) {
                        Spacer(modifier = Modifier.height(10.dp))
                        OutlinedTextField(
                            value = notesDraft,
                            onValueChange = {
                                notesDraft = it
                                savedToast = false
                            },
                            modifier = Modifier.fillMaxWidth(),
                            label = { Text("Inline Note") },
                            minLines = 2,
                            maxLines = 4
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = if (savedToast) "Saved to .props JSON" else "${meta.codec} · AGC +${meta.dspAgcDb} dB · ${meta.sha256.take(10)}",
                                fontFamily = JetBrainsMonoFamily,
                                fontSize = 10.sp,
                                color = if (savedToast) tokens.statusOnline else tokens.textMuted
                            )
                            Button(
                                onClick = {
                                    storageManager.updateSidecarNotesAndBookmarks(entry, notesDraft, meta.bookmarks)
                                    savedToast = true
                                    onRefresh()
                                },
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = tokens.accent,
                                    contentColor = tokens.accentFg
                                ),
                                shape = RoundedCornerShape(8.dp)
                            ) {
                                Icon(Icons.Outlined.Save, contentDescription = null, modifier = Modifier.size(14.dp))
                                Spacer(modifier = Modifier.width(4.dp))
                                Text("Save", fontSize = 11.sp, fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                }
            }
        }

        item { Spacer(modifier = Modifier.height(16.dp)) }
    }
}

@Composable
private fun FilterChipItem(
    label: String,
    selected: Boolean,
    onClick: () -> Unit
) {
    val tokens = LocalAimTokens.current
    Text(
        text = label,
        fontFamily = JetBrainsMonoFamily,
        fontWeight = FontWeight.SemiBold,
        fontSize = 11.sp,
        color = if (selected) tokens.accentFg else tokens.textSecondary,
        modifier = Modifier
            .clip(RoundedCornerShape(999.dp))
            .background(if (selected) tokens.accent else tokens.input)
            .border(1.dp, if (selected) tokens.accent else tokens.borderHairline, RoundedCornerShape(999.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 5.dp)
    )
}

private fun formatMs(ms: Long): String {
    val totalSec = (ms / 1000L).coerceAtLeast(0L)
    return String.format(Locale.US, "%02d:%02d", totalSec / 60L, totalSec % 60L)
}
