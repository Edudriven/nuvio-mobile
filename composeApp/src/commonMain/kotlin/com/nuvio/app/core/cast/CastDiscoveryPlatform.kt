package com.nuvio.app.core.cast

import kotlinx.coroutines.flow.StateFlow

internal const val NUVIO_CAST_SERVICE_TYPE = "_nuvio-cast._tcp."

internal expect object CastDiscoveryPlatform {
    val discoveredDevices: StateFlow<List<CastDevice>>
    fun startDiscovery()
    fun stopDiscovery()
}
