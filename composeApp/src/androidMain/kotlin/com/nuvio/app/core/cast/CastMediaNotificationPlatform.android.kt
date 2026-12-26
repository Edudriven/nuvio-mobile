package com.nuvio.app.core.cast

import android.Manifest
import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadata
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import com.nuvio.app.R
import com.nuvio.app.core.build.AppFeaturePolicy
import java.io.ByteArrayOutputStream
import java.lang.ref.WeakReference
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger

private const val LEGACY_CAST_MEDIA_CHANNEL_ID = "nuvio_tv_cast_controls"
private const val CAST_MEDIA_CHANNEL_ID = "nuvio_tv_cast_controls_v2"
private const val CAST_SESSION_TAG = "NuvioTvCastSession"
private const val CAST_POST_NOTIFICATIONS_REQUEST_CODE = 4209
private const val EXTRA_OPEN_CAST_REMOTE = "com.nuvio.app.cast.OPEN_REMOTE"
private const val SEEK_INTERVAL_MS = 10_000L
private const val MAX_ARTWORK_BYTES = 8 * 1024 * 1024

private const val ACTION_CAST_PLAY = "com.nuvio.app.cast.ACTION_PLAY"
private const val ACTION_CAST_PAUSE = "com.nuvio.app.cast.ACTION_PAUSE"
private const val ACTION_CAST_REWIND = "com.nuvio.app.cast.ACTION_REWIND"
private const val ACTION_CAST_FORWARD = "com.nuvio.app.cast.ACTION_FORWARD"
private const val ACTION_CAST_DISMISSED = "com.nuvio.app.cast.ACTION_DISMISSED"
private const val ACTION_OPEN_CAST_REMOTE = "com.nuvio.app.cast.ACTION_OPEN_REMOTE"

private data class CastNotificationSnapshotKey(
    val deviceName: String,
    val title: String,
    val subtitle: String?,
    val isPlaying: Boolean,
    val artworkUrl: String?,
    val hasArtwork: Boolean,
)

