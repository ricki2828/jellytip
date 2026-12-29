package com.github.damontecres.wholphin.jellytip.iptv

import android.content.Context
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import android.net.NetworkCapabilities
import android.net.wifi.WifiManager
import android.os.SystemClock
import android.system.ErrnoException
import android.system.Os
import android.system.OsConstants
import android.system.StructPollfd
import com.github.damontecres.wholphin.util.WholphinDispatchers
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withContext
import java.io.FileDescriptor
import java.io.IOException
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
                    cm.allNetworks
                        .mapNotNull { n ->
                            val c = cm.getNetworkCapabilities(n)
                            if (c == null ||
                                !c.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN) ||
                                !c.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                            ) {
                                null
                            } else if (c.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)) {
                                "cable" to n
                            } else if (c.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) {
                                "wifi" to n
                            } else {
                                null
                            }
                        }.minByOrNull { it.first } // (both plugged in: Android uses the cable)
                        ?: return@withContext StreamMeter.Net()
                val router = routerMs(home.second, cm.getLinkProperties(home.second))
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

    /** One ping over [n] itself, not over the VPN. Null = could not ask, -1 = no answer within a second. */
    private fun routerMs(
        n: Network,
        lp: LinkProperties?,
    ): Int? {
        val gw =
            lp
                ?.routes
                ?.firstOrNull { r -> r.isDefaultRoute && r.gateway.let { it is Inet4Address && !it.isAnyLocalAddress } }
                ?.gateway ?: return null
        var fd: FileDescriptor? = null
        return try {
            fd = Os.socket(OsConstants.AF_INET, OsConstants.SOCK_DGRAM, OsConstants.IPPROTO_ICMP)
            n.bindSocket(fd)
            // echo request, sequence 1 (0x0800 + 0x0001 -> checksum 0xf7fe); the system fills in its own id and corrects the checksum
            val ping = byteArrayOf(8, 0, 0xf7.toByte(), 0xfe.toByte(), 0, 0, 0, 1)
            val t = SystemClock.elapsedRealtime()
            Os.sendto(fd, ping, 0, ping.size, 0, gw, 0)
            val poll =
                StructPollfd().apply {
                    this.fd = fd
                    events = OsConstants.POLLIN.toShort()
                }
            if (Os.poll(arrayOf(poll), ROUTER_TIMEOUT_MS) > 0) (SystemClock.elapsedRealtime() - t).toInt() else -1
        } catch (_: ErrnoException) {
            null
        } catch (_: IOException) {
            null
        } finally {
            fd?.let { runCatching { Os.close(it) } }
        }
    }

    private companion object {
        const val ROUTER_TIMEOUT_MS = 1_000
    }
}
