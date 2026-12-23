package com.nuvio.app.core.network

import android.content.Context
import android.content.SharedPreferences
import okhttp3.Dns
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.net.Inet4Address
import java.net.InetAddress
import java.net.URI
import java.net.URLEncoder
import java.net.UnknownHostException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

internal actual object DohSettingsPlatform {
    private const val PREFS_NAME = "nuvio_doh_dns_prefs"
    private const val KEY_PROVIDER = "doh_provider"

    private var preferences: SharedPreferences? = null

    fun initialize(context: Context) {
        preferences = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val saved = loadProviderId()
        DohDnsResolver.applyProvider(DohProvider.fromId(saved))
        DohSettingsRepository.refreshFromStorage()
    }

    actual fun loadProviderId(): String? = preferences?.getString(KEY_PROVIDER, DohProvider.SYSTEM.id)

    actual fun saveProviderId(id: String) {
        preferences?.edit()?.putString(KEY_PROVIDER, id)?.apply()
        DohDnsResolver.applyProvider(DohProvider.fromId(id))
    }
}

object DohDnsResolver : Dns {
    private data class CacheEntry(val addresses: List<InetAddress>, val expiresAtMs: Long)

    private val activeProvider = AtomicReference(DohProvider.SYSTEM)
    private val cache = ConcurrentHashMap<String, CacheEntry>()

    private val bootstrapDns = Dns { hostname ->
        val matching = DohProvider.entries.firstOrNull { provider ->
            provider.endpoint != null && hostname.equals(URI(provider.endpoint).host, ignoreCase = true)
        }
        if (matching != null && matching.bootstrapIps.isNotEmpty()) {
            matching.bootstrapIps.map { InetAddress.getByName(it) }
        } else {
            Dns.SYSTEM.lookup(hostname)
        }
    }

    private val dohClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .dns(bootstrapDns)
            .connectTimeout(5, TimeUnit.SECONDS)
            .readTimeout(5, TimeUnit.SECONDS)
            .build()
    }

    internal fun applyProvider(provider: DohProvider) {
        activeProvider.set(provider)
        cache.clear()
    }

    override fun lookup(hostname: String): List<InetAddress> {
        val provider = activeProvider.get()
        if (provider == DohProvider.SYSTEM || provider.endpoint == null || isIpOrLocal(hostname)) {
            return systemIpv4First(hostname)
        }

        val key = "${provider.id}:$hostname"
        val now = System.currentTimeMillis()
        cache[key]?.takeIf { it.expiresAtMs > now }?.let { return it.addresses }

        val resolved = runCatching { queryDoh(provider.endpoint, hostname) }.getOrNull()
        if (!resolved.isNullOrEmpty()) {
            cache[key] = CacheEntry(resolved, now + 120_000L)
            return resolved
        }
        return systemIpv4First(hostname)
    }

    private fun queryDoh(endpoint: String, hostname: String): List<InetAddress> {
        val url = "$endpoint?name=${URLEncoder.encode(hostname, "UTF-8")}&type=A"
        val request = Request.Builder()
            .url(url)
            .header("Accept", "application/dns-json")
            .build()
        dohClient.newCall(request).execute().use { response ->
            if (!response.isSuccessful) return emptyList()
            val body = response.body?.string().orEmpty()
            val answers = JSONObject(body).optJSONArray("Answer") ?: return emptyList()
            val addresses = mutableListOf<InetAddress>()
            for (i in 0 until answers.length()) {
                val item = answers.optJSONObject(i) ?: continue
                if (item.optInt("type") == 1) {
                    val ip = item.optString("data").trim()
                    if (ip.isNotBlank()) {
                        runCatching { InetAddress.getByName(ip) }.getOrNull()?.let(addresses::add)
                    }
                }
            }
            return addresses
        }
    }

    private fun systemIpv4First(hostname: String): List<InetAddress> {
        val all = Dns.SYSTEM.lookup(hostname)
        if (all.isEmpty()) throw UnknownHostException(hostname)
        val ipv4 = all.filterIsInstance<Inet4Address>()
        val other = all.filterNot { it is Inet4Address }
        return ipv4 + other
    }

    private fun isIpOrLocal(host: String): Boolean {
        if (host.equals("localhost", ignoreCase = true) || host.endsWith(".local", ignoreCase = true)) return true
        return host.all { it.isDigit() || it == '.' || it == ':' }
    }
}
