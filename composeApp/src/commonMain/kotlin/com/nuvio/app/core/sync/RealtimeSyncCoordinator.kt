package com.nuvio.app.core.sync

import co.touchlab.kermit.Logger
import com.nuvio.app.core.auth.AuthRepository
import com.nuvio.app.core.auth.AuthState
import com.nuvio.app.core.build.AppFeaturePolicy
import com.nuvio.app.core.network.SupabaseProvider
import com.nuvio.app.features.addons.AddonRepository
import com.nuvio.app.features.collection.CollectionSyncService
import com.nuvio.app.features.home.HomeCatalogSettingsSyncService
import com.nuvio.app.features.library.LibraryRepository
import com.nuvio.app.features.plugins.PluginRepository
import com.nuvio.app.features.profiles.ProfileRepository
import com.nuvio.app.features.watched.WatchedRepository
import com.nuvio.app.features.watchprogress.WatchProgressRepository
import io.github.jan.supabase.realtime.RealtimeChannel
import io.github.jan.supabase.realtime.broadcastFlow
import io.github.jan.supabase.realtime.channel
import io.github.jan.supabase.realtime.realtime
import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.atomicfu.locks.synchronized
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlin.random.Random

internal enum class RealtimeSyncScope(val wireName: String) {
    ADDONS("addons"),
    PLUGINS("plugins"),
    LIBRARY("library"),
    WATCH_PROGRESS("watch_progress"),
    WATCHED_ITEMS("watched_items"),
    PROFILES("profiles"),
    PROFILE_SETTINGS("profile_settings"),
    COLLECTIONS("collections"),
    HOME_CATALOG_SETTINGS("home_catalog_settings"),
    ALL("all"),
    ;

    companion object {
        fun fromWireName(raw: String?): RealtimeSyncScope? =
            entries.firstOrNull { it.wireName == raw }
    }
}

private const val REALTIME_SYNC_EVENT = "sync_changed"
private const val REALTIME_DEBOUNCE_MS = 450L

