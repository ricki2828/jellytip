package com.github.damontecres.wholphin.jellytip.iptv

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.wifi.WifiManager
import android.os.SystemClock
import android.system.ErrnoException
import android.system.Os
import android.system.OsConstants
import android.system.StructPollfd
import com.github.damontecres.wholphin.jellytip.debug.JellytipTrace
import com.github.damontecres.wholphin.util.WholphinDispatchers
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withContext
import java.io.FileDescriptor
import java.io.IOException
import java.net.Inet4Address
import java.net.InetAddress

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
                val router = routerMs(cm, home.second)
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

    /** A VPN that carries the way to [gw] itself (an exit node, or the home network shared through it): a ping would not measure home. */
    @Suppress("DEPRECATION")
    private fun viaVpn(
        cm: ConnectivityManager,
        gw: InetAddress,
    ) = cm.allNetworks.any { n ->
        cm.getNetworkCapabilities(n)?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) == true &&
            cm.getLinkProperties(n)?.routes?.any { it.matches(gw) } != false
    }

    /** Why there is no router figure, once per app start and reason (no address). */
    private fun why(reason: String): Int? {
        if (told.add(reason)) JellytipTrace.log("iptv", "router delay: $reason")
        return null
    }

    /** One ping over [n]. Null = could not ask ([why]), -1 = no answer within a second. */
    private fun routerMs(
        cm: ConnectivityManager,
        n: Network,
    ): Int? {
        val gw =
            cm
                .getLinkProperties(n)
                ?.routes
                ?.firstOrNull { r -> r.isDefaultRoute && r.gateway.let { it is Inet4Address && !it.isAnyLocalAddress } }
                ?.gateway ?: return why("no router known")
        var socket: FileDescriptor? = null
        return try {
            val s = Os.socket(OsConstants.AF_INET, OsConstants.SOCK_DGRAM, OsConstants.IPPROTO_ICMP)
            socket = s
            try {
                n.bindSocket(s)
            } catch (e: IOException) {
                // Tailscale on the TV lets no app past it (seen 29-Dec). What it does not carry itself still goes straight to the router.
                if (viaVpn(cm, gw)) return why("the VPN carries the home network")
            }
            // echo request, sequence 1 (0x0800 + 0x0001 -> checksum 0xf7fe); the system fills in its own id and corrects the checksum
            val ping = byteArrayOf(8, 0, 0xf7.toByte(), 0xfe.toByte(), 0, 0, 0, 1)
            val t = SystemClock.elapsedRealtime()
            Os.sendto(s, ping, 0, ping.size, 0, gw, 0)
            val poll = StructPollfd()
            poll.fd = s
            poll.events = OsConstants.POLLIN.toShort()
            if (Os.poll(arrayOf(poll), ROUTER_TIMEOUT_MS) == 0) return -1
            val ms = (SystemClock.elapsedRealtime() - t).toInt()
            // (an error on the socket also ends the wait: only a real answer, type 0, counts)
            val answer = ByteArray(64)
            if (Os.read(s, answer, 0, answer.size) > 0 && answer[0].toInt() == 0) ms else why("other answer")
        } catch (e: Exception) {
            why("${e.javaClass.simpleName} ${(e as? ErrnoException ?: e.cause as? ErrnoException)?.errno ?: ""}")
        } finally {
            socket?.let { runCatching { Os.close(it) } }
        }
    }

    private val told = java.util.Collections.synchronizedSet(mutableSetOf<String>())

    private companion object {
        const val ROUTER_TIMEOUT_MS = 1_000
    }
}
