package com.voltlog.battery.monitor

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import android.telephony.SubscriptionManager
import android.telephony.TelephonyCallback
import android.telephony.TelephonyDisplayInfo
import android.telephony.TelephonyManager
import androidx.annotation.RequiresApi
import com.voltlog.battery.data.model.NetworkTransportType

/**
 * Lightweight, privacy-safe network transport monitor distinguishing Wi-Fi, 5G (NR / NSA / Advanced),
 * 4G/LTE, legacy cellular, and Offline states.
 *
 * Uses only `ACCESS_NETWORK_STATE` + Android 12+ `TelephonyCallback.DisplayInfoListener` (which
 * requires NO `READ_PHONE_STATE` permission on targetSdk >= 31). Automatically registers only while
 * active monitoring is running and releases immediately on [stop].
 */
class NetworkTypeMonitor(private val context: Context) {

    private val connectivityManager: ConnectivityManager? =
        context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
    private val telephonyManager: TelephonyManager? =
        context.getSystemService(Context.TELEPHONY_SERVICE) as? TelephonyManager

    private val lock = Any()
    private var registeredCallback: Any? = null
    private var registeredTelephonyManager: TelephonyManager? = null

    @Volatile
    private var activeCellularType: NetworkTransportType = NetworkTransportType.MOBILE_OTHER

    @Volatile
    private var hasReceivedDisplayInfo: Boolean = false

    fun start() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return
        synchronized(lock) {
            if (registeredCallback != null) return
            val baseTm = telephonyManager ?: return
            runCatching {
                // On Dual-SIM (eSIM + pSIM) devices, bind to the active mobile data subscription
                // so 5G/4G radio changes on SIM 2 are captured accurately.
                val dataSubId = SubscriptionManager.getDefaultDataSubscriptionId()
                val targetTm = if (dataSubId != SubscriptionManager.INVALID_SUBSCRIPTION_ID) {
                    baseTm.createForSubscriptionId(dataSubId)
                } else {
                    baseTm
                }
                val callback = DisplayInfoCallback { displayInfo ->
                    activeCellularType = mapDisplayInfo(
                        networkType = displayInfo.networkType,
                        overrideNetworkType = displayInfo.overrideNetworkType
                    )
                    hasReceivedDisplayInfo = true
                }
                targetTm.registerTelephonyCallback(context.mainExecutor, callback)
                registeredCallback = callback
                registeredTelephonyManager = targetTm
            }
        }
    }

    fun stop() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return
        synchronized(lock) {
            val cb = registeredCallback as? TelephonyCallback ?: return
            val tm = registeredTelephonyManager ?: telephonyManager
            registeredCallback = null
            registeredTelephonyManager = null
            hasReceivedDisplayInfo = false
            runCatching {
                tm?.unregisterTelephonyCallback(cb)
            }
        }
    }

    fun currentNetworkType(): NetworkTransportType {
        val cm = connectivityManager ?: return NetworkTransportType.UNKNOWN
        return runCatching {
            val active = cm.activeNetwork ?: return NetworkTransportType.OFFLINE
            val caps = cm.getNetworkCapabilities(active) ?: return NetworkTransportType.OFFLINE
            classifyCapabilities(caps)?.let { return it }

            // Handle active VPN tunnels (WireGuard, Tailscale, etc.) that omit underlying
            // TRANSPORT_WIFI / TRANSPORT_CELLULAR flags on activeNetwork by inspecting live
            // non-VPN internet networks.
            if (caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) {
                @Suppress("DEPRECATION")
                val nonVpnCaps = cm.allNetworks.mapNotNull { net ->
                    cm.getNetworkCapabilities(net)?.takeIf { c ->
                        !c.hasTransport(NetworkCapabilities.TRANSPORT_VPN) &&
                            c.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                    }
                }
                nonVpnCaps.firstOrNull { it.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) }
                    ?.let { return NetworkTransportType.WIFI }
                nonVpnCaps.firstOrNull { it.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) }
                    ?.let { return resolveActiveCellularType() }
            }

            if (!caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)) {
                NetworkTransportType.OFFLINE
            } else {
                NetworkTransportType.UNKNOWN
            }
        }.getOrDefault(NetworkTransportType.UNKNOWN)
    }

    private fun classifyCapabilities(caps: NetworkCapabilities): NetworkTransportType? {
        return when {
            caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> NetworkTransportType.WIFI
            caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> resolveActiveCellularType()
            else -> null
        }
    }

    private fun resolveActiveCellularType(): NetworkTransportType {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && hasReceivedDisplayInfo) {
            activeCellularType
        } else {
            NetworkTransportType.MOBILE_OTHER
        }
    }

    @RequiresApi(Build.VERSION_CODES.S)
    private class DisplayInfoCallback(
        private val onChanged: (TelephonyDisplayInfo) -> Unit
    ) : TelephonyCallback(), TelephonyCallback.DisplayInfoListener {
        override fun onDisplayInfoChanged(telephonyDisplayInfo: TelephonyDisplayInfo) {
            onChanged(telephonyDisplayInfo)
        }
    }

    companion object {
        // Explicit numeric constants mirror TelephonyDisplayInfo / TelephonyManager so mapping
        // stays pure and unit-testable on the JVM without Android framework stubs.
        internal const val NETWORK_TYPE_LTE = 13
        internal const val NETWORK_TYPE_NR = 20
        internal const val OVERRIDE_LTE_CA = 1
        internal const val OVERRIDE_LTE_ADVANCED_PRO = 2
        internal const val OVERRIDE_NR_NSA = 3
        internal const val OVERRIDE_NR_NSA_MMWAVE = 4
        internal const val OVERRIDE_NR_ADVANCED = 5

        internal fun mapDisplayInfo(
            networkType: Int,
            overrideNetworkType: Int
        ): NetworkTransportType {
            return when {
                overrideNetworkType == OVERRIDE_NR_NSA ||
                    overrideNetworkType == OVERRIDE_NR_NSA_MMWAVE ||
                    overrideNetworkType == OVERRIDE_NR_ADVANCED ||
                    networkType == NETWORK_TYPE_NR -> NetworkTransportType.MOBILE_5G

                overrideNetworkType == OVERRIDE_LTE_CA ||
                    overrideNetworkType == OVERRIDE_LTE_ADVANCED_PRO ||
                    networkType == NETWORK_TYPE_LTE -> NetworkTransportType.MOBILE_4G

                else -> NetworkTransportType.MOBILE_OTHER
            }
        }
    }
}
