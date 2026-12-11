package com.lifelive.streaming.camera

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.net.wifi.WifiManager
import android.os.Handler
import android.os.Looper
import android.util.Log
import com.lifelive.streaming.director.NetUtils
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.ArrayDeque

data class FoundDirector(val name: String, val host: String, val port: Int) {
    val key: String get() = "$host:$port"
}

/**
 * Finds director phones on the same Wi-Fi (mDNS / DNS-SD), so Android camera phones can
 * connect without scanning a QR code.
 */
class DirectorDiscovery(context: Context) {
    private val appContext = context.applicationContext
    private val nsd = appContext.getSystemService(Context.NSD_SERVICE) as NsdManager
    private val main = Handler(Looper.getMainLooper())
    private val _found = MutableStateFlow<List<FoundDirector>>(emptyList())
    val found: StateFlow<List<FoundDirector>> = _found.asStateFlow()

    private var listener: NsdManager.DiscoveryListener? = null
    private var multicastLock: WifiManager.MulticastLock? = null
    private val resolveQueue = ArrayDeque<NsdServiceInfo>()
    private var resolving = false

    fun start() {
        if (listener != null) return
        try {
            val wifi = appContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
            multicastLock = wifi.createMulticastLock("lifelive-discovery").apply {
                setReferenceCounted(false)
                acquire()
            }
        } catch (_: Throwable) {}
        val l = object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(serviceType: String) {}
            override fun onDiscoveryStopped(serviceType: String) {}
            override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) {
                Log.w(TAG, "discovery failed $errorCode")
            }
            override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) {}
            override fun onServiceFound(serviceInfo: NsdServiceInfo) {
                main.post { enqueue(serviceInfo) }
            }
            override fun onServiceLost(serviceInfo: NsdServiceInfo) {
                main.post {
                    _found.value = _found.value.filterNot { it.name == serviceInfo.serviceName }
                }
            }
        }
        listener = l
        try {
            nsd.discoverServices(NetUtils.SERVICE_TYPE, NsdManager.PROTOCOL_DNS_SD, l)
        } catch (t: Throwable) {
            Log.w(TAG, "discoverServices failed", t)
            listener = null
        }
    }

    fun stop() {
        val l = listener ?: return
        listener = null
        try { nsd.stopServiceDiscovery(l) } catch (_: Throwable) {}
        try { multicastLock?.release() } catch (_: Throwable) {}
        multicastLock = null
        resolveQueue.clear()
        resolving = false
    }

    private fun enqueue(info: NsdServiceInfo) {
        resolveQueue.add(info)
        resolveNext()
    }

    @Suppress("DEPRECATION")
    private fun resolveNext() {
        if (resolving) return
        val next = resolveQueue.poll() ?: return
        resolving = true
        try {
            nsd.resolveService(next, object : NsdManager.ResolveListener {
                override fun onResolveFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {
                    main.post { resolving = false; resolveNext() }
                }

                override fun onServiceResolved(serviceInfo: NsdServiceInfo) {
                    val host = serviceInfo.host?.hostAddress
                    main.post {
                        if (host != null && !host.contains(':')) {
                            val d = FoundDirector(serviceInfo.serviceName, host, serviceInfo.port)
                            _found.value = (_found.value.filterNot { it.key == d.key || it.name == d.name } + d)
                        }
                        resolving = false
                        resolveNext()
                    }
                }
            })
        } catch (t: Throwable) {
            resolving = false
        }
    }

    companion object {
        private const val TAG = "DirectorDiscovery"
    }
}
