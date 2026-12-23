package com.nuvio.app.core.network

import platform.Foundation.NSUserDefaults

internal actual object DohSettingsPlatform {
    private const val KEY_PROVIDER = "nuvio_doh_provider"

    actual fun loadProviderId(): String? =
        NSUserDefaults.standardUserDefaults.stringForKey(KEY_PROVIDER)

    actual fun saveProviderId(id: String) {
        NSUserDefaults.standardUserDefaults.setObject(id, forKey = KEY_PROVIDER)
    }
}
