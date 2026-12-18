package com.voltlog.battery.monitor

import com.voltlog.battery.data.model.PlugType
import org.junit.Assert.assertEquals
import org.junit.Test

class UsbSecurityMonitorTest {

    @Test
    fun preexistingBluetoothHidInBaseline_doesNotTriggerFalsePositiveWhenPluggedIntoUsb() {
        val btKeyboard = ExternalHidDescriptor(id = 42, vendorId = 0x046D, productId = 0xB350, isExternal = true)
        val count = UsbSecurityMonitor.classifySuspiciousHidCount(
            plugType = PlugType.USB,
            usbDevices = emptyList(),
            accessoryCount = 0,
            externalHids = listOf(btKeyboard),
            unpluggedBaselineHidIds = setOf(42)
        )
        assertEquals(0, count)
    }

    @Test
    fun newlyAttachedHidAfterPlugIn_isFlaggedEvenOnAcPdPortForChoiceJacking() {
        val btKeyboard = ExternalHidDescriptor(id = 42, vendorId = 0x046D, productId = 0xB350, isExternal = true)
        val injectedHid = ExternalHidDescriptor(id = 99, vendorId = 0x1D6B, productId = 0x0104, isExternal = true)
        val count = UsbSecurityMonitor.classifySuspiciousHidCount(
            plugType = PlugType.AC,
            usbDevices = emptyList(),
            accessoryCount = 1,
            externalHids = listOf(btKeyboard, injectedHid),
            unpluggedBaselineHidIds = setOf(42)
        )
        assertEquals(1, count)
    }

    @Test
    fun usbVendorProductMatch_isFlaggedImmediatelyEvenWithoutUnpluggedBaseline() {
        val badUsbHid = ExternalHidDescriptor(id = 77, vendorId = 0x16C0, productId = 0x0486, isExternal = true)
        val btMouse = ExternalHidDescriptor(id = 88, vendorId = 0x046D, productId = 0xB023, isExternal = true)
        val usbDevice = UsbDeviceDescriptor(vendorId = 0x16C0, productId = 0x0486, hasHidInterface = true)

        val count = UsbSecurityMonitor.classifySuspiciousHidCount(
            plugType = PlugType.AC,
            usbDevices = listOf(usbDevice),
            accessoryCount = 0,
            externalHids = listOf(badUsbHid, btMouse),
            unpluggedBaselineHidIds = null
        )
        assertEquals(1, count)
    }

    @Test
    fun wirelessAndUnplugged_alwaysReturnZeroSuspiciousHids() {
        val hid = ExternalHidDescriptor(id = 55, vendorId = 0x1234, productId = 0x5678, isExternal = true)
        assertEquals(
            0,
            UsbSecurityMonitor.classifySuspiciousHidCount(
                plugType = PlugType.NONE,
                usbDevices = emptyList(),
                accessoryCount = 1,
                externalHids = listOf(hid),
                unpluggedBaselineHidIds = emptySet()
            )
        )
        assertEquals(
            0,
            UsbSecurityMonitor.classifySuspiciousHidCount(
                plugType = PlugType.WIRELESS,
                usbDevices = emptyList(),
                accessoryCount = 1,
                externalHids = listOf(hid),
                unpluggedBaselineHidIds = emptySet()
            )
        )
    }
}
