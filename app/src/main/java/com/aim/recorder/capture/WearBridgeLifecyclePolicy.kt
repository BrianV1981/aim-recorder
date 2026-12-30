package com.aim.recorder.capture

enum class WearBridgeLifecycleAction {
    NO_OP,
    OPEN_RFCOMM_LISTENER,
    PARK_WAITING_FOR_BLUETOOTH,
    STOP_SERVICE
}

/**
 * Pure-JVM lifecycle state machine governing Android 14/15 safe startup and Bluetooth
 * adapter recovery for WearCompanionBridgeService (REC-008).
 *
 * Avoids Android 15-restricted BOOT_COMPLETED background starts by gating idempotent
 * startup from AimCallListenerService.onServiceConnected() and MainActivity.onCreate(),
 * and parks cleanly across Bluetooth OFF -> ON transitions so the RFCOMM server socket
 * automatically re-binds when Bluetooth turns back on.
 */
object WearBridgeLifecyclePolicy {

    // Mirrors android.bluetooth.BluetoothAdapter.STATE_* constants without android.* imports.
    const val BLUETOOTH_STATE_OFF: Int = 10
    const val BLUETOOTH_STATE_TURNING_ON: Int = 11
    const val BLUETOOTH_STATE_ON: Int = 12
    const val BLUETOOTH_STATE_TURNING_OFF: Int = 13

    fun shouldAutoStartBridge(
        wearBridgeEnabled: Boolean,
        hasBluetoothConnectPermission: Boolean
    ): Boolean = wearBridgeEnabled && hasBluetoothConnectPermission

    fun evaluateStartupOrEnsure(
        wearBridgeEnabled: Boolean,
        hasBluetoothConnectPermission: Boolean,
        hasBluetoothHardware: Boolean,
        isAdapterEnabled: Boolean,
        isListenerActive: Boolean
    ): WearBridgeLifecycleAction {
        if (!wearBridgeEnabled || !hasBluetoothConnectPermission || !hasBluetoothHardware) {
            return WearBridgeLifecycleAction.STOP_SERVICE
        }
        if (!isAdapterEnabled) {
            return WearBridgeLifecycleAction.PARK_WAITING_FOR_BLUETOOTH
        }
        return if (isListenerActive) {
            WearBridgeLifecycleAction.NO_OP
        } else {
            WearBridgeLifecycleAction.OPEN_RFCOMM_LISTENER
        }
    }

    fun evaluateAdapterStateChange(
        wearBridgeEnabled: Boolean,
        hasBluetoothConnectPermission: Boolean,
        adapterState: Int,
        isListenerActive: Boolean
    ): WearBridgeLifecycleAction {
        if (!wearBridgeEnabled || !hasBluetoothConnectPermission) {
            return WearBridgeLifecycleAction.STOP_SERVICE
        }
        return when (adapterState) {
            BLUETOOTH_STATE_ON -> if (isListenerActive) {
                WearBridgeLifecycleAction.NO_OP
            } else {
                WearBridgeLifecycleAction.OPEN_RFCOMM_LISTENER
            }

            BLUETOOTH_STATE_TURNING_OFF,
            BLUETOOTH_STATE_OFF -> WearBridgeLifecycleAction.PARK_WAITING_FOR_BLUETOOTH

            else -> WearBridgeLifecycleAction.NO_OP
        }
    }
}
