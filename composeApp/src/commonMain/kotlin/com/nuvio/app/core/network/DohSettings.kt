package com.nuvio.app.core.network

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class DohProvider(
    val id: String,
    val label: String,
    val endpoint: String?,
    val bootstrapIps: List<String> = emptyList(),
) {
    SYSTEM("system", "System Default", null),
    GOOGLE("google", "Google (dns.google)", "https://dns.google/resolve", listOf("8.8.8.8", "8.8.4.4")),
    CLOUDFLARE("cloudflare", "Cloudflare (1.1.1.1)", "https://cloudflare-dns.com/dns-query", listOf("1.1.1.1", "1.0.0.1")),
    ADGUARD("adguard", "AdGuard (dns.adguard-dns.com)", "https://dns.adguard-dns.com/resolve", listOf("94.140.14.14", "94.140.15.15"));

    companion object {
        fun fromId(id: String?): DohProvider =
            entries.firstOrNull { it.id.equals(id, ignoreCase = true) } ?: SYSTEM
    }
}

internal expect object DohSettingsPlatform {
    fun loadProviderId(): String?
    fun saveProviderId(id: String)
}

object DohSettingsRepository {
    private val _provider = MutableStateFlow(DohProvider.SYSTEM)
    val provider: StateFlow<DohProvider> = _provider.asStateFlow()

    fun refreshFromStorage() {
        _provider.value = DohProvider.fromId(DohSettingsPlatform.loadProviderId())
    }

    fun setProvider(next: DohProvider) {
        DohSettingsPlatform.saveProviderId(next.id)
        _provider.value = next
    }
}
