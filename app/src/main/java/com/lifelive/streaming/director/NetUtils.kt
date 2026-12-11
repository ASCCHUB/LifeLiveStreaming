package com.lifelive.streaming.director

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.Build
import android.util.Log
import java.net.Inet4Address
import java.net.NetworkInterface

object NetUtils {
    const val SERVICE_TYPE = "_lifelive._tcp."

    /**
     * Best local IPv4 address for the camera phones to reach us:
     * Wi-Fi first, then the phone's own hotspot, then anything else on a private network.
     */
    fun localIpv4(): String? {
        val candidates = mutableListOf<Pair<String, String>>() // ifName to ip
        try {
            val ifaces = NetworkInterface.getNetworkInterfaces() ?: return null
            for (iface in ifaces.toList()) {
                if (!iface.isUp || iface.isLoopback) continue
                for (addr in iface.inetAddresses.toList()) {
                    if (addr is Inet4Address && !addr.isLoopbackAddress && addr.isSiteLocalAddress) {
                        candidates += iface.name to (addr.hostAddress ?: continue)
                    }
                }
            }
        } catch (t: Throwable) {
            Log.w("NetUtils", "interface scan failed", t)
        }
        fun rank(name: String): Int = when {
            name.startsWith("wlan") -> 0
            name.startsWith("swlan") || name.startsWith("ap") || name.startsWith("softap") -> 1
            name.startsWith("eth") -> 2
            name.startsWith("rmnet") || name.startsWith("ccmni") -> 9
            else -> 5
        }
        return candidates.minByOrNull { rank(it.first) }?.second
    }
}

/** Announces the director on the Wi-Fi so Android camera phones can find it automatically. */
class NsdAnnouncer(context: Context, private val port: Int) {
    private val nsd = context.getSystemService(Context.NSD_SERVICE) as NsdManager
    private var listener: NsdManager.RegistrationListener? = null

    fun register() {
        val info = NsdServiceInfo().apply {
            serviceName = "LifeLive ${Build.MODEL}".take(60)
            serviceType = NetUtils.SERVICE_TYPE
            port = this@NsdAnnouncer.port
        }
        val l = object : NsdManager.RegistrationListener {
            override fun onServiceRegistered(serviceInfo: NsdServiceInfo) {}
            override fun onRegistrationFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {
                Log.w("NsdAnnouncer", "registration failed $errorCode")
            }
            override fun onServiceUnregistered(serviceInfo: NsdServiceInfo) {}
            override fun onUnregistrationFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {}
        }
        listener = l
        try {
            nsd.registerService(info, NsdManager.PROTOCOL_DNS_SD, l)
        } catch (t: Throwable) {
            Log.w("NsdAnnouncer", "register failed", t)
            listener = null
        }
    }

    fun unregister() {
        val l = listener ?: return
        listener = null
        try { nsd.unregisterService(l) } catch (_: Throwable) {}
    }
}
