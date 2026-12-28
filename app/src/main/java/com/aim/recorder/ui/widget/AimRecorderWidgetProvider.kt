package com.aim.recorder.ui.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.widget.RemoteViews
import androidx.compose.ui.graphics.toArgb
import com.aim.recorder.MainActivity
import com.aim.recorder.R
import com.aim.recorder.capture.CaptureStatus
import com.aim.recorder.capture.RecordingForegroundService
import com.aim.recorder.capture.RecordingSourceType
import com.aim.recorder.capture.RecordingStateBus
import com.aim.recorder.storage.RecordingSettingsStore
import com.aim.recorder.ui.theme.AimUiTheme
import com.aim.recorder.ui.theme.tokensFor
import java.io.File

/**
 * Shared 6-theme palette and RemoteViews synchronization engine for A.I.M. Recorder's
 * 1x1 instant memo widget and 4x1 Studio/Dashcam control bar widget.
 */
object AimRecorderWidgetProvider {

    const val ACTION_WIDGET_TOGGLE_MEMO = "com.aim.recorder.widget.ACTION_TOGGLE_MEMO"
    const val ACTION_WIDGET_ADD_BOOKMARK = "com.aim.recorder.widget.ACTION_ADD_BOOKMARK"
    const val ACTION_WIDGET_PREROLL_ACTION = "com.aim.recorder.widget.ACTION_PREROLL_ACTION"

    fun requestRefreshAll(context: Context) {
        val appContext = context.applicationContext
        val manager = AppWidgetManager.getInstance(appContext) ?: return

        val compactIds = manager.getAppWidgetIds(
            ComponentName(appContext, AimRecorderCompactWidgetProvider::class.java)
        )
        if (compactIds.isNotEmpty()) {
            updateCompactWidgets(appContext, manager, compactIds)
        }

        val barIds = manager.getAppWidgetIds(
            ComponentName(appContext, AimRecorderBarWidgetProvider::class.java)
        )
        if (barIds.isNotEmpty()) {
            updateBarWidgets(appContext, manager, barIds)
        }
    }

    internal fun handleWidgetAction(context: Context, action: String?) {
        val appContext = context.applicationContext
        val state = RecordingStateBus.state.value
        val config = loadConfig(appContext)

        when (action) {
            ACTION_WIDGET_TOGGLE_MEMO -> {
                when (state.status) {
                    CaptureStatus.IDLE -> RecordingForegroundService.startRecording(
                        context = appContext,
                        sourceType = RecordingSourceType.VOICE_MEMO,
                        memoSlug = "widget_memo"
                    )

                    CaptureStatus.PRE_ROLL_ARMED -> RecordingForegroundService.savePreRoll(
                        context = appContext,
                        memoSlug = "preroll_memo",
                        triggerLabel = "Widget Save"
                    )

                    CaptureStatus.RECORDING,
                    CaptureStatus.PAUSED -> RecordingForegroundService.stopRecording(appContext)
                }
            }

            ACTION_WIDGET_ADD_BOOKMARK -> {
                if (state.status == CaptureStatus.RECORDING || state.status == CaptureStatus.PAUSED) {
                    RecordingForegroundService.addBookmark(
                        context = appContext,
                        label = "Widget Mark",
                        triggerHaptic = true
                    )
                }
            }

            ACTION_WIDGET_PREROLL_ACTION -> {
                when (state.status) {
                    CaptureStatus.IDLE -> RecordingForegroundService.armPreRoll(
                        context = appContext,
                        durationSeconds = config.resolvedPreRollDurationSec()
                    )

                    CaptureStatus.PRE_ROLL_ARMED -> RecordingForegroundService.savePreRoll(
                        context = appContext,
                        memoSlug = "preroll_memo",
                        triggerLabel = "Pre-Roll Trigger"
                    )

                    CaptureStatus.RECORDING,
                    CaptureStatus.PAUSED -> RecordingForegroundService.addBookmark(
                        context = appContext,
                        label = "Highlight",
                        triggerHaptic = true
                    )
                }
            }
        }
        requestRefreshAll(appContext)
    }

