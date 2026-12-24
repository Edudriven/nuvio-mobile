package com.nuvio.app.core.cast

internal expect object CastMediaNotificationPlatform {
    fun update(
        deviceName: String,
        status: CastPlaybackStatus,
        onPlay: () -> Unit,
        onPause: () -> Unit,
        onSeekTo: (Long) -> Unit,
        onSeekBy: (Long) -> Unit,
        onUserDismissed: () -> Unit,
    )

    fun clear()
}
