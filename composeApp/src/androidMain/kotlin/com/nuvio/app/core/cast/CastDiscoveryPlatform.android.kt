package com.nuvio.app.core.cast

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.Build
import co.touchlab.kermit.Logger
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.net.Inet4Address
import java.util.concurrent.ConcurrentHashMap

internal actual object CastDiscoveryPlatform {
    private val log = Logger.withTag("CastDiscoveryAndroid")
    private val _discoveredDevices = MutableStateFlow<List<CastDevice>>(emptyList())
    actual val discoveredDevices: StateFlow<List<CastDevice>> = _discoveredDevices.asStateFlow()

    private var appContext: Context? = null
    private var nsdManager: NsdManager? = null
    private var discoveryListener: NsdManager.DiscoveryListener? = null
    private val devicesByServiceName = ConcurrentHashMap<String, CastDevice>()

    fun initialize(context: Context) {
        appContext = context.applicationContext
        CastMediaNotificationPlatform.initialize(context.applicationContext)
    }

    actual fun startDiscovery() {
        if (discoveryListener != null) return
        val context = appContext ?: return
        val manager = (context.getSystemService(Context.NSD_SERVICE) as? NsdManager)?.also {
            nsdManager = it
        } ?: return

        val listener = object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(regType: String) {
                log.d { "mDNS discovery started for $regType" }
            }

            override fun onServiceFound(serviceInfo: NsdServiceInfo) {
                if (serviceInfo.serviceType?.contains("_nuvio-cast") != true) return
                resolveService(manager, serviceInfo)
            }

            override fun onServiceLost(serviceInfo: NsdServiceInfo) {
                val name = serviceInfo.serviceName ?: return
                if (devicesByServiceName.remove(name) != null) {
                    _discoveredDevices.value = devicesByServiceName.values.toList()
                }
            }

            override fun onDiscoveryStopped(serviceType: String) {
                log.d { "mDNS discovery stopped" }
            }

            override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) {
                log.w { "mDNS startDiscoveryFailed: $errorCode" }
                stopDiscovery()
            }

            override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) {
                log.w { "mDNS stopDiscoveryFailed: $errorCode" }
            }
        }

        discoveryListener = listener
        runCatching {
            manager.discoverServices(NUVIO_CAST_SERVICE_TYPE, NsdManager.PROTOCOL_DNS_SD, listener)
        }.onFailure { error ->
            log.w(error) { "Failed to start NsdManager discovery" }
            discoveryListener = null
        }
    }

    actual fun stopDiscovery() {
        val listener = discoveryListener ?: return
        discoveryListener = null
        runCatching {
            nsdManager?.stopServiceDiscovery(listener)
        }
        devicesByServiceName.clear()
        _discoveredDevices.value = emptyList()
    }

    @Suppress("DEPRECATION")
    private fun resolveService(manager: NsdManager, serviceInfo: NsdServiceInfo) {
        val resolveListener = object : NsdManager.ResolveListener {
            override fun onResolveFailed(info: NsdServiceInfo, errorCode: Int) {
                log.d { "Resolve failed for ${info.serviceName}: $errorCode" }
            }

            override fun onServiceResolved(resolved: NsdServiceInfo) {
                val serviceName = resolved.serviceName ?: return
                val host = extractHost(resolved) ?: return
                val port = resolved.port
                if (port <= 0) return

                val accountHash = resolved.attributes["account"]?.decodeToString()?.trim().orEmpty()
                val friendlyName = resolved.attributes["name"]?.decodeToString()?.trim()
                    ?.takeIf { it.isNotEmpty() }
                    ?: serviceName
                if (accountHash.isEmpty()) return

                devicesByServiceName[serviceName] = CastDevice(
                    id = serviceName,
                    name = friendlyName,
                    host = host,
                    port = port,
                    accountHash = accountHash,
                )
                _discoveredDevices.value = devicesByServiceName.values.sortedBy { it.name.lowercase() }
            }
        }

        runCatching {
            manager.resolveService(serviceInfo, resolveListener)
        }.onFailure { error ->
            log.d(error) { "resolveService threw for ${serviceInfo.serviceName}" }
        }
    }

    @Suppress("DEPRECATION")
    private fun extractHost(resolved: NsdServiceInfo): String? {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            val v4 = resolved.hostAddresses.firstOrNull { it is Inet4Address }?.hostAddress
            if (!v4.isNullOrBlank()) return v4
            val any = resolved.hostAddresses.firstOrNull()?.hostAddress
            if (!any.isNullOrBlank()) return any
        }
        return resolved.host?.hostAddress?.takeIf { it.isNotBlank() }
    }
}
