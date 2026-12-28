package com.aim.recorder.wear

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.wear.compose.foundation.lazy.ScalingLazyColumn
import androidx.wear.compose.material.Button
import androidx.wear.compose.material.ButtonDefaults
import androidx.wear.compose.material.Chip
import androidx.wear.compose.material.ChipDefaults
import androidx.wear.compose.material.MaterialTheme
import androidx.wear.compose.material.Text
import com.aim.recorder.wear.protocol.WearRemoteCommand
import java.util.Locale

class WearMainActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val autoStart = intent?.getBooleanExtra(EXTRA_AUTO_START_MEMO, false) == true

        setContent {
            MaterialTheme {
                WearRecorderScreen(autoStartMemo = autoStart)
            }
        }
    }

    companion object {
        const val EXTRA_AUTO_START_MEMO = "extra_auto_start_memo"
    }
}

private val OledBlack = Color(0xFF000000)
private val EmeraldMint = Color(0xFF00FFA3)
private val MatrixCyan = Color(0xFF00B8FF)
private val AlertRed = Color(0xFFEF4444)
private val CardSurface = Color(0xFF0E1412)
private val MutedText = Color(0xFF9CA3AF)

@Composable
private fun WearRecorderScreen(autoStartMemo: Boolean) {
    val context = LocalContext.current
    val state by WearStateBus.state.collectAsStateWithLifecycle()

    val permLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) { results ->
        if (results[Manifest.permission.RECORD_AUDIO] == true) {
            WearMemoRecorderService.start(context)
        }
    }

    val requiredPerms = buildList {
        add(Manifest.permission.RECORD_AUDIO)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            add(Manifest.permission.BLUETOOTH_CONNECT)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            add(Manifest.permission.POST_NOTIFICATIONS)
        }
    }.toTypedArray()

    LaunchedEffect(Unit) {
        WearStateBus.updateSyncState(
            syncing = false,
            pendingCount = WearPhoneSyncClient.countPendingMemos(context)
        )
        WearPhoneSyncClient.sendRemoteCommandAsync(context, WearRemoteCommand.REQUEST_TELEMETRY)
        if (autoStartMemo && !state.isWristRecording) {
            val hasMic = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
                PackageManager.PERMISSION_GRANTED
            if (hasMic) {
                WearMemoRecorderService.start(context)
            } else {
                permLauncher.launch(requiredPerms)
            }
        }
    }

    val isPhoneActive = state.phoneTelemetry.status == "RECORDING" || state.phoneTelemetry.status == "PAUSED"

    ScalingLazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .background(OledBlack)
            .padding(horizontal = 10.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        item {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(
                    text = "A.I.M. RECORDER",
                    color = EmeraldMint,
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.Bold,
                    fontSize = 11.sp
                )
                Text(
                    text = if (state.isWristRecording) formatWearMs(state.wristElapsedMs) else state.statusBanner,
                    color = if (state.isWristRecording) Color.White else MutedText,
                    fontFamily = FontFamily.Monospace,
                    fontWeight = if (state.isWristRecording) FontWeight.Bold else FontWeight.Normal,
                    fontSize = if (state.isWristRecording) 22.sp else 10.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    textAlign = TextAlign.Center
                )
            }
        }

        item {
            Row(
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Button(
                    onClick = {
                        if (state.isWristRecording) {
                            WearMemoRecorderService.stop(context)
                        } else {
                            val hasMic = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
                                PackageManager.PERMISSION_GRANTED
                            if (hasMic) {
                                WearMemoRecorderService.start(context)
                            } else {
                                permLauncher.launch(requiredPerms)
                            }
                        }
                    },
                    shape = CircleShape,
                    colors = ButtonDefaults.buttonColors(
                        backgroundColor = if (state.isWristRecording) AlertRed else EmeraldMint,
                        contentColor = if (state.isWristRecording) Color.White else OledBlack
                    ),
                    modifier = Modifier.size(56.dp)
                ) {
                    Text(
                        text = if (state.isWristRecording) "STOP" else "REC",
                        fontFamily = FontFamily.Monospace,
                        fontWeight = FontWeight.Bold,
                        fontSize = 12.sp
                    )
                }

                if (state.isWristRecording) {
                    Button(
                        onClick = { WearMemoRecorderService.addBookmark(context) },
                        shape = CircleShape,
                        colors = ButtonDefaults.buttonColors(
                            backgroundColor = MatrixCyan,
                            contentColor = OledBlack
                        ),
                        modifier = Modifier.size(48.dp)
                    ) {
                        Text(
                            text = "+${state.wristBookmarks.size}",
                            fontFamily = FontFamily.Monospace,
                            fontWeight = FontWeight.Bold,
                            fontSize = 11.sp
                        )
                    }
                }
            }
        }

        if (isPhoneActive) {
            item {
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = "PHONE: ${state.phoneTelemetry.status} · ${formatWearMs(state.phoneTelemetry.elapsedMs)}",
                    color = MatrixCyan,
                    fontFamily = FontFamily.Monospace,
                    fontSize = 10.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            item {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Chip(
                        onClick = { WearPhoneSyncClient.sendRemoteCommandAsync(context, WearRemoteCommand.PAUSE_OR_RESUME) },
                        label = {
                            Text(
                                text = if (state.phoneTelemetry.status == "PAUSED") "RES" else "PAUSE",
                                fontFamily = FontFamily.Monospace,
                                fontSize = 10.sp
                            )
                        },
                        colors = ChipDefaults.secondaryChipColors(backgroundColor = CardSurface),
                        modifier = Modifier.weight(1f)
                    )
                    Chip(
                        onClick = { WearPhoneSyncClient.sendRemoteCommandAsync(context, WearRemoteCommand.ADD_BOOKMARK, "Watch Mark") },
                        label = {
                            Text(
                                text = "+MARK",
                                fontFamily = FontFamily.Monospace,
                                fontSize = 10.sp,
                                color = EmeraldMint
                            )
                        },
                        colors = ChipDefaults.secondaryChipColors(backgroundColor = CardSurface),
                        modifier = Modifier.weight(1f)
                    )
                }
            }
            item {
                Chip(
                    onClick = { WearPhoneSyncClient.sendRemoteCommandAsync(context, WearRemoteCommand.STOP_RECORDING) },
                    label = {
                        Text(
                            text = "STOP PHONE CALL REC",
                            fontFamily = FontFamily.Monospace,
                            fontSize = 10.sp,
                            color = Color.White
                        )
                    },
                    colors = ChipDefaults.secondaryChipColors(backgroundColor = AlertRed),
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }

        item {
            Chip(
                onClick = { WearPhoneSyncClient.syncPendingMemosAsync(context) },
                label = {
                    Text(
                        text = if (state.pendingSyncCount > 0) {
                            "Sync ${state.pendingSyncCount} Memo(s)"
                        } else {
                            "Refresh Phone Link"
                        },
                        fontFamily = FontFamily.Monospace,
                        fontSize = 11.sp,
                        color = EmeraldMint
                    )
                },
                colors = ChipDefaults.secondaryChipColors(backgroundColor = CardSurface),
                modifier = Modifier.fillMaxWidth()
            )
        }
    }
}

private fun formatWearMs(ms: Long): String {
    val sec = (ms / 1_000L).coerceAtLeast(0L)
    return String.format(Locale.US, "%02d:%02d", sec / 60L, sec % 60L)
}