    internal fun updateCompactWidgets(
        context: Context,
        manager: AppWidgetManager,
        widgetIds: IntArray
    ) {
        val config = loadConfig(context)
        val tokens = tokensFor(AimUiTheme.fromKey(config.uiTheme))
        val state = RecordingStateBus.state.value

        val bgArgb = tokens.card.toArgb()
        val ringArgb = when (state.status) {
            CaptureStatus.IDLE -> tokens.accent.toArgb()
            CaptureStatus.PRE_ROLL_ARMED -> tokens.accentSecondary.toArgb()
            CaptureStatus.RECORDING, CaptureStatus.PAUSED -> tokens.statusError.toArgb()
        }
        val iconRes = when (state.status) {
            CaptureStatus.RECORDING, CaptureStatus.PAUSED -> R.drawable.ic_widget_stop
            CaptureStatus.IDLE, CaptureStatus.PRE_ROLL_ARMED -> R.drawable.ic_widget_mic
        }
        val labelText = when (state.status) {
            CaptureStatus.IDLE -> "REC"
            CaptureStatus.PRE_ROLL_ARMED -> "SAVE"
            CaptureStatus.RECORDING -> "STOP"
            CaptureStatus.PAUSED -> "PAUSED"
        }

        val clickPending = buildActionPendingIntent(
            context = context,
            providerClass = AimRecorderCompactWidgetProvider::class.java,
            action = ACTION_WIDGET_TOGGLE_MEMO,
            requestCode = 4201
        )

        for (widgetId in widgetIds) {
            val views = RemoteViews(context.packageName, R.layout.widget_aim_compact_1x1).apply {
                setInt(R.id.widget_compact_bg, "setColorFilter", bgArgb)
                setInt(R.id.widget_compact_ring, "setColorFilter", ringArgb)
                setImageViewResource(R.id.widget_compact_icon, iconRes)
                setInt(R.id.widget_compact_icon, "setColorFilter", ringArgb)
                setTextViewText(R.id.widget_compact_label, labelText)
                setTextColor(R.id.widget_compact_label, ringArgb)
                setOnClickPendingIntent(R.id.widget_compact_root, clickPending)
            }
            manager.updateAppWidget(widgetId, views)
        }
    }

