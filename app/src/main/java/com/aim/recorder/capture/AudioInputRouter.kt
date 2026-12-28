package com.aim.recorder.capture

import android.content.Context
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.media.AudioRecord
import android.os.Build
import com.aim.recorder.storage.InputDevicePreference

data class DetectedInputDevice(
    val id: Int,
    val label: String,
    val category: InputDevicePreference
)

/**
 * Inspects Android [AudioDeviceInfo] input microphones (Built-in, USB-C external lavalier/Rode/DJI,
 * Bluetooth HFP/BLE) and applies [AudioRecord.setPreferredDevice] for Field Voice Memos.
 */
object AudioInputRouter {

    fun listInputDevices(context: Context): List<DetectedInputDevice> {
        val am = context.getSystemService(AudioManager::class.java) ?: return emptyList()
        val devices = am.getDevices(AudioManager.GET_DEVICES_INPUTS)
        return devices.mapNotNull { info ->
            val category = classify(info) ?: return@mapNotNull null
            val product = info.productName?.toString()?.trim().orEmpty()
            val label = if (product.isNotEmpty() && !product.equals("SM-S911U", ignoreCase = true)) {
                "$product (${category.label})"
            } else {
                category.label
            }
            DetectedInputDevice(id = info.id, label = label, category = category)
        }.distinctBy { "${it.category.key}:${it.label}" }
    }

    fun applyPreferredInputDevice(
        context: Context,
        audioRecord: AudioRecord,
        preference: InputDevicePreference,
        sourceType: RecordingSourceType
    ): String {
        // Non-root cellular & VoIP calls must remain on the handset's native call audio path.
        if (sourceType != RecordingSourceType.VOICE_MEMO) {
            return "Handset Call Path"
        }

        val am = context.getSystemService(AudioManager::class.java) ?: return "Built-in Mic"
        val inputs = am.getDevices(AudioManager.GET_DEVICES_INPUTS)

        val chosen: AudioDeviceInfo? = when (preference) {
            InputDevicePreference.AUTO -> {
                // Auto prefers a plugged-in USB-C external mic when present, else default built-in.
                inputs.firstOrNull { classify(it) == InputDevicePreference.USB_EXTERNAL }
            }

            InputDevicePreference.USB_EXTERNAL -> {
                inputs.firstOrNull { classify(it) == InputDevicePreference.USB_EXTERNAL }
            }

            InputDevicePreference.BLUETOOTH_HFP -> {
                inputs.firstOrNull { classify(it) == InputDevicePreference.BLUETOOTH_HFP }
            }

            InputDevicePreference.BUILTIN_MIC -> {
                inputs.firstOrNull { classify(it) == InputDevicePreference.BUILTIN_MIC }
            }
        }

        if (chosen != null) {
            val applied = runCatching { audioRecord.setPreferredDevice(chosen) }.getOrDefault(false)
            if (applied) {
                val cat = classify(chosen) ?: InputDevicePreference.BUILTIN_MIC
                val product = chosen.productName?.toString()?.trim().orEmpty()
                return if (product.isNotEmpty() && cat != InputDevicePreference.BUILTIN_MIC) {
                    "$product (${cat.label})"
                } else {
                    cat.label
                }
            }
        }
        return "Built-in Mic"
    }

    private fun classify(info: AudioDeviceInfo): InputDevicePreference? {
        val type = info.type
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && type == AudioDeviceInfo.TYPE_BLE_HEADSET) {
            return InputDevicePreference.BLUETOOTH_HFP
        }
        return when (type) {
            AudioDeviceInfo.TYPE_USB_DEVICE,
            AudioDeviceInfo.TYPE_USB_HEADSET,
            AudioDeviceInfo.TYPE_WIRED_HEADSET -> InputDevicePreference.USB_EXTERNAL

            AudioDeviceInfo.TYPE_BLUETOOTH_SCO -> InputDevicePreference.BLUETOOTH_HFP

            AudioDeviceInfo.TYPE_BUILTIN_MIC -> InputDevicePreference.BUILTIN_MIC

            else -> null
        }
    }
}
