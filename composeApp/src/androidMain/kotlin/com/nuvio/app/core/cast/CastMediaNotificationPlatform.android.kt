package com.nuvio.app.core.cast

import android.Manifest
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
import androidx.core.content.ContextCompat
import com.nuvio.app.R
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger

private const val CAST_MEDIA_CHANNEL_ID = "nuvio_tv_cast_controls"
private const val CAST_MEDIA_NOTIFICATION_ID = 4208
private const val CAST_SESSION_TAG = "NuvioTvCastSession"
private const val SEEK_INTERVAL_MS = 10_000L
private const val MAX_ARTWORK_BYTES = 8 * 1024 * 1024

private const val ACTION_CAST_PLAY = "com.nuvio.app.cast.ACTION_PLAY"
private const val ACTION_CAST_PAUSE = "com.nuvio.app.cast.ACTION_PAUSE"
private const val ACTION_CAST_REWIND = "com.nuvio.app.cast.ACTION_REWIND"
private const val ACTION_CAST_FORWARD = "com.nuvio.app.cast.ACTION_FORWARD"
private const val ACTION_CAST_DISMISSED = "com.nuvio.app.cast.ACTION_DISMISSED"

internal actual object CastMediaNotificationPlatform {
    private var appContext: Context? = null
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

    fun initialize(context: Context) {
        appContext = context.applicationContext
        createChannel(context.applicationContext)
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
            val session = ensureSession(context)
            session.isActive = true

            val posterUrl = status.poster?.trim()?.takeIf { it.isNotEmpty() }
            if (posterUrl != lastArtworkUrl) {
                lastArtworkUrl = posterUrl
                cachedArtwork = null
                loadArtwork(context, posterUrl)
            }

            lastDeviceName = deviceName
            lastStatus = status

            publishSessionMetadata(session, deviceName, status, cachedArtwork)
            publishPlaybackState(session, status)
            publishNotification(context, session.sessionToken, deviceName, status, cachedArtwork)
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
        mediaSession?.isActive = false
        val manager = context.getSystemService(NotificationManager::class.java)
        manager?.cancel(CAST_MEDIA_NOTIFICATION_ID)
    }

    private fun publishSessionMetadata(
        session: MediaSession,
        deviceName: String,
        status: CastPlaybackStatus,
        artwork: Bitmap?,
    ) {
        val title = status.title.ifBlank { "Playing on $deviceName" }
        val artist = buildString {
            append(deviceName)
            status.subtitle?.takeIf { it.isNotBlank() }?.let { append(" • $it") }
        }
        val builder = MediaMetadata.Builder()
            .putString(MediaMetadata.METADATA_KEY_TITLE, title)
            .putString(MediaMetadata.METADATA_KEY_ARTIST, artist)
        if (status.durationMs > 0L) {
            builder.putLong(MediaMetadata.METADATA_KEY_DURATION, status.durationMs)
        }
        if (artwork != null) {
            builder.putBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART, artwork)
            builder.putBitmap(MediaMetadata.METADATA_KEY_DISPLAY_ICON, artwork)
        }
        session.setMetadata(builder.build())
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
            PlaybackState.ACTION_FAST_FORWARD
        val speed = if (status.isPlaying) 1f else 0f
        val state = PlaybackState.Builder()
            .setActions(actions)
            .setState(stateCode, status.positionMs.coerceAtLeast(0L), speed, SystemClock.elapsedRealtime())
            .build()
        session.setPlaybackState(state)
    }

    private fun publishNotification(
        context: Context,
        token: MediaSession.Token,
        deviceName: String,
        status: CastPlaybackStatus,
        artwork: Bitmap?,
    ) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            return
        }

        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(context, CAST_MEDIA_CHANNEL_ID)
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(context)
        }

        val title = status.title.ifBlank { "Playing on $deviceName" }
        val subtitle = buildString {
            append(deviceName)
            status.subtitle?.takeIf { it.isNotBlank() }?.let { append(" • $it") }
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
            .setLargeIcon(artwork)
            .setContentIntent(buildContentIntent(context))
            .setDeleteIntent(buildActionIntent(context, ACTION_CAST_DISMISSED, 105))
            .setCategory(Notification.CATEGORY_TRANSPORT)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .setOnlyAlertOnce(true)
            .setOngoing(false)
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
            .setStyle(
                Notification.MediaStyle()
                    .setMediaSession(token)
                    .setShowActionsInCompactView(0, 1, 2),
            )
            .build()

        runCatching {
            val manager = context.getSystemService(NotificationManager::class.java)
            manager?.notify(CAST_MEDIA_NOTIFICATION_ID, notification)
        }
    }

    private fun loadArtwork(context: Context, urlString: String?) {
        val generation = artworkGeneration.incrementAndGet()
        if (urlString == null) return
        artworkExecutor.execute {
            val bitmap = runCatching { downloadBitmap(urlString) }.getOrNull() ?: return@execute
            mainHandler.post {
                if (artworkGeneration.get() != generation || lastArtworkUrl != urlString) return@post
                cachedArtwork = bitmap
                val status = lastStatus ?: return@post
                val session = mediaSession ?: return@post
                if (!status.isActive) return@post
                publishSessionMetadata(session, lastDeviceName, status, bitmap)
                publishNotification(context, session.sessionToken, lastDeviceName, status, bitmap)
            }
        }
    }

    private fun downloadBitmap(urlString: String): Bitmap? {
        val conn = (URL(urlString).openConnection() as HttpURLConnection).apply {
            connectTimeout = 8_000
            readTimeout = 8_000
        }
        return try {
            if (conn.responseCode !in 200..299) return null
            val bytes = conn.inputStream.use { input ->
                val out = ByteArray(16 * 1024)
                val buffer = java.io.ByteArrayOutputStream()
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
        if (manager.getNotificationChannel(CAST_MEDIA_CHANNEL_ID) != null) return
        val channel = NotificationChannel(
            CAST_MEDIA_CHANNEL_ID,
            "TV Cast Controls",
            NotificationManager.IMPORTANCE_LOW,
        ).apply {
            description = "Playback controls for Nuvio TV casting"
            setShowBadge(false)
            lockscreenVisibility = Notification.VISIBILITY_PUBLIC
        }
        manager.createNotificationChannel(channel)
    }

    private fun buildActionIntent(context: Context, action: String, requestCode: Int): PendingIntent =
        PendingIntent.getBroadcast(
            context,
            requestCode,
            Intent(context, CastMediaActionReceiver::class.java).setAction(action),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

    private fun buildContentIntent(context: Context): PendingIntent? {
        val launchIntent = context.packageManager.getLaunchIntentForPackage(context.packageName)
            ?.addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            ?: return null
        return PendingIntent.getActivity(
            context,
            200,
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
