package com.nuvio.app.core.cast

internal actual object CastMediaNotificationPlatform {
    actual fun update(
        deviceName: String,
        status: CastPlaybackStatus,
        onPlay: () -> Unit,
        onPause: () -> Unit,
        onSeekTo: (Long) -> Unit,
        onSeekBy: (Long) -> Unit,
        onUserDismissed: () -> Unit,
    ) = Unit

    actual fun clear() = Unit
}
