package com.nuvio.app.core.cast

import co.touchlab.kermit.Logger
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.refTo
import kotlinx.cinterop.usePinned
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import platform.Foundation.NSData
import platform.Foundation.NSNetService
import platform.Foundation.NSNetServiceBrowser
import platform.Foundation.NSNetServiceBrowserDelegateProtocol
import platform.Foundation.NSNetServiceDelegateProtocol
import platform.Foundation.NSNumber
import platform.Foundation.NSRunLoop
import platform.Foundation.NSString
import platform.Foundation.NSUTF8StringEncoding
import platform.Foundation.create
import platform.darwin.NSObject
import platform.darwin.dispatch_async
import platform.darwin.dispatch_get_main_queue
import platform.posix.AF_INET
import platform.posix.INET_ADDRSTRLEN
import platform.posix.inet_ntop
import platform.posix.memcpy
import platform.posix.sockaddr_in
import platform.posix.sockaddr_storage

@OptIn(ExperimentalForeignApi::class)
internal actual object CastDiscoveryPlatform {
    private val log = Logger.withTag("CastDiscoveryIos")
    private val _discoveredDevices = MutableStateFlow<List<CastDevice>>(emptyList())
    actual val discoveredDevices: StateFlow<List<CastDevice>> = _discoveredDevices.asStateFlow()

    private var browser: NSNetServiceBrowser? = null
    private var browserDelegate: BrowserDelegate? = null
    private val activeServices = mutableMapOf<String, NSNetService>()
    private val serviceDelegates = mutableMapOf<String, ServiceDelegate>()
    private val devicesByKey = mutableMapOf<String, CastDevice>()

    actual fun startDiscovery() {
        dispatch_async(dispatch_get_main_queue()) {
            if (browser != null) return@dispatch_async
            val delegate = BrowserDelegate()
            val nsBrowser = NSNetServiceBrowser().apply {
                this.delegate = delegate
                scheduleInRunLoop(NSRunLoop.mainRunLoop, forMode = platform.Foundation.NSDefaultRunLoopMode)
                searchForServicesOfType("_nuvio-cast._tcp.", inDomain = "local.")
            }
            browserDelegate = delegate
            browser = nsBrowser
        }
    }

    actual fun stopDiscovery() {
        dispatch_async(dispatch_get_main_queue()) {
            browser?.stop()
            browser = null
            browserDelegate = null
            activeServices.values.forEach { it.stop() }
            activeServices.clear()
            serviceDelegates.clear()
            devicesByKey.clear()
            _discoveredDevices.value = emptyList()
        }
    }

    private class BrowserDelegate : NSObject(), NSNetServiceBrowserDelegateProtocol {
        override fun netServiceBrowser(
            browser: NSNetServiceBrowser,
            didFindService: NSNetService,
            moreComing: Boolean,
        ) {
            val key = didFindService.name
            val delegate = ServiceDelegate(key)
            activeServices[key] = didFindService
            serviceDelegates[key] = delegate
            didFindService.delegate = delegate
            didFindService.resolveWithTimeout(5.0)
        }

        override fun netServiceBrowser(
            browser: NSNetServiceBrowser,
            didRemoveService: NSNetService,
            moreComing: Boolean,
        ) {
            val key = didRemoveService.name
            activeServices.remove(key)?.stop()
            serviceDelegates.remove(key)
            if (devicesByKey.remove(key) != null) {
                _discoveredDevices.value = devicesByKey.values.sortedBy { it.name.lowercase() }
            }
        }

        override fun netServiceBrowser(
            browser: NSNetServiceBrowser,
            didNotSearch: Map<Any?, *>,
        ) {
            log.w { "Bonjour search failed: $didNotSearch" }
        }
    }

    private class ServiceDelegate(
        private val key: String,
    ) : NSObject(), NSNetServiceDelegateProtocol {
        override fun netServiceDidResolveAddress(sender: NSNetService) {
            val port = sender.port.toInt()
            if (port <= 0) return

            val host = extractIpv4Address(sender) ?: sender.hostName?.trimEnd('.') ?: return
            val txtData = sender.TXTRecordData() ?: return
            @Suppress("UNCHECKED_CAST")
            val txtMap = NSNetService.dictionaryFromTXTRecordData(txtData) as? Map<String, NSData> ?: return

            val accountHash = txtMap["account"]?.toUtf8String()?.trim().orEmpty()
            if (accountHash.isEmpty()) return
            val friendlyName = txtMap["name"]?.toUtf8String()?.trim()
                ?.takeIf { it.isNotEmpty() }
                ?: sender.name

            devicesByKey[key] = CastDevice(
                id = key,
                name = friendlyName,
                host = host,
                port = port,
                accountHash = accountHash,
            )
            _discoveredDevices.value = devicesByKey.values.sortedBy { it.name.lowercase() }
        }

        override fun netService(sender: NSNetService, didNotResolve: Map<Any?, *>) {
            log.d { "Bonjour resolve failed for $key: $didNotResolve" }
        }
    }

    private fun extractIpv4Address(service: NSNetService): String? {
        val addresses = service.addresses ?: return null
        for (item in addresses) {
            val data = item as? NSData ?: continue
            val len = data.length.toInt()
            if (len < 16) continue
            val bytes = ByteArray(len)
            bytes.usePinned { pinned ->
                memcpy(pinned.addressOf(0), data.bytes, data.length)
            }
            val addr = bytes.usePinned { pinned ->
                val storage = pinned.addressOf(0).reinterpret<sockaddr_storage>()
                if (storage.pointed.ss_family.toInt() == AF_INET) {
                    val sin = pinned.addressOf(0).reinterpret<sockaddr_in>()
                    val buf = ByteArray(INET_ADDRSTRLEN)
                    buf.usePinned { outPinned ->
                        inet_ntop(AF_INET, sin.pointed.sin_addr.ptr, outPinned.addressOf(0), INET_ADDRSTRLEN.toUInt())
                    }
                    buf.decodeToString().trimEnd('\u0000')
                } else {
                    null
                }
            }
            if (!addr.isNullOrBlank()) return addr
        }
        return null
    }

    private fun NSData.toUtf8String(): String? {
        return NSString.create(data = this, encoding = NSUTF8StringEncoding)?.toString()
    }
}