internal actual object CastMediaNotificationPlatform {
    private var appContext: Context? = null
    private var activityRef: WeakReference<Activity>? = null
    private var permissionRequested = false
    private val mainHandler = Handler(Looper.getMainLooper())
    private val artworkExecutor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "NuvioCastArtwork").apply { isDaemon = true }
    }
    private val artworkGeneration = AtomicInteger(0)

    private var mediaSession: MediaSession? = null
    private var currentOnPlay: (() -> Unit)? = null
    private var currentOnPause: (() -> Unit)? = null
    private var currentOnSeekTo: ((Long) -> Unit)? = null
    private var currentOnSeekBy: ((Long) -> Unit)? = null
    private var currentOnDismissed: (() -> Unit)? = null

    private var lastArtworkUrl: String? = null
    private var cachedArtwork: Bitmap? = null
    private var lastDeviceName: String = ""
    private var lastStatus: CastPlaybackStatus? = null
    private var lastNotificationKey: CastNotificationSnapshotKey? = null
    private var lastMetadataKey: Triple<String, String, Long>? = null

    fun initialize(context: Context) {
        appContext = context.applicationContext
        createChannel(context.applicationContext)
    }

    fun bindActivity(activity: Activity) {
        activityRef = WeakReference(activity)
    }

    fun unbindActivity(activity: Activity) {
        if (activityRef?.get() === activity) {
            activityRef = null
        }
    }

    fun handleIntent(intent: Intent?) {
        if (intent == null) return
        val shouldOpen = intent.action == ACTION_OPEN_CAST_REMOTE ||
            intent.getBooleanExtra(EXTRA_OPEN_CAST_REMOTE, false)
        if (shouldOpen) {
            intent.removeExtra(EXTRA_OPEN_CAST_REMOTE)
            if (intent.action == ACTION_OPEN_CAST_REMOTE) {
                intent.action = null
            }
            Log.d(CAST_MEDIA_LOG_TAG, "Opening expanded CastRemoteSheet from notification tap")
            CastRepository.requestOpenRemote()
        }
    }

    fun handlePermissionRequestResult(requestCode: Int, grantResults: IntArray): Boolean {
        if (requestCode != CAST_POST_NOTIFICATIONS_REQUEST_CODE) return false
        val granted = grantResults.firstOrNull() == PackageManager.PERMISSION_GRANTED
        Log.d(CAST_MEDIA_LOG_TAG, "POST_NOTIFICATIONS result granted=$granted")
        if (granted) {
            mainHandler.post {
                val context = appContext ?: return@post
                val status = lastStatus ?: return@post
                if (status.isActive) {
                    lastNotificationKey = null
                    publishNotificationIfChanged(context, lastDeviceName, status, cachedArtwork)
                }
            }
        }
        return true
    }

    actual fun update(
        deviceName: String,
        status: CastPlaybackStatus,
        onPlay: () -> Unit,
        onPause: () -> Unit,
        onSeekTo: (Long) -> Unit,
        onSeekBy: (Long) -> Unit,
        onUserDismissed: () -> Unit,
    ) {
        currentOnPlay = onPlay
        currentOnPause = onPause
        currentOnSeekTo = onSeekTo
        currentOnSeekBy = onSeekBy
        currentOnDismissed = onUserDismissed

        mainHandler.post {
            val context = appContext ?: return@post
            if (!status.isActive) {
                clearInternal(context)
                return@post
            }

            createChannel(context)
            maybeRequestNotificationPermission(context)

            // Do not activate a competing MediaSession when posting a standalone TV-cast
            // notification, so phone audio (YouTube/Spotify) and TV controls coexist cleanly.
            val posterUrl = status.poster?.trim()?.takeIf { it.isNotEmpty() }
            if (posterUrl != lastArtworkUrl) {
                lastArtworkUrl = posterUrl
                cachedArtwork = null
                loadArtwork(context, posterUrl)
            }

            lastDeviceName = deviceName
            lastStatus = status

            publishNotificationIfChanged(context, deviceName, status, cachedArtwork)
        }
    }

    actual fun clear() {
        mainHandler.post {
            val context = appContext ?: return@post
            clearInternal(context)
        }
    }

    internal fun handleReceiverAction(action: String?) {
        when (action) {
            ACTION_CAST_PLAY -> currentOnPlay?.invoke()
            ACTION_CAST_PAUSE -> currentOnPause?.invoke()
            ACTION_CAST_REWIND -> currentOnSeekBy?.invoke(-SEEK_INTERVAL_MS)
            ACTION_CAST_FORWARD -> currentOnSeekBy?.invoke(SEEK_INTERVAL_MS)
            ACTION_CAST_DISMISSED -> {
                currentOnDismissed?.invoke()
                clear()
            }
        }
    }

    private fun maybeRequestNotificationPermission(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED
        ) {
            return
        }
        if (permissionRequested) return
        val activity = activityRef?.get() ?: return
        permissionRequested = true
        Log.d(CAST_MEDIA_LOG_TAG, "Requesting POST_NOTIFICATIONS for TV cast controls")
        ActivityCompat.requestPermissions(
            activity,
            arrayOf(Manifest.permission.POST_NOTIFICATIONS),
            CAST_POST_NOTIFICATIONS_REQUEST_CODE,
        )
    }

    private fun ensureSession(context: Context): MediaSession {
        mediaSession?.let { return it }
        return MediaSession(context, CAST_SESSION_TAG).apply {
            setFlags(
                MediaSession.FLAG_HANDLES_MEDIA_BUTTONS or
                    MediaSession.FLAG_HANDLES_TRANSPORT_CONTROLS,
            )
            setCallback(
                object : MediaSession.Callback() {
                    override fun onPlay() {
                        currentOnPlay?.invoke()
                    }

                    override fun onPause() {
                        currentOnPause?.invoke()
                    }

                    override fun onStop() {
                        currentOnPause?.invoke()
                    }

                    override fun onSeekTo(pos: Long) {
                        currentOnSeekTo?.invoke(pos.coerceAtLeast(0L))
                    }

                    override fun onFastForward() {
                        currentOnSeekBy?.invoke(SEEK_INTERVAL_MS)
                    }

                    override fun onRewind() {
                        currentOnSeekBy?.invoke(-SEEK_INTERVAL_MS)
                    }
                },
                mainHandler,
            )
            buildContentIntent(context)?.let(::setSessionActivity)
        }.also { mediaSession = it }
    }

    private fun clearInternal(context: Context) {
        artworkGeneration.incrementAndGet()
        lastStatus = null
        lastNotificationKey = null
        lastMetadataKey = null
        mediaSession?.let { session ->
            session.setMetadata(null)
            session.setPlaybackState(
                PlaybackState.Builder()
                    .setState(PlaybackState.STATE_NONE, 0L, 0f)
                    .build(),
            )
            session.isActive = false
        }
        if (AppFeaturePolicy.mediaPlaybackForegroundServiceEnabled) {
            CastMediaNotificationService.hide(context)
        } else {
            context.getSystemService(NotificationManager::class.java)
                ?.cancel(CAST_MEDIA_NOTIFICATION_ID)
        }
    }

    private fun publishSessionMetadataIfChanged(
        session: MediaSession,
        deviceName: String,
        status: CastPlaybackStatus,
        artwork: Bitmap?,
        force: Boolean = false,
    ) {
        val title = status.title.ifBlank { "Playing on $deviceName" }
        val artist = buildString {
            append(deviceName)
            status.subtitle?.takeIf { it.isNotBlank() }?.let { append(" • $it") }
        }
        val key = Triple(title, artist, status.durationMs)
        if (!force && lastMetadataKey == key) return
        lastMetadataKey = key

        val base = MediaMetadata.Builder()
            .putString(MediaMetadata.METADATA_KEY_TITLE, title)
            .putString(MediaMetadata.METADATA_KEY_DISPLAY_TITLE, title)
            .putString(MediaMetadata.METADATA_KEY_ARTIST, artist)
            .putString(MediaMetadata.METADATA_KEY_DISPLAY_SUBTITLE, artist)
            .apply {
                if (status.durationMs > 0L) {
                    putLong(MediaMetadata.METADATA_KEY_DURATION, status.durationMs)
                }
            }
            .build()

        val withArtwork = artwork?.takeIf { !it.isRecycled }?.let { art ->
            MediaMetadata.Builder(base)
                .putBitmap(MediaMetadata.METADATA_KEY_ART, art.safeCopy() ?: art)
                .putBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART, art.safeCopy() ?: art)
                .putBitmap(MediaMetadata.METADATA_KEY_DISPLAY_ICON, art.safeCopy() ?: art)
                .build()
        }

        if (withArtwork == null || runCatching { session.setMetadata(withArtwork) }.isFailure) {
            runCatching { session.setMetadata(base) }
        }
    }

    private fun publishPlaybackState(session: MediaSession, status: CastPlaybackStatus) {
        val stateCode = if (status.isPlaying) {
            PlaybackState.STATE_PLAYING
        } else {
            PlaybackState.STATE_PAUSED
        }
        val actions = PlaybackState.ACTION_PLAY or
            PlaybackState.ACTION_PAUSE or
            PlaybackState.ACTION_PLAY_PAUSE or
            PlaybackState.ACTION_SEEK_TO or
            PlaybackState.ACTION_REWIND or
            PlaybackState.ACTION_FAST_FORWARD or
            PlaybackState.ACTION_STOP
        val speed = if (status.isPlaying) 1f else 0f
        val state = PlaybackState.Builder()
            .setActions(actions)
            .setState(stateCode, status.positionMs.coerceAtLeast(0L), speed, SystemClock.elapsedRealtime())
            .build()
        session.setPlaybackState(state)
    }

    private fun publishNotificationIfChanged(
        context: Context,
        deviceName: String,
        status: CastPlaybackStatus,
        artwork: Bitmap?,
    ) {
        val title = status.title.ifBlank { "Playing on $deviceName" }
        val subtitle = buildString {
            append(deviceName)
            status.subtitle?.takeIf { it.isNotBlank() }?.let { append(" • $it") }
        }
        val key = CastNotificationSnapshotKey(
            deviceName = deviceName,
            title = title,
            subtitle = subtitle,
            isPlaying = status.isPlaying,
            artworkUrl = status.poster?.trim()?.takeIf { it.isNotEmpty() },
            hasArtwork = artwork != null && !artwork.isRecycled,
        )
        if (lastNotificationKey == key) return
        lastNotificationKey = key

        val useForegroundService = AppFeaturePolicy.mediaPlaybackForegroundServiceEnabled
        if (!useForegroundService &&
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            Log.w(CAST_MEDIA_LOG_TAG, "Skipping direct cast notify: POST_NOTIFICATIONS not granted")
            return
        }

        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(context, CAST_MEDIA_CHANNEL_ID)
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(context)
        }

        val playPauseAction = if (status.isPlaying) {
            Notification.Action.Builder(
                android.R.drawable.ic_media_pause,
                "Pause",
                buildActionIntent(context, ACTION_CAST_PAUSE, 102),
            ).build()
        } else {
            Notification.Action.Builder(
                android.R.drawable.ic_media_play,
                "Play",
                buildActionIntent(context, ACTION_CAST_PLAY, 102),
            ).build()
        }

        val notification = builder
            .setSmallIcon(R.drawable.ic_notification_small)
            .setContentTitle(title)
            .setContentText(subtitle)
            .setSubText("TV Cast")
            .setLargeIcon(artwork?.takeIf { !it.isRecycled }?.let { it.safeCopy() ?: it })
            .setContentIntent(buildContentIntent(context))
            .setDeleteIntent(buildActionIntent(context, ACTION_CAST_DISMISSED, 105))
            // Standalone transport notification (intentionally NOT MediaStyle):
            // 1. Always visible on the lock screen across OEM skins.
            // 2. Never evicted or shadowed when YouTube/Spotify plays on the phone.
            // 3. Card tap always delivers contentIntent to open CastRemoteSheet directly.
            .setCategory(Notification.CATEGORY_TRANSPORT)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .setOnlyAlertOnce(true)
            .setOngoing(status.isPlaying)
            .setShowWhen(false)
            .addAction(
                Notification.Action.Builder(
                    android.R.drawable.ic_media_rew,
                    "Rewind 10s",
                    buildActionIntent(context, ACTION_CAST_REWIND, 101),
                ).build(),
            )
            .addAction(playPauseAction)
            .addAction(
                Notification.Action.Builder(
                    android.R.drawable.ic_media_ff,
                    "Forward 10s",
                    buildActionIntent(context, ACTION_CAST_FORWARD, 103),
                ).build(),
            )
            .build()

        if (useForegroundService) {
            CastMediaNotificationService.publish(context, notification)
        } else {
            runCatching {
                val manager = context.getSystemService(NotificationManager::class.java)
                manager?.notify(CAST_MEDIA_NOTIFICATION_ID, notification)
            }.onFailure { error ->
                Log.w(CAST_MEDIA_LOG_TAG, "Unable to notify cast controls", error)
            }
        }
    }

    private fun loadArtwork(context: Context, urlString: String?) {
        val generation = artworkGeneration.incrementAndGet()
        if (urlString == null) return
        artworkExecutor.execute {
            val bitmap = runCatching { downloadBitmap(urlString) }
                .onFailure { error -> Log.w(CAST_MEDIA_LOG_TAG, "Failed to load cast artwork", error) }
                .getOrNull() ?: return@execute
            mainHandler.post {
                if (artworkGeneration.get() != generation || lastArtworkUrl != urlString) return@post
                cachedArtwork = bitmap
                val status = lastStatus ?: return@post
                if (!status.isActive) return@post
                publishNotificationIfChanged(context, lastDeviceName, status, bitmap)
            }
        }
    }

    private fun downloadBitmap(urlString: String): Bitmap? {
        val conn = (URL(urlString).openConnection() as HttpURLConnection).apply {
            connectTimeout = 8_000
            readTimeout = 8_000
            instanceFollowRedirects = true
            requestMethod = "GET"
            setRequestProperty("Accept", "image/*")
        }
        return try {
            if (conn.responseCode !in 200..299) return null
            val bytes = conn.inputStream.use { input ->
                val out = ByteArray(16 * 1024)
                val buffer = ByteArrayOutputStream()
                var total = 0
                while (true) {
                    val read = input.read(out)
                    if (read <= 0) break
                    total += read
                    if (total > MAX_ARTWORK_BYTES) return null
                    buffer.write(out, 0, read)
                }
                buffer.toByteArray()
            }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
        } finally {
            conn.disconnect()
        }
    }

    private fun createChannel(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        // Drop the legacy IMPORTANCE_LOW channel so phones pick up the new lock-screen-visible
        // silent IMPORTANCE_DEFAULT channel without requiring an app reinstall.
        runCatching { manager.deleteNotificationChannel(LEGACY_CAST_MEDIA_CHANNEL_ID) }
        val channel = NotificationChannel(
            CAST_MEDIA_CHANNEL_ID,
            "TV Cast Controls",
            NotificationManager.IMPORTANCE_DEFAULT,
        ).apply {
            description = "Playback controls for Nuvio TV casting"
            setSound(null, null)
            enableVibration(false)
            setShowBadge(false)
            lockscreenVisibility = Notification.VISIBILITY_PUBLIC
        }
        manager.createNotificationChannel(channel)
    }

    private fun Bitmap.safeCopy(): Bitmap? =
        runCatching { copy(config ?: Bitmap.Config.ARGB_8888, false) }.getOrNull()

    private fun buildActionIntent(context: Context, action: String, requestCode: Int): PendingIntent =
        PendingIntent.getBroadcast(
            context,
            requestCode,
            Intent(context, CastMediaActionReceiver::class.java).setAction(action),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

    private fun buildContentIntent(context: Context): PendingIntent? {
        val launchIntent = context.packageManager.getLaunchIntentForPackage(context.packageName)
            ?.apply {
                // Use a dedicated action (without CATEGORY_LAUNCHER) so Android always delivers
                // onNewIntent to the running task instead of silently resuming the launcher intent.
                action = ACTION_OPEN_CAST_REMOTE
                removeCategory(Intent.CATEGORY_LAUNCHER)
                addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                putExtra(EXTRA_OPEN_CAST_REMOTE, true)
            }
            ?: return null
        return PendingIntent.getActivity(
            context,
            201,
            launchIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }
}

class CastMediaActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context?, intent: Intent?) {
        CastMediaNotificationPlatform.handleReceiverAction(intent?.action)
    }
}
