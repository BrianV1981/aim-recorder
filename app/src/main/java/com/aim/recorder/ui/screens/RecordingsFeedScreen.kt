package com.aim.recorder.ui.screens

import android.graphics.BitmapFactory
import android.media.MediaPlayer
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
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
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.ContentCut
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.GraphicEq
import androidx.compose.material.icons.outlined.LocationOn
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.LockOpen
import androidx.compose.material.icons.outlined.Pause
import androidx.compose.material.icons.outlined.PhotoCamera
import androidx.compose.material.icons.outlined.PhotoLibrary
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Save
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Stop
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.aim.recorder.capture.RecordingSourceType
import com.aim.recorder.security.VaultFilterPolicy
import com.aim.recorder.storage.BookmarkPhotoHelper
import com.aim.recorder.storage.RecordedEntry
import com.aim.recorder.storage.RecordingBookmark
import com.aim.recorder.storage.RecordingDateGrouper
import com.aim.recorder.storage.RecordingStorageManager
import com.aim.recorder.storage.SidecarStorageContract
import com.aim.recorder.ui.components.AimGlassCard
import com.aim.recorder.ui.components.AimMatrixButton
import com.aim.recorder.ui.components.AimMatrixChip
import com.aim.recorder.ui.components.AimMatrixOutlinedButton
import com.aim.recorder.ui.components.AimSectionLabel
import com.aim.recorder.ui.theme.InterFontFamily
import com.aim.recorder.ui.theme.JetBrainsMonoFamily
import com.aim.recorder.ui.theme.LocalAimTokens
import com.aim.recorder.ui.theme.LocalMatrixScramblePulse
import kotlinx.coroutines.delay
import java.io.File
import java.util.Locale

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun RecordingsFeedScreen(
    storagePath: String,
    recordings: List<RecordedEntry>,
    groupByDate: Boolean = true,
    vaultUnlocked: Boolean = false,
    onRequestUnlockVault: () -> Unit = {},
    onLockVault: () -> Unit = {},
    onEditInStudio: (RecordedEntry) -> Unit = {},
    onExternalFlowLaunched: () -> Unit = {},
    onExternalFlowFinished: () -> Unit = {},
    onRefresh: () -> Unit
) {
    val tokens = LocalAimTokens.current
    val context = LocalContext.current
    val pulseGlobal = LocalMatrixScramblePulse.current
    var searchQuery by remember { mutableStateOf("") }
    var selectedFilter by remember { mutableStateOf<RecordingSourceType?>(null) }
    var showVaultOnly by remember { mutableStateOf(false) }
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

    val vaultCount = remember(recordings) { VaultFilterPolicy.countVaultEntries(recordings) }
    val filtered = remember(recordings, searchQuery, selectedFilter, vaultUnlocked, showVaultOnly) {
        val visible = VaultFilterPolicy.filterVisibleEntries(
            entries = recordings,
            vaultUnlocked = vaultUnlocked,
            showVaultOnly = vaultUnlocked && showVaultOnly
        )
        RecordingStorageManager.filterAndSearch(visible, searchQuery, selectedFilter)
    }

    val storageManager = remember(storagePath) { RecordingStorageManager(File(storagePath)) }

    var editingEntry by remember { mutableStateOf<RecordedEntry?>(null) }
    var editingBookmarkIndex by remember { mutableIntStateOf(-1) }
    var editingLabelDraft by remember { mutableStateOf("") }
    var editingOffsetDraftMs by remember { mutableLongStateOf(0L) }
    var editingNotesSnapshot by remember { mutableStateOf("") }

    var pendingPhotoTargetEntry by remember { mutableStateOf<RecordedEntry?>(null) }
    var pendingPhotoTargetIndex by remember { mutableIntStateOf(-1) }
    var pendingPhotoTargetOffsetMs by remember { mutableLongStateOf(0L) }
    var pendingPhotoCaptureFile by remember { mutableStateOf<File?>(null) }
    var previewPhotoFile by remember { mutableStateOf<Pair<String, File>?>(null) }
    var confirmDeleteEntry by remember { mutableStateOf<RecordedEntry?>(null) }

    confirmDeleteEntry?.let { targetEntry ->
        AlertDialog(
            onDismissRequest = { confirmDeleteEntry = null },
            containerColor = tokens.card,
            titleContentColor = tokens.textPrimary,
            textContentColor = tokens.textSecondary,
            title = {
                Text(
                    text = "Delete Recording Permanently?",
                    fontFamily = InterFontFamily,
                    fontWeight = FontWeight.Bold,
                    fontSize = 16.sp
                )
            },
            text = {
                Text(
                    text = "This permanently removes ${targetEntry.audioFile.name}, its .props JSON sidecar, and any attached bookmark photos. Original backups already synced to aim-mobile-backup are not affected.",
                    fontFamily = InterFontFamily,
                    fontSize = 13.sp,
                    lineHeight = 19.sp
                )
            },
            dismissButton = {
                AimMatrixOutlinedButton(
                    text = "Cancel",
                    onClick = { confirmDeleteEntry = null }
                )
            },
            confirmButton = {
                AimMatrixButton(
                    text = "Delete",
                    icon = Icons.Outlined.Delete,
                    iconSize = 15.dp,
                    containerColor = tokens.statusError,
                    contentColor = Color.White,
                    shape = RoundedCornerShape(9.dp),
                    onClick = {
                        if (playingPath == targetEntry.audioFile.absolutePath) {
                            stopPlayback()
                        }
                        if (expandedPath == targetEntry.audioFile.absolutePath) {
                            expandedPath = null
                        }
                        storageManager.deleteRecordingExplicitly(targetEntry)
                        confirmDeleteEntry = null
                        onRefresh()
                    }
                )
            }
        )
    }

    val takeFeedPhotoLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.TakePicture()
    ) { success ->
        onExternalFlowFinished()
        val file = pendingPhotoCaptureFile
        val entry = pendingPhotoTargetEntry
        pendingPhotoCaptureFile = null
        if (success && file != null && file.exists() && entry != null) {
            BookmarkPhotoHelper.compressFileInPlace(file)
            storageManager.attachPhotoToBookmark(
                entry = entry,
                index = pendingPhotoTargetIndex,
                offsetMs = pendingPhotoTargetOffsetMs,
                jpegBytes = file.readBytes(),
                labelIfNew = "Photo Evidence"
            )
            runCatching { file.delete() }
            editingEntry = null
            onRefresh()
        } else {
            file?.let { runCatching { it.delete() } }
        }
    }

    val pickFeedPhotoLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.GetContent()
    ) { uri ->
        onExternalFlowFinished()
        val entry = pendingPhotoTargetEntry
        if (uri != null && entry != null) {
            val bytes = BookmarkPhotoHelper.compressUriToJpegBytes(context, uri)
            if (bytes != null && bytes.isNotEmpty()) {
                storageManager.attachPhotoToBookmark(
                    entry = entry,
                    index = pendingPhotoTargetIndex,
                    offsetMs = pendingPhotoTargetOffsetMs,
                    jpegBytes = bytes,
                    labelIfNew = "Photo Evidence"
                )
                editingEntry = null
                onRefresh()
            }
        }
    }

    previewPhotoFile?.let { (caption, photoFile) ->
        val bitmap = remember(photoFile.absolutePath) {
            runCatching {
                val opts = BitmapFactory.Options().apply { inSampleSize = 1 }
                BitmapFactory.decodeFile(photoFile.absolutePath, opts)?.asImageBitmap()
            }.getOrNull()
        }
        AlertDialog(
            onDismissRequest = { previewPhotoFile = null },
            containerColor = tokens.card,
            titleContentColor = tokens.textPrimary,
            title = {
                Text(
                    text = caption,
                    fontFamily = InterFontFamily,
                    fontWeight = FontWeight.Bold,
                    fontSize = 15.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            },
            text = {
                if (bitmap != null) {
                    Image(
                        bitmap = bitmap,
                        contentDescription = caption,
                        contentScale = ContentScale.Fit,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(300.dp)
                            .clip(RoundedCornerShape(10.dp))
                    )
                } else {
                    Text(
                        text = "Unable to decode evidence photo: ${photoFile.name}",
                        fontFamily = JetBrainsMonoFamily,
                        fontSize = 11.sp,
                        color = tokens.statusError
                    )
                }
            },
            confirmButton = {
                AimMatrixButton(
                    text = "Close",
                    onClick = { previewPhotoFile = null },
                    shape = RoundedCornerShape(9.dp)
                )
            }
        )
    }

    editingEntry?.let { activeEntry ->
        val activeMeta = activeEntry.metadata
        if (activeMeta != null && editingBookmarkIndex in activeMeta.bookmarks.indices) {
            val maxDurMs = activeMeta.durationMs.coerceAtLeast(1_000L)
            val isEditingCurrentPlaying = playingPath == activeEntry.audioFile.absolutePath
            AlertDialog(
                onDismissRequest = { editingEntry = null },
                containerColor = tokens.card,
                titleContentColor = tokens.textPrimary,
                textContentColor = tokens.textSecondary,
                title = {
                    Text(
                        text = "Adjust Bookmark",
                        fontFamily = InterFontFamily,
                        fontWeight = FontWeight.Bold,
                        fontSize = 16.sp
                    )
                },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        OutlinedTextField(
                            value = editingLabelDraft,
                            onValueChange = { editingLabelDraft = it },
                            modifier = Modifier.fillMaxWidth(),
                            singleLine = true,
                            label = { Text("Bookmark Label") }
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "TIMESTAMP",
                                fontFamily = JetBrainsMonoFamily,
                                fontSize = 10.sp,
                                color = tokens.textMuted
                            )
                            Text(
                                text = "${formatMs(editingOffsetDraftMs)} / ${formatMs(maxDurMs)}",
                                fontFamily = JetBrainsMonoFamily,
                                fontWeight = FontWeight.Bold,
                                fontSize = 13.sp,
                                color = tokens.accent
                            )
                        }
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            listOf(-5_000L to "-5s", -1_000L to "-1s", 1_000L to "+1s", 5_000L to "+5s").forEach { (delta, lbl) ->
                                AimMatrixChip(
                                    label = lbl,
                                    selected = false,
                                    onClick = {
                                        editingOffsetDraftMs = (editingOffsetDraftMs + delta).coerceIn(0L, maxDurMs)
                                    }
                                )
                            }
                        }
                        if (isEditingCurrentPlaying) {
                            AimMatrixOutlinedButton(
                                text = "Use Playhead (${formatMs(currentPosMs.toLong())})",
                                textColor = tokens.accentSecondary,
                                modifier = Modifier.fillMaxWidth(),
                                onClick = {
                                    editingOffsetDraftMs = currentPosMs.toLong().coerceIn(0L, maxDurMs)
                                }
                            )
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            AimMatrixOutlinedButton(
                                text = "Snap Photo",
                                icon = Icons.Outlined.PhotoCamera,
                                iconSize = 14.dp,
                                textColor = tokens.accentSecondary,
                                fontSize = 11.sp,
                                modifier = Modifier.weight(1f),
                                onClick = {
                                    runCatching {
                                        val pending = BookmarkPhotoHelper.createPendingCapture(context)
                                        pendingPhotoTargetEntry = activeEntry
                                        pendingPhotoTargetIndex = editingBookmarkIndex
                                        pendingPhotoTargetOffsetMs = editingOffsetDraftMs
                                        pendingPhotoCaptureFile = pending.file
                                        onExternalFlowLaunched()
                                        takeFeedPhotoLauncher.launch(pending.contentUri)
                                    }.onFailure {
                                        onExternalFlowFinished()
                                    }
                                }
                            )
                            AimMatrixOutlinedButton(
                                text = "Pick Photo",
                                icon = Icons.Outlined.PhotoLibrary,
                                iconSize = 14.dp,
                                textColor = tokens.accent,
                                fontSize = 11.sp,
                                modifier = Modifier.weight(1f),
                                onClick = {
                                    pendingPhotoTargetEntry = activeEntry
                                    pendingPhotoTargetIndex = editingBookmarkIndex
                                    pendingPhotoTargetOffsetMs = editingOffsetDraftMs
                                    onExternalFlowLaunched()
                                    pickFeedPhotoLauncher.launch("image/*")
                                }
                            )
                        }
                    }
                },
                dismissButton = {
                    AimMatrixButton(
                        text = "Delete",
                        icon = Icons.Outlined.Delete,
                        iconSize = 15.dp,
                        containerColor = tokens.statusError,
                        contentColor = Color.White,
                        shape = RoundedCornerShape(9.dp),
                        fontSize = 12.sp,
                        onClick = {
                            storageManager.removeBookmarkAt(
                                entry = activeEntry,
                                index = editingBookmarkIndex,
                                notesOverride = editingNotesSnapshot
                            )
                            editingEntry = null
                            onRefresh()
                        }
                    )
                },
                confirmButton = {
                    AimMatrixButton(
                        text = "Save",
                        icon = Icons.Outlined.Save,
                        iconSize = 15.dp,
                        shape = RoundedCornerShape(9.dp),
                        fontSize = 12.sp,
                        onClick = {
                            storageManager.updateBookmarkAt(
                                entry = activeEntry,
                                index = editingBookmarkIndex,
                                newOffsetMs = editingOffsetDraftMs,
                                newLabel = editingLabelDraft,
                                notesOverride = editingNotesSnapshot
                            )
                            editingEntry = null
                            onRefresh()
                        }
                    )
                }
            )
        }
    }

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
                        onClick = {
                            pulseGlobal()
                            onRefresh()
                        },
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
                    AimMatrixChip(
                        label = "All",
                        selected = selectedFilter == null,
                        shape = RoundedCornerShape(999.dp),
                        onClick = { selectedFilter = null }
                    )
                    AimMatrixChip(
                        label = "Calls",
                        selected = selectedFilter == RecordingSourceType.CELLULAR,
                        shape = RoundedCornerShape(999.dp),
                        onClick = { selectedFilter = RecordingSourceType.CELLULAR }
                    )
                    AimMatrixChip(
                        label = "VoIP",
                        selected = selectedFilter == RecordingSourceType.VOIP,
                        shape = RoundedCornerShape(999.dp),
                        onClick = { selectedFilter = RecordingSourceType.VOIP }
                    )
                    AimMatrixChip(
                        label = "Memos",
                        selected = selectedFilter == RecordingSourceType.VOICE_MEMO,
                        shape = RoundedCornerShape(999.dp),
                        onClick = { selectedFilter = RecordingSourceType.VOICE_MEMO }
                    )
                    if (vaultCount > 0 || vaultUnlocked) {
                        AimMatrixChip(
                            label = if (vaultUnlocked) {
                                if (showVaultOnly) "Vault ($vaultCount)" else "Vault Open ($vaultCount)"
                            } else {
                                "Unlock Vault ($vaultCount)"
                            },
                            selected = vaultUnlocked && showVaultOnly,
                            accentColor = tokens.statusWarning,
                            shape = RoundedCornerShape(999.dp),
                            onClick = {
                                if (!vaultUnlocked) {
                                    onRequestUnlockVault()
                                } else {
                                    showVaultOnly = !showVaultOnly
                                }
                            }
                        )
                        if (vaultUnlocked) {
                            AimMatrixChip(
                                label = "Re-Lock",
                                selected = false,
                                accentColor = tokens.statusError,
                                shape = RoundedCornerShape(999.dp),
                                onClick = {
                                    showVaultOnly = false
                                    onLockVault()
                                }
                            )
                        }
                    }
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

        val renderEntryCard: @Composable (RecordedEntry) -> Unit = { entry ->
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
                        val vaultTag = if (meta?.vaultLocked == true) " · VAULT" else ""
                        val sealTag = meta?.provenance?.let { " · #${it.chainSeq}" }.orEmpty()
                        val editTag = if (!meta?.derivedFromSha256.isNullOrBlank()) " · EDIT" else ""
                        Text(
                            text = "${meta?.sourceType?.uppercase(Locale.US) ?: "AUDIO"} · $dur · ${kb} KB · $marks marks$sealTag$editTag$vaultTag",
                            fontFamily = JetBrainsMonoFamily,
                            fontSize = 10.sp,
                            color = if (meta?.vaultLocked == true) tokens.statusWarning else tokens.textMuted
                        )
                    }
                    IconButton(
                        onClick = {
                            pulseGlobal()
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
                        if (isThisLoaded) {
                            AimMatrixOutlinedButton(
                                text = "Stop",
                                icon = Icons.Outlined.Stop,
                                iconSize = 14.dp,
                                fontSize = 11.sp,
                                shape = RoundedCornerShape(8.dp),
                                onClick = stopPlayback
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(8.dp))
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        if (meta != null) {
                            AimMatrixOutlinedButton(
                                text = "+Mark",
                                icon = Icons.Outlined.BookmarkAdd,
                                iconSize = 14.dp,
                                fontSize = 11.sp,
                                shape = RoundedCornerShape(8.dp),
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
                                }
                            )
                            AimMatrixOutlinedButton(
                                text = "+Photo",
                                icon = Icons.Outlined.PhotoCamera,
                                iconSize = 14.dp,
                                textColor = tokens.accentSecondary,
                                fontSize = 11.sp,
                                shape = RoundedCornerShape(8.dp),
                                onClick = {
                                    runCatching {
                                        val pending = BookmarkPhotoHelper.createPendingCapture(context)
                                        pendingPhotoTargetEntry = entry
                                        pendingPhotoTargetIndex = -1
                                        pendingPhotoTargetOffsetMs = if (isThisLoaded) currentPosMs.toLong() else 0L
                                        pendingPhotoCaptureFile = pending.file
                                        onExternalFlowLaunched()
                                        takeFeedPhotoLauncher.launch(pending.contentUri)
                                    }.onFailure {
                                        onExternalFlowFinished()
                                    }
                                }
                            )
                            AimMatrixOutlinedButton(
                                text = "Edit",
                                icon = Icons.Outlined.ContentCut,
                                iconSize = 14.dp,
                                textColor = tokens.accent,
                                fontSize = 11.sp,
                                shape = RoundedCornerShape(8.dp),
                                onClick = { onEditInStudio(entry) }
                            )
                            AimMatrixOutlinedButton(
                                text = if (meta.vaultLocked) "Unvault" else "Vault",
                                icon = if (meta.vaultLocked) Icons.Outlined.LockOpen else Icons.Outlined.Lock,
                                iconSize = 14.dp,
                                textColor = if (meta.vaultLocked) tokens.statusWarning else tokens.textSecondary,
                                fontSize = 11.sp,
                                shape = RoundedCornerShape(8.dp),
                                onClick = {
                                    storageManager.setVaultLocked(entry, !meta.vaultLocked)
                                    onRefresh()
                                }
                            )
                        }
                        AimMatrixOutlinedButton(
                            text = "Delete",
                            icon = Icons.Outlined.Delete,
                            iconSize = 14.dp,
                            textColor = tokens.statusError,
                            fontSize = 11.sp,
                            shape = RoundedCornerShape(8.dp),
                            onClick = { confirmDeleteEntry = entry }
                        )
                    }

                    meta?.location?.let { loc ->
                        Spacer(modifier = Modifier.height(6.dp))
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.LocationOn,
                                contentDescription = null,
                                tint = tokens.accentSecondary,
                                modifier = Modifier.size(14.dp)
                            )
                            Text(
                                text = loc.label?.takeIf { it.isNotBlank() }
                                    ?: String.format(Locale.US, "%.4f, %.4f", loc.lat, loc.lon),
                                fontFamily = JetBrainsMonoFamily,
                                fontSize = 10.sp,
                                color = tokens.accentSecondary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }

                    if (meta != null && meta.bookmarks.isNotEmpty()) {
                        Spacer(modifier = Modifier.height(8.dp))
                        Text(
                            text = "BOOKMARKS (TAP TO JUMP · EDIT OR REMOVE)",
                            fontFamily = JetBrainsMonoFamily,
                            fontSize = 10.sp,
                            color = tokens.accent
                        )
                        Spacer(modifier = Modifier.height(6.dp))
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            meta.bookmarks.forEachIndexed { markIndex, mark ->
                                Row(
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(999.dp))
                                        .background(tokens.accentSecondary.copy(alpha = 0.14f))
                                        .border(
                                            1.dp,
                                            tokens.accentSecondary.copy(alpha = 0.45f),
                                            RoundedCornerShape(999.dp)
                                        )
                                        .padding(start = 10.dp, end = 4.dp, top = 3.dp, bottom = 3.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    Text(
                                        text = "${formatMs(mark.offsetMs)} · ${mark.label}${if (!mark.attachment.isNullOrBlank()) " · IMG" else ""}",
                                        fontFamily = JetBrainsMonoFamily,
                                        fontWeight = FontWeight.SemiBold,
                                        fontSize = 11.sp,
                                        color = tokens.accentSecondary,
                                        maxLines = 1,
                                        softWrap = false,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.clickable {
                                            pulseGlobal()
                                            startOrSeekPlayback(entry.audioFile, mark.offsetMs.toInt())
                                        }
                                    )
                                    IconButton(
                                        onClick = {
                                            pulseGlobal()
                                            editingEntry = entry
                                            editingBookmarkIndex = markIndex
                                            editingLabelDraft = mark.label
                                            editingOffsetDraftMs = mark.offsetMs
                                            editingNotesSnapshot = notesDraft
                                        },
                                        modifier = Modifier.size(22.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Outlined.Edit,
                                            contentDescription = "Edit bookmark",
                                            tint = tokens.accent,
                                            modifier = Modifier.size(13.dp)
                                        )
                                    }
                                    IconButton(
                                        onClick = {
                                            pulseGlobal()
                                            storageManager.removeBookmarkAt(
                                                entry = entry,
                                                index = markIndex,
                                                notesOverride = notesDraft
                                            )
                                            onRefresh()
                                        },
                                        modifier = Modifier.size(22.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Outlined.Close,
                                            contentDescription = "Remove bookmark",
                                            tint = tokens.statusError,
                                            modifier = Modifier.size(13.dp)
                                        )
                                    }
                                }
                            }
                        }
                        val attachedPhotos = meta.bookmarks.mapNotNull { mark ->
                            val resolved = SidecarStorageContract.resolveAttachmentFile(entry.audioFile, mark.attachment)
                            if (resolved != null && resolved.exists()) {
                                ("${formatMs(mark.offsetMs)} · ${mark.label}") to resolved
                            } else {
                                null
                            }
                        }
                        if (attachedPhotos.isNotEmpty()) {
                            Spacer(modifier = Modifier.height(8.dp))
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                attachedPhotos.forEach { (caption, photoFile) ->
                                    val thumb = remember(photoFile.absolutePath, photoFile.lastModified()) {
                                        runCatching {
                                            val opts = BitmapFactory.Options().apply { inSampleSize = 4 }
                                            BitmapFactory.decodeFile(photoFile.absolutePath, opts)?.asImageBitmap()
                                        }.getOrNull()
                                    }
                                    if (thumb != null) {
                                        Image(
                                            bitmap = thumb,
                                            contentDescription = caption,
                                            contentScale = ContentScale.Crop,
                                            modifier = Modifier
                                                .size(64.dp)
                                                .clip(RoundedCornerShape(10.dp))
                                                .border(1.dp, tokens.accentSecondary.copy(alpha = 0.6f), RoundedCornerShape(10.dp))
                                                .clickable {
                                                    pulseGlobal()
                                                    previewPhotoFile = caption to photoFile
                                                }
                                        )
                                    }
                                }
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
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = if (savedToast) "Saved to .props JSON" else "${meta.codec} · AGC +${meta.dspAgcDb} dB · ${meta.sha256.take(10)}",
                                fontFamily = JetBrainsMonoFamily,
                                fontSize = 10.sp,
                                color = if (savedToast) tokens.statusOnline else tokens.textMuted,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )
                            AimMatrixButton(
                                text = "Save",
                                icon = Icons.Outlined.Save,
                                iconSize = 15.dp,
                                fontSize = 12.sp,
                                shape = RoundedCornerShape(10.dp),
                                onClick = {
                                    storageManager.updateSidecarNotesAndBookmarks(entry, notesDraft, meta.bookmarks)
                                    savedToast = true
                                    onRefresh()
                                }
                            )
                        }
                    }
                }
            }
        }

        if (groupByDate && filtered.isNotEmpty()) {
            val sections = RecordingDateGrouper.groupByLocalDay(filtered)
            sections.forEach { section ->
                item(key = "date_hdr_${section.dayKey}") {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 6.dp, bottom = 2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Text(
                            text = section.headerLabel.uppercase(Locale.US),
                            fontFamily = JetBrainsMonoFamily,
                            fontWeight = FontWeight.Bold,
                            fontSize = 11.sp,
                            letterSpacing = 0.8.sp,
                            color = tokens.accent
                        )
                        Spacer(
                            modifier = Modifier
                                .weight(1f)
                                .height(1.dp)
                                .background(tokens.borderStrong)
                        )
                        Text(
                            text = "${section.entries.size}",
                            fontFamily = JetBrainsMonoFamily,
                            fontSize = 10.sp,
                            color = tokens.textMuted
                        )
                    }
                }
                items(section.entries, key = { it.audioFile.absolutePath }) { entry ->
                    renderEntryCard(entry)
                }
            }
        } else {
            items(filtered, key = { it.audioFile.absolutePath }) { entry ->
                renderEntryCard(entry)
            }
        }

        item { Spacer(modifier = Modifier.height(16.dp)) }
    }
}

private fun formatMs(ms: Long): String {
    val totalSec = (ms / 1000L).coerceAtLeast(0L)
    return String.format(Locale.US, "%02d:%02d", totalSec / 60L, totalSec % 60L)
}
