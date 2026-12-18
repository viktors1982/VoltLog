package com.voltlog.battery.monitor

import android.content.Context
import android.hardware.input.InputManager
import android.hardware.usb.UsbManager
import android.os.Build
import android.view.InputDevice

data class UsbHardwareSecuritySnapshot(
    val connectedUsbHostOrDeviceCount: Int = 0,
    val externalHidInputCount: Int = 0
)

/**
 * Zero-permission USB port & external HID security inspector.
 *
 * Complements `BatteryManager.EXTRA_PLUGGED == BATTERY_PLUGGED_USB` by checking whether
 * any USB peripherals/accessories or external HID keyboards/mice (ChoiCeJacking / BadUSB
 * attack vector) are enumerated while charging on a USB data-capable port.
 */
class UsbSecurityMonitor(context: Context) {

    private val usbManager: UsbManager? =
        runCatching { context.getSystemService(Context.USB_SERVICE) as? UsbManager }.getOrNull()
    private val inputManager: InputManager? =
        runCatching { context.getSystemService(Context.INPUT_SERVICE) as? InputManager }.getOrNull()

    fun readSnapshot(): UsbHardwareSecuritySnapshot {
        val usbCount = runCatching {
            val devices = usbManager?.deviceList?.size ?: 0
            val accessories = usbManager?.accessoryList?.size ?: 0
            (devices + accessories).coerceAtLeast(0)
        }.getOrDefault(0)

        val externalHidCount = runCatching {
            val ids = inputManager?.inputDeviceIds ?: IntArray(0)
            var count = 0
            for (id in ids) {
                val dev = inputManager?.getInputDevice(id) ?: continue
                if (!isExternalDevice(dev)) continue
                val sources = dev.sources
                val isKeyboard = (sources and InputDevice.SOURCE_KEYBOARD) == InputDevice.SOURCE_KEYBOARD &&
                    dev.keyboardType == InputDevice.KEYBOARD_TYPE_ALPHABETIC
                val isMouse = (sources and InputDevice.SOURCE_MOUSE) == InputDevice.SOURCE_MOUSE
                if (isKeyboard || isMouse) {
                    count++
                }
            }
            count
        }.getOrDefault(0)

        return UsbHardwareSecuritySnapshot(
            connectedUsbHostOrDeviceCount = usbCount,
            externalHidInputCount = externalHidCount
        )
    }

    private fun isExternalDevice(device: InputDevice): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            device.isExternal
        } else {
            !device.isVirtual
        }
    }
}
