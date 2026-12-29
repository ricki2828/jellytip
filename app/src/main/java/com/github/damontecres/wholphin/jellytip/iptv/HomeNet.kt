package com.github.damontecres.wholphin.jellytip.iptv

import android.content.Context
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.NetworkCapabilities
import android.net.wifi.WifiManager
import android.os.SystemClock
import com.github.damontecres.wholphin.util.WholphinDispatchers
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withContext
import java.net.Inet4Address

/**
 * The first metres of the way: Wi-Fi strength and speed, and the delay to the router. No network name, no address is read out.
 * Tailscale on the TV is the active network, so the real one is looked up behind it.
 */
class HomeNet(
    private val context: Context,
) {
    suspend fun read(): StreamMeter.Net =
        withContext(WholphinDispatchers.IO) {
            try {
                val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager

                @Suppress("DEPRECATION")
                val home =
                    cm.allNetworks.firstNotNullOfOrNull { n ->
                        val c = cm.getNetworkCapabilities(n)
                        if (c == null || !c.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN)) {
                            null
                        } else if (c.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)) {
                            "cable" to n
                        } else if (c.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) {
                            "wifi" to n
                        } else {
                            null
                        }
                    } ?: return@withContext StreamMeter.Net()
                val router = routerMs(cm.getLinkProperties(home.second))
                if (home.first != "wifi") return@withContext StreamMeter.Net(home.first, routerMs = router)
                val wm = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager

                @Suppress("DEPRECATION")
                val w = wm.connectionInfo
                StreamMeter.Net(
                    kind = "wifi",
                    rssi = w?.rssi?.takeIf { it in -126..0 },
                    linkMbps = w?.linkSpeed?.takeIf { it > 0 },
                    mhz = w?.frequency?.takeIf { it > 0 },
                    routerMs = router,
                )
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                StreamMeter.Net()
            }
        }

    private fun routerMs(lp: LinkProperties?): Int? {
        val gw = lp?.routes?.firstOrNull { it.isDefaultRoute && it.gateway is Inet4Address && !it.gateway!!.isAnyLocalAddress }?.gateway ?: return null
        val t = SystemClock.elapsedRealtime()
        return if (gw.isReachable(ROUTER_TIMEOUT_MS)) (SystemClock.elapsedRealtime() - t).toInt() else -1
    }

    private companion object {
        const val ROUTER_TIMEOUT_MS = 1_000
    }
}