internal object RealtimeSyncCoordinator {
    private val log = Logger.withTag("RealtimeSync")
    private val exceptionHandler = CoroutineExceptionHandler { _, throwable ->
        log.e(throwable) { "Uncaught realtime sync error" }
    }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default + exceptionHandler)
    private val lock = SynchronizedObject()
    private val localSenderId = buildString {
        repeat(12) { append(Random.nextInt(0, 36).toString(36)) }
    }

    private var started = false
    private var activeUserId: String? = null
    private var activeChannel: RealtimeChannel? = null
    private var listenJob: Job? = null
    private val debounceJobs = mutableMapOf<Pair<RealtimeSyncScope, Int?>, Job>()

    fun ensureStarted() {
        synchronized(lock) {
            if (started) return
            started = true
        }

        val visibilityFlow = AppForegroundMonitor.events()
        var currentVisibility = AppVisibility.Foreground

        scope.launch {
            visibilityFlow
                .flowOn(Dispatchers.Main.immediate)
                .collect { visibility ->
                    currentVisibility = visibility
                    val auth = AuthRepository.state.value
                    val userId = (auth as? AuthState.Authenticated)
                        ?.takeIf { !it.isAnonymous }
                        ?.userId
                    updateSubscription(userId = userId, isForeground = visibility == AppVisibility.Foreground)
                }
        }

        scope.launch {
            AuthRepository.state
                .collectLatest { auth ->
                    val userId = (auth as? AuthState.Authenticated)
                        ?.takeIf { !it.isAnonymous }
                        ?.userId
                    updateSubscription(
                        userId = userId,
                        isForeground = currentVisibility == AppVisibility.Foreground,
                    )
                }
        }
    }

    fun notifyPushed(syncScope: RealtimeSyncScope, profileId: Int? = null) {
        val channel = synchronized(lock) { activeChannel } ?: return
        if (channel.status.value != RealtimeChannel.Status.SUBSCRIBED) return

        val payload = buildJsonObject {
            put("scope", JsonPrimitive(syncScope.wireName))
            if (profileId != null) {
                put("profileId", JsonPrimitive(profileId))
            }
            put("sender", JsonPrimitive(localSenderId))
        }

        scope.launch {
            runCatching {
                channel.broadcast(REALTIME_SYNC_EVENT, payload)
            }.onFailure { error ->
                if (error is CancellationException) throw error
                log.d { "Realtime broadcast failed for ${syncScope.wireName}: ${error.message}" }
            }
        }
    }

    private suspend fun updateSubscription(userId: String?, isForeground: Boolean) {
        val targetUserId = if (isForeground) userId else null
        val previousToClose: Pair<RealtimeChannel?, Job?>? = synchronized(lock) {
            if (activeUserId == targetUserId) {
                null
            } else {
                val oldChannel = activeChannel
                val oldJob = listenJob
                activeUserId = targetUserId
                activeChannel = null
                listenJob = null
                debounceJobs.values.forEach { it.cancel() }
                debounceJobs.clear()
                oldChannel to oldJob
            }
        }

        if (previousToClose != null) {
            previousToClose.second?.cancel()
            runCatching { previousToClose.first?.unsubscribe() }
            runCatching {
                previousToClose.first?.let { SupabaseProvider.client.realtime.removeChannel(it) }
            }
        }

        if (targetUserId == null) return

        runCatching {
            val channel = SupabaseProvider.client.channel("nuvio-sync:$targetUserId") {
                broadcast {
                    receiveOwnBroadcasts = false
                    acknowledgeBroadcasts = false
                }
            }
            val job = scope.launch {
                try {
                    channel.broadcastFlow<JsonObject>(REALTIME_SYNC_EVENT).collect { payload ->
                        handleIncomingPayload(payload)
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (t: Throwable) {
                    log.w(t) { "Realtime broadcastFlow error" }
                }
            }
            synchronized(lock) {
                if (activeUserId != targetUserId) {
                    job.cancel()
                    return@runCatching
                }
                activeChannel = channel
                listenJob = job
            }
            channel.subscribe(blockUntilSubscribed = false)
            log.i { "Subscribed to realtime sync channel for user=$targetUserId" }
        }.onFailure { error ->
            if (error is CancellationException) throw error
            log.w(error) { "Failed to subscribe to realtime sync channel" }
        }
    }

    private fun handleIncomingPayload(payload: JsonObject) {
        val sender = payload["sender"]?.jsonPrimitive?.contentOrNull
        if (sender == localSenderId) return

        val syncScope = RealtimeSyncScope.fromWireName(
            payload["scope"]?.jsonPrimitive?.contentOrNull,
        ) ?: return
        val profileId = payload["profileId"]?.jsonPrimitive?.intOrNull

        val key = syncScope to profileId
        synchronized(lock) {
            debounceJobs.remove(key)?.cancel()
            debounceJobs[key] = scope.launch {
                delay(REALTIME_DEBOUNCE_MS)
                pullScope(syncScope = syncScope, profileId = profileId)
            }
        }
    }

    private suspend fun pullScope(syncScope: RealtimeSyncScope, profileId: Int?) {
        val auth = AuthRepository.state.value
        if (auth !is AuthState.Authenticated || auth.isAnonymous) return
        val activeProfile = ProfileRepository.activeProfileId
        val activeProfileModel = ProfileRepository.state.value.activeProfile
        val mirrorsPrimaryAddons = syncScope == RealtimeSyncScope.ADDONS &&
            profileId == 1 &&
            activeProfileModel != null &&
            activeProfileModel.profileIndex != 1 &&
            activeProfileModel.usesPrimaryAddons
        val mirrorsPrimaryPlugins = syncScope == RealtimeSyncScope.PLUGINS &&
            profileId == 1 &&
            activeProfileModel != null &&
            activeProfileModel.profileIndex != 1 &&
            activeProfileModel.usesPrimaryPlugins
        if (
            profileId != null &&
            profileId != activeProfile &&
            syncScope != RealtimeSyncScope.PROFILES &&
            !mirrorsPrimaryAddons &&
            !mirrorsPrimaryPlugins
        ) {
            return
        }
        val targetProfileId = profileId ?: activeProfile

        log.d { "Realtime pull triggered scope=${syncScope.wireName} profile=$targetProfileId" }
        runCatching {
            when (syncScope) {
                RealtimeSyncScope.ADDONS -> AddonRepository.pullFromServer(targetProfileId)
                RealtimeSyncScope.PLUGINS -> if (AppFeaturePolicy.pluginsEnabled) {
                    PluginRepository.pullFromServer(targetProfileId)
                }
                RealtimeSyncScope.LIBRARY -> LibraryRepository.pullFromServer(targetProfileId)
                RealtimeSyncScope.WATCH_PROGRESS -> WatchProgressRepository.pullFromServer(targetProfileId)
                RealtimeSyncScope.WATCHED_ITEMS -> WatchedRepository.pullFromServer(targetProfileId)
                RealtimeSyncScope.PROFILES -> {
                    ProfileRepository.pullProfiles()
                    ProfileRepository.pullProfileLocks()
                }
                RealtimeSyncScope.PROFILE_SETTINGS -> ProfileSettingsSync.pull(targetProfileId)
                RealtimeSyncScope.COLLECTIONS -> CollectionSyncService.pullFromServer(targetProfileId)
                RealtimeSyncScope.HOME_CATALOG_SETTINGS -> HomeCatalogSettingsSyncService.pullFromServer(targetProfileId)
                RealtimeSyncScope.ALL -> SyncManager.pullAllForProfile(targetProfileId)
            }
        }.onFailure { error ->
            if (error is CancellationException) throw error
            log.w(error) { "Realtime pull failed for ${syncScope.wireName}" }
        }
    }
}
