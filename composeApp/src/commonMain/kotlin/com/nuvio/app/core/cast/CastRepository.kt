package com.nuvio.app.core.cast

import co.touchlab.kermit.Logger
import com.nuvio.app.core.auth.AuthRepository
import com.nuvio.app.core.auth.AuthState
import com.nuvio.app.core.network.createApiHttpClient
import com.nuvio.app.core.sync.AppForegroundMonitor
import com.nuvio.app.core.sync.AppVisibility
import com.nuvio.app.features.profiles.ProfileRepository
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.contentType
import io.ktor.http.isSuccess
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

object CastRepository {
    private val log = Logger.withTag("CastRepository")
    private val exceptionHandler = CoroutineExceptionHandler { _, throwable ->
        log.e(throwable) { "Uncaught CastRepository error" }
    }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default + exceptionHandler)
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }
    private val httpClient by lazy { createApiHttpClient() }

    private var started = false
    private var statusPollJob: Job? = null
    private var notificationDismissedByUser = false

    val availableDevices: StateFlow<List<CastDevice>> = combine(
        CastDiscoveryPlatform.discoveredDevices,
        AuthRepository.state,
    ) { devices, auth ->
        val accountHash = currentAccountHash(auth) ?: return@combine emptyList()
        devices.filter { it.accountHash.equals(accountHash, ignoreCase = true) }
    }.stateIn(scope, SharingStarted.Eagerly, emptyList())

    private val _connectedDevice = MutableStateFlow<CastDevice?>(null)
    val connectedDevice: StateFlow<CastDevice?> = _connectedDevice.asStateFlow()

    private val _playbackStatus = MutableStateFlow<CastPlaybackStatus?>(null)
    val playbackStatus: StateFlow<CastPlaybackStatus?> = _playbackStatus.asStateFlow()

    private val _isSending = MutableStateFlow(false)
    val isSending: StateFlow<Boolean> = _isSending.asStateFlow()

    private val _lastError = MutableStateFlow<String?>(null)
    val lastError: StateFlow<String?> = _lastError.asStateFlow()

    private val _deviceStatuses = MutableStateFlow<Map<String, CastPlaybackStatus>>(emptyMap())
    val deviceStatuses: StateFlow<Map<String, CastPlaybackStatus>> = _deviceStatuses.asStateFlow()

    private val _openRemoteRequestNonce = MutableStateFlow(0)
    val openRemoteRequestNonce: StateFlow<Int> = _openRemoteRequestNonce.asStateFlow()

    fun requestOpenRemote() {
        _openRemoteRequestNonce.value += 1
    }

    fun ensureStarted() {
        if (started) return
        started = true
        scope.launch {
            try {
                AuthRepository.state.collect { auth ->
                    val hash = currentAccountHash(auth)
                    if (hash != null) {
                        CastDiscoveryPlatform.startDiscovery()
                    } else {
                        CastDiscoveryPlatform.stopDiscovery()
                        disconnect()
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                log.e(t) { "CastRepository ensureStarted loop failed" }
            }
        }
        scope.launch {
            combine(_connectedDevice, _playbackStatus) { device, status ->
                device to status
            }.collect { (device, status) ->
                if (device != null && status?.isActive == true && !notificationDismissedByUser) {
                    CastMediaNotificationPlatform.update(
                        deviceName = device.name,
                        status = status,
                        onPlay = { scope.launch { play() } },
                        onPause = { scope.launch { pause() } },
                        onSeekTo = { pos -> scope.launch { seekTo(pos) } },
                        onSeekBy = { delta -> scope.launch { seekBy(delta) } },
                        onUserDismissed = { notificationDismissedByUser = true },
                    )
                } else {
                    CastMediaNotificationPlatform.clear()
                }
            }
        }
        scope.launch {
            AppForegroundMonitor.events().collect { visibility ->
                if (visibility == AppVisibility.Foreground) {
                    notificationDismissedByUser = false
                    refreshDeviceStatuses()
                    val device = _connectedDevice.value
                    val status = _playbackStatus.value
                    if (device != null && status?.isActive == true) {
                        CastMediaNotificationPlatform.update(
                            deviceName = device.name,
                            status = status,
                            onPlay = { scope.launch { play() } },
                            onPause = { scope.launch { pause() } },
                            onSeekTo = { pos -> scope.launch { seekTo(pos) } },
                            onSeekBy = { delta -> scope.launch { seekBy(delta) } },
                            onUserDismissed = { notificationDismissedByUser = true },
                        )
                    }
                }
            }
        }
    }

    fun clearError() {
        _lastError.value = null
    }

    suspend fun playOnTv(device: CastDevice, request: CastPlayRequest): Result<Unit> {
        val accountHash = currentAccountHash(AuthRepository.state.value)
            ?: return Result.failure(IllegalStateException("Sign in to cast to your TV."))
        if (!device.accountHash.equals(accountHash, ignoreCase = true)) {
            return Result.failure(IllegalStateException("TV is signed into a different account."))
        }

        _isSending.value = true
        _lastError.value = null
        val effectiveRequest = if (request.profileId != null) {
            request
        } else {
            request.copy(profileId = ProfileRepository.activeProfileId)
        }
        return runCatching {
            val response = httpClient.post("http://${device.host}:${device.port}/play") {
                header("X-Nuvio-Account-Hash", accountHash)
                contentType(ContentType.Application.Json)
                setBody(json.encodeToString(effectiveRequest))
            }
            if (!response.status.isSuccess()) {
                throw IllegalStateException("TV rejected cast (${response.status.value})")
            }
            _connectedDevice.value = device
            notificationDismissedByUser = false
            _playbackStatus.value = CastPlaybackStatus(
                deviceName = device.name,
                isActive = true,
                isPlaying = true,
                title = request.contentName?.takeIf { it.isNotBlank() } ?: request.title,
                subtitle = request.episodeTitle,
                poster = request.poster,
                positionMs = request.positionMs,
                durationMs = 0L,
                contentId = request.contentId,
                contentType = request.contentType,
                season = request.season,
                episode = request.episode,
            )
            startStatusPolling(device, accountHash)
        }.onFailure { error ->
            log.w(error) { "playOnTv failed for ${device.name}" }
            _lastError.value = error.message ?: "Failed to cast to ${device.name}"
        }.also {
            _isSending.value = false
        }
    }

    suspend fun refreshDeviceStatuses() {
        val accountHash = currentAccountHash(AuthRepository.state.value) ?: return
        val currentDevices = availableDevices.value
        if (currentDevices.isEmpty()) {
            _deviceStatuses.value = emptyMap()
            return
        }
        val updated = mutableMapOf<String, CastPlaybackStatus>()
        for (device in currentDevices) {
            runCatching { fetchStatus(device, accountHash) }
                .onSuccess { status ->
                    updated[device.id] = status
                    if (_connectedDevice.value == null && status.isActive) {
                        _connectedDevice.value = device
                        _playbackStatus.value = status
                        startStatusPolling(device, accountHash)
                    }
                }
        }
        _deviceStatuses.value = updated
    }

    suspend fun connectToDevice(device: CastDevice): Result<CastPlaybackStatus> {
        val accountHash = currentAccountHash(AuthRepository.state.value)
            ?: return Result.failure(IllegalStateException("Sign in first."))
        return runCatching {
            val status = fetchStatus(device, accountHash)
            _connectedDevice.value = device
            notificationDismissedByUser = false
            _playbackStatus.value = status
            startStatusPolling(device, accountHash)
            status
        }
    }

    fun disconnect() {
        statusPollJob?.cancel()
        statusPollJob = null
        notificationDismissedByUser = false
        _connectedDevice.value = null
        _playbackStatus.value = null
        CastMediaNotificationPlatform.clear()
    }

    suspend fun togglePlayPause() = sendControl(CastControlRequest(action = "toggle"))

    suspend fun play() = sendControl(CastControlRequest(action = "play"))

    suspend fun pause() = sendControl(CastControlRequest(action = "pause"))

    suspend fun seekTo(positionMs: Long) =
        sendControl(CastControlRequest(action = "seek_to", positionMs = positionMs.coerceAtLeast(0L)))

    suspend fun seekBy(deltaMs: Long) =
        sendControl(CastControlRequest(action = "seek_by", deltaMs = deltaMs))

    suspend fun stop() {
        sendControl(CastControlRequest(action = "stop"))
        disconnect()
    }

    private suspend fun sendControl(control: CastControlRequest) {
        val device = _connectedDevice.value ?: return
        val accountHash = currentAccountHash(AuthRepository.state.value) ?: return
        runCatching {
            val response = httpClient.post("http://${device.host}:${device.port}/control") {
                header("X-Nuvio-Account-Hash", accountHash)
                contentType(ContentType.Application.Json)
                setBody(json.encodeToString(control))
            }
            if (response.status.isSuccess()) {
                val updated = json.decodeFromString<CastPlaybackStatus>(response.bodyAsText())
                _playbackStatus.value = updated
            }
        }.onFailure { error ->
            log.w(error) { "sendControl(${control.action}) failed" }
        }
    }

    private fun startStatusPolling(device: CastDevice, accountHash: String) {
        statusPollJob?.cancel()
        statusPollJob = scope.launch {
            var consecutiveFailures = 0
            while (isActive && _connectedDevice.value?.id == device.id) {
                delay(1500L)
                runCatching {
                    fetchStatus(device, accountHash)
                }.onSuccess { status ->
                    consecutiveFailures = 0
                    _playbackStatus.value = status
                }.onFailure {
                    consecutiveFailures++
                    if (consecutiveFailures >= 5) {
                        disconnect()
                    }
                }
            }
        }
    }

    private suspend fun fetchStatus(device: CastDevice, accountHash: String): CastPlaybackStatus {
        val response = httpClient.get("http://${device.host}:${device.port}/status") {
            header("X-Nuvio-Account-Hash", accountHash)
        }
        if (!response.status.isSuccess()) {
            throw IllegalStateException("Status failed (${response.status.value})")
        }
        return json.decodeFromString<CastPlaybackStatus>(response.bodyAsText())
    }

    private fun currentAccountHash(auth: AuthState): String? {
        val authenticated = auth as? AuthState.Authenticated ?: return null
        if (authenticated.isAnonymous) return null
        return castAccountHash(authenticated.userId)
    }
}