    internal fun updateBarWidgets(
        context: Context,
        manager: AppWidgetManager,
        widgetIds: IntArray
    ) {
        val config = loadConfig(context)
        val tokens = tokensFor(AimUiTheme.fromKey(config.uiTheme))
        val state = RecordingStateBus.state.value
        val preRollSec = config.resolvedPreRollDurationSec()

        val cardArgb = tokens.card.toArgb()
        val inputArgb = tokens.input.toArgb()
        val accentArgb = tokens.accent.toArgb()
        val accentFgArgb = tokens.accentFg.toArgb()
        val secondaryArgb = tokens.accentSecondary.toArgb()
        val errorArgb = tokens.statusError.toArgb()
        val primaryTextArgb = tokens.textPrimary.toArgb()
        val secondaryTextArgb = tokens.textSecondary.toArgb()
        val mutedTextArgb = tokens.textMuted.toArgb()

        val borderArgb = when (state.status) {
            CaptureStatus.IDLE -> tokens.borderStrong.toArgb()
            CaptureStatus.PRE_ROLL_ARMED -> secondaryArgb
            CaptureStatus.RECORDING, CaptureStatus.PAUSED -> errorArgb
        }
        val dotArgb = when (state.status) {
            CaptureStatus.IDLE -> accentArgb
            CaptureStatus.PRE_ROLL_ARMED -> secondaryArgb
            CaptureStatus.RECORDING -> errorArgb
            CaptureStatus.PAUSED -> tokens.statusWarning.toArgb()
        }
        val statusText = when (state.status) {
            CaptureStatus.IDLE -> "READY · AAC-LC 48k"
            CaptureStatus.PRE_ROLL_ARMED -> {
                val bufSec = (state.preRollBufferedMs / 1_000L).coerceAtLeast(0L)
                "DASHCAM · ${bufSec}s/${preRollSec}s RAM"
            }

            CaptureStatus.RECORDING -> {
                val marks = state.bookmarks.size
                "REC · ${state.peerLabel.ifBlank { "Memo" }} · $marks marks"
            }

            CaptureStatus.PAUSED -> "PAUSED · ${state.bookmarks.size} marks"
        }

        val isRecordingOrPaused = state.status == CaptureStatus.RECORDING || state.status == CaptureStatus.PAUSED
        val isPreRollArmed = state.status == CaptureStatus.PRE_ROLL_ARMED

        val memoBtnBg = if (isRecordingOrPaused) errorArgb else accentArgb
        val memoBtnTextColor = if (isRecordingOrPaused) 0xFFFFFFFF.toInt() else accentFgArgb
        val memoBtnLabel = when (state.status) {
            CaptureStatus.IDLE -> "MEMO"
            CaptureStatus.PRE_ROLL_ARMED -> "SAVE"
            CaptureStatus.RECORDING, CaptureStatus.PAUSED -> "STOP"
        }

        val markBtnBg = if (isRecordingOrPaused) secondaryArgb else inputArgb
        val markBtnTextColor = if (isRecordingOrPaused) accentFgArgb else mutedTextArgb
        val markBtnLabel = if (state.bookmarks.isNotEmpty() && isRecordingOrPaused) {
            "+MARK (${state.bookmarks.size})"
        } else {
            "+MARK"
        }

        val preRollBtnBg = when {
            isPreRollArmed -> secondaryArgb
            isRecordingOrPaused -> inputArgb
            else -> inputArgb
        }
        val preRollBtnTextColor = when {
            isPreRollArmed -> accentFgArgb
            isRecordingOrPaused -> secondaryTextArgb
            else -> secondaryArgb
        }
        val preRollBtnLabel = when {
            isPreRollArmed -> "SAVE ${preRollSec}s"
            isRecordingOrPaused -> "MARK+"
            else -> "ARM ${preRollSec}s"
        }

        val launchAppPending = PendingIntent.getActivity(
            context,
            4210,
            Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val memoPending = buildActionPendingIntent(
            context,
            AimRecorderBarWidgetProvider::class.java,
            ACTION_WIDGET_TOGGLE_MEMO,
            4211
        )
        val markPending = buildActionPendingIntent(
            context,
            AimRecorderBarWidgetProvider::class.java,
            ACTION_WIDGET_ADD_BOOKMARK,
            4212
        )
        val preRollPending = buildActionPendingIntent(
            context,
            AimRecorderBarWidgetProvider::class.java,
            ACTION_WIDGET_PREROLL_ACTION,
            4213
        )

        for (widgetId in widgetIds) {
            val views = RemoteViews(context.packageName, R.layout.widget_aim_bar_4x1).apply {
                setInt(R.id.widget_bar_bg, "setColorFilter", cardArgb)
                setInt(R.id.widget_bar_border, "setColorFilter", borderArgb)
                setInt(R.id.widget_bar_dot, "setColorFilter", dotArgb)
                setTextColor(R.id.widget_bar_title, primaryTextArgb)
                setTextViewText(R.id.widget_bar_status, statusText)
                setTextColor(R.id.widget_bar_status, secondaryTextArgb)

                setInt(R.id.widget_btn_memo_bg, "setColorFilter", memoBtnBg)
                setTextViewText(R.id.widget_btn_memo_text, memoBtnLabel)
                setTextColor(R.id.widget_btn_memo_text, memoBtnTextColor)

                setInt(R.id.widget_btn_mark_bg, "setColorFilter", markBtnBg)
                setTextViewText(R.id.widget_btn_mark_text, markBtnLabel)
                setTextColor(R.id.widget_btn_mark_text, markBtnTextColor)

                setInt(R.id.widget_btn_preroll_bg, "setColorFilter", preRollBtnBg)
                setTextViewText(R.id.widget_btn_preroll_text, preRollBtnLabel)
                setTextColor(R.id.widget_btn_preroll_text, preRollBtnTextColor)

                setOnClickPendingIntent(R.id.widget_bar_header, launchAppPending)
                setOnClickPendingIntent(R.id.widget_btn_memo, memoPending)
                setOnClickPendingIntent(R.id.widget_btn_mark, markPending)
                setOnClickPendingIntent(R.id.widget_btn_preroll, preRollPending)
            }
            manager.updateAppWidget(widgetId, views)
        }
    }

    private fun buildActionPendingIntent(
        context: Context,
        providerClass: Class<*>,
        action: String,
        requestCode: Int
    ): PendingIntent {
        val intent = Intent(context, providerClass).setAction(action)
        return PendingIntent.getBroadcast(
            context,
            requestCode,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    private fun loadConfig(context: Context) = RecordingSettingsStore(
        File(context.applicationContext.filesDir, RecordingSettingsStore.CONFIG_FILE_NAME)
    ).load()
}

/**
 * 1x1 Home Screen Widget for instant 1-tap background Field Voice Memo start/stop (or Pre-Roll save).
 */
class AimRecorderCompactWidgetProvider : AppWidgetProvider() {

    override fun onUpdate(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetIds: IntArray
    ) {
        AimRecorderWidgetProvider.updateCompactWidgets(context, appWidgetManager, appWidgetIds)
    }

    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
        if (intent.action == AimRecorderWidgetProvider.ACTION_WIDGET_TOGGLE_MEMO) {
            AimRecorderWidgetProvider.handleWidgetAction(context, intent.action)
        }
    }
}

/**
 * 4x1 Home Screen Widget bar with live status, 1-tap Memo/Stop, +Mark, and Arm/Save Pre-Roll.
 */
class AimRecorderBarWidgetProvider : AppWidgetProvider() {

    override fun onUpdate(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetIds: IntArray
    ) {
        AimRecorderWidgetProvider.updateBarWidgets(context, appWidgetManager, appWidgetIds)
    }

    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
        when (intent.action) {
            AimRecorderWidgetProvider.ACTION_WIDGET_TOGGLE_MEMO,
            AimRecorderWidgetProvider.ACTION_WIDGET_ADD_BOOKMARK,
            AimRecorderWidgetProvider.ACTION_WIDGET_PREROLL_ACTION -> {
                AimRecorderWidgetProvider.handleWidgetAction(context, intent.action)
            }
        }
    }
}
