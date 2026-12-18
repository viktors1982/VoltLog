package com.voltlog.battery.monitor

import android.content.Context
import android.hardware.input.InputManager
import android.hardware.usb.UsbConstants
import android.hardware.usb.UsbManager
import android.os.Build
import android.view.InputDevice
import com.voltlog.battery.data.model.PlugType

data class UsbHardwareSecuritySnapshot(
    val connectedUsbHostOrDeviceCount: Int = 0,
    val externalHidInputCount: Int = 0
)

internal data class UsbDeviceDescriptor(
    val vendorId: Int,
    val productId: Int,
    val hasHidInterface: Boolean
)

internal data class ExternalHidDescriptor(
    val id: Int,
    val vendorId: Int,
    val productId: Int,
    val isExternal: Boolean
)

/**
 * Zero-permission USB port & external HID security inspector.
 *
 * Complements `BatteryManager.EXTRA_PLUGGED` by inspecting:
 * 1. Active USB host/device & Android Open Accessory Protocol (AOAP) attachments on ANY wired
 *    charging port (`USB`, `DOCK`, or `AC` to catch USB-C PD Data Role Swap / ChoiCeJacking).
 * 2. External HID keyboards/mice while avoiding false positives from pre-existing Bluetooth
 *    peripherals by tracking an unplugged HID baseline and correlating USB vendor/product IDs.
 */
class UsbSecurityMonitor(context: Context) {

    private val usbManager: UsbManager? =
        runCatching { context.getSystemService(Context.USB_SERVICE) as? UsbManager }.getOrNull()
    private val inputManager: InputManager? =
        runCatching { context.getSystemService(Context.INPUT_SERVICE) as? InputManager }.getOrNull()

    private val baselineLock = Any()
    private var unpluggedBaselineHidIds: Set<Int>? = null

    fun readSnapshot(plugType: PlugType = PlugType.USB): UsbHardwareSecuritySnapshot {
        if (plugType == PlugType.WIRELESS) {
            return UsbHardwareSecuritySnapshot()
        }

        val currentExternalHids = readExternalHidDescriptors()

        if (plugType == PlugType.NONE) {
            synchronized(baselineLock) {
                unpluggedBaselineHidIds = currentExternalHids.mapTo(mutableSetOf()) { it.id }
            }
            return UsbHardwareSecuritySnapshot()
        }

        val usbDevices = readConnectedUsbDevices()
        val accessoryCount = runCatching {
            (usbManager?.accessoryList?.size ?: 0).coerceAtLeast(0)
        }.getOrDefault(0)

        val baseline = synchronized(baselineLock) { unpluggedBaselineHidIds }
        val suspiciousHidCount = classifySuspiciousHidCount(
            plugType = plugType,
            usbDevices = usbDevices,
            accessoryCount = accessoryCount,
            externalHids = currentExternalHids,
            unpluggedBaselineHidIds = baseline
        )

        return UsbHardwareSecuritySnapshot(
            connectedUsbHostOrDeviceCount = (usbDevices.size + accessoryCount).coerceAtLeast(0),
            externalHidInputCount = suspiciousHidCount
        )
    }

    private fun readConnectedUsbDevices(): List<UsbDeviceDescriptor> {
        return runCatching {
            val devices = usbManager?.deviceList?.values.orEmpty()
            devices.map { dev ->
                var hasHid = dev.deviceClass == UsbConstants.USB_CLASS_HID
                if (!hasHid) {
                    for (i in 0 until dev.interfaceCount) {
                        if (dev.getInterface(i).interfaceClass == UsbConstants.USB_CLASS_HID) {
                            hasHid = true
                            break
                        }
                    }
                }
                UsbDeviceDescriptor(
                    vendorId = dev.vendorId,
                    productId = dev.productId,
                    hasHidInterface = hasHid
                )
            }
        }.getOrDefault(emptyList())
    }

    private fun readExternalHidDescriptors(): List<ExternalHidDescriptor> {
        return runCatching {
            val ids = inputManager?.inputDeviceIds ?: IntArray(0)
            val result = mutableListOf<ExternalHidDescriptor>()
            for (id in ids) {
                val dev = inputManager?.getInputDevice(id) ?: continue
                if (!isExternalHardwareDevice(dev)) continue
                val sources = dev.sources
                val isKeyboard = (sources and InputDevice.SOURCE_KEYBOARD) == InputDevice.SOURCE_KEYBOARD &&
                    dev.keyboardType == InputDevice.KEYBOARD_TYPE_ALPHABETIC
                val isMouse = (sources and InputDevice.SOURCE_MOUSE) == InputDevice.SOURCE_MOUSE
                if (isKeyboard || isMouse) {
                    result.add(
                        ExternalHidDescriptor(
                            id = id,
                            vendorId = dev.vendorId,
                            productId = dev.productId,
                            isExternal = true
                        )
                    )
                }
            }
            result
        }.getOrDefault(emptyList())
    }

    private fun isExternalHardwareDevice(device: InputDevice): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            device.isExternal
        } else {
            // On API 26-28, built-in GPIO/keypad devices report vendorId == 0.
            !device.isVirtual && device.vendorId != 0
        }
    }

    companion object {
        /**
         * Determines how many external HID keyboards/mice look suspicious while wired-charging.
         *
         * Rules:
         * - Unplugged / wireless -> 0.
         * - An external HID matching a connected `UsbDevice` (vendorId + productId) is ALWAYS counted.
         * - An external HID that newly appeared AFTER the last unplugged baseline (such as an AOAP /
         *   ChoiCeJacking UHID injection or newly enumerated USB keyboard) is ALWAYS counted, while
         *   pre-existing Bluetooth keyboards/mice present before plug-in are ignored.
         * - On cold start (no unplugged baseline observed yet), non-USB-matched HIDs are only counted
         *   if an AOAP USB accessory is simultaneously active, preventing false alarms from already
         *   connected Bluetooth peripherals.
         */
        internal fun classifySuspiciousHidCount(
            plugType: PlugType,
            usbDevices: List<UsbDeviceDescriptor>,
            accessoryCount: Int,
            externalHids: List<ExternalHidDescriptor>,
            unpluggedBaselineHidIds: Set<Int>?
        ): Int {
            if (plugType == PlugType.NONE || plugType == PlugType.WIRELESS) return 0
            var count = 0
            for (hid in externalHids) {
                if (!hid.isExternal) continue
                val matchesUsbDevice = hid.vendorId != 0 && usbDevices.any { dev ->
                    dev.vendorId == hid.vendorId && dev.productId == hid.productId
                }
                val isNewSinceUnplugged = unpluggedBaselineHidIds != null && hid.id !in unpluggedBaselineHidIds
                val activeAccessoryWithoutBaseline = accessoryCount > 0 && unpluggedBaselineHidIds == null
                if (matchesUsbDevice || isNewSinceUnplugged || activeAccessoryWithoutBaseline) {
                    count++
                }
            }
            return count
        }
    }
}
