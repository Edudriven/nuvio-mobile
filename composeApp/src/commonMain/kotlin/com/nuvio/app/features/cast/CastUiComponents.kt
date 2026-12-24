package com.nuvio.app.features.cast

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Cast
import androidx.compose.material.icons.rounded.CastConnected
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Forward10
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Replay10
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.Tv
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.compose.AsyncImage
import com.nuvio.app.core.cast.CastDevice
import com.nuvio.app.core.cast.CastPlaybackStatus
import com.nuvio.app.core.cast.CastRepository
import com.nuvio.app.core.ui.NuvioBottomSheetDivider
import com.nuvio.app.core.ui.NuvioLoadingIndicator
import com.nuvio.app.core.ui.NuvioModalBottomSheet
import com.nuvio.app.core.ui.NuvioToastController
import kotlinx.coroutines.launch

@Composable
internal fun CastIconButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    containerColor: Color = MaterialTheme.colorScheme.background.copy(alpha = 0.45f),
    contentColor: Color = MaterialTheme.colorScheme.onBackground,
    buttonSize: Dp = 40.dp,
) {
    val devices by CastRepository.availableDevices.collectAsStateWithLifecycle()
    val connected by CastRepository.connectedDevice.collectAsStateWithLifecycle()
    if (devices.isEmpty() && connected == null) return

    val isConnected = connected != null
    Surface(
        onClick = onClick,
        modifier = modifier.size(buttonSize),
        shape = CircleShape,
        color = containerColor,
    ) {
        Box(contentAlignment = Alignment.Center) {
            Icon(
                imageVector = if (isConnected) Icons.Rounded.CastConnected else Icons.Rounded.Cast,
                contentDescription = if (isConnected) "Connected to TV" else "Play on TV",
                tint = if (isConnected) MaterialTheme.colorScheme.primary else contentColor,
                modifier = Modifier.size(20.dp),
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun CastDevicePickerSheet(
    onDismiss: () -> Unit,
    onSelectDevice: (CastDevice) -> Unit,
) {
    val devices by CastRepository.availableDevices.collectAsStateWithLifecycle()
    val connected by CastRepository.connectedDevice.collectAsStateWithLifecycle()
    val status by CastRepository.playbackStatus.collectAsStateWithLifecycle()
    val deviceStatuses by CastRepository.deviceStatuses.collectAsStateWithLifecycle()
    val isSending by CastRepository.isSending.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    LaunchedEffect(devices) {
        CastRepository.refreshDeviceStatuses()
    }

    NuvioModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 12.dp)
                .navigationBarsPadding(),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                text = if (connected != null && status?.isActive == true) {
                    "TV Remote — ${connected?.name.orEmpty()}"
                } else {
                    "Play on TV"
                },
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.SemiBold,
            )

            if (isSending) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    NuvioLoadingIndicator(modifier = Modifier.size(18.dp))
                    Text("Sending to TV…", style = MaterialTheme.typography.bodyMedium)
                }
            }

            if (devices.isEmpty()) {
                Text(
                    text = "No Nuvio TV found on this Wi-Fi for your account.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else {
                devices.forEach { device ->
                    val isThisConnected = connected?.id == device.id
                    val deviceStatus = if (isThisConnected) status else deviceStatuses[device.id]
                    val isDeviceActive = deviceStatus?.isActive == true
                    Surface(
                        onClick = {
                            if (isDeviceActive) {
                                if (!isThisConnected) {
                                    scope.launch { CastRepository.connectToDevice(device) }
                                }
                            } else {
                                onSelectDevice(device)
                            }
                        },
                        shape = RoundedCornerShape(14.dp),
                        color = if (isThisConnected) {
                            MaterialTheme.colorScheme.primary.copy(alpha = 0.14f)
                        } else {
                            MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f)
                        },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 14.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Tv,
                                contentDescription = null,
                                tint = if (isThisConnected) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    MaterialTheme.colorScheme.onSurface
                                },
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = device.name,
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.Medium,
                                )
                                val subtitleText = when {
                                    isDeviceActive && deviceStatus?.title?.isNotBlank() == true ->
                                        "Playing: ${deviceStatus.title}"
                                    isThisConnected -> "Connected"
                                    else -> "Same Wi-Fi • Tap to play"
                                }
                                Text(
                                    text = subtitleText,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            if (isDeviceActive) {
                                TextButton(onClick = { onSelectDevice(device) }) {
                                    Text("Play instead")
                                }
                            }
                        }
                    }
                }
            }

            if (connected != null && status?.isActive == true) {
                NuvioBottomSheetDivider()
                CastRemoteControlsBody(
                    status = status!!,
                    onTogglePlayPause = { scope.launch { CastRepository.togglePlayPause() } },
                    onSeekBy = { delta -> scope.launch { CastRepository.seekBy(delta) } },
                    onSeekTo = { pos -> scope.launch { CastRepository.seekTo(pos) } },
                    onStop = {
                        scope.launch {
                            CastRepository.stop()
                            onDismiss()
                        }
                    },
                    onDisconnect = {
                        CastRepository.disconnect()
                        onDismiss()
                    },
                )
            }

            Spacer(modifier = Modifier.height(6.dp))
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun CastRemoteSheet(
    onDismiss: () -> Unit,
) {
    val connected by CastRepository.connectedDevice.collectAsStateWithLifecycle()
    val status by CastRepository.playbackStatus.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    val currentStatus = status ?: return
    val device = connected ?: return
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    NuvioModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 12.dp)
                .navigationBarsPadding(),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                text = device.name,
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.primary,
            )
            CastRemoteControlsBody(
                status = currentStatus,
                onTogglePlayPause = { scope.launch { CastRepository.togglePlayPause() } },
                onSeekBy = { delta -> scope.launch { CastRepository.seekBy(delta) } },
                onSeekTo = { pos -> scope.launch { CastRepository.seekTo(pos) } },
                onStop = {
                    scope.launch {
                        CastRepository.stop()
                        onDismiss()
                    }
                },
                onDisconnect = {
                    CastRepository.disconnect()
                    onDismiss()
                },
            )
            Spacer(modifier = Modifier.height(6.dp))
        }
    }
}

@Composable
private fun CastRemoteControlsBody(
    status: CastPlaybackStatus,
    onTogglePlayPause: () -> Unit,
    onSeekBy: (Long) -> Unit,
    onSeekTo: (Long) -> Unit,
    onStop: () -> Unit,
    onDisconnect: () -> Unit,
) {
    val duration = status.durationMs.coerceAtLeast(0L)
    var draggingFraction by remember { mutableStateOf<Float?>(null) }
    var sliderFraction by remember { mutableFloatStateOf(0f) }

    LaunchedEffect(status.positionMs, duration) {
        if (draggingFraction == null) {
            sliderFraction = if (duration > 0L) {
                (status.positionMs.toFloat() / duration.toFloat()).coerceIn(0f, 1f)
            } else {
                0f
            }
        }
    }

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            status.poster?.takeIf { it.isNotBlank() }?.let { posterUrl ->
                AsyncImage(
                    model = posterUrl,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .size(width = 48.dp, height = 70.dp)
                        .clip(RoundedCornerShape(8.dp)),
                )
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = status.title.ifBlank { "Playing on TV" },
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                status.subtitle?.takeIf { it.isNotBlank() }?.let { sub ->
                    Text(
                        text = sub,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }

        if (duration > 0L) {
            Column(modifier = Modifier.fillMaxWidth()) {
                val activeFraction = draggingFraction ?: sliderFraction
                Slider(
                    value = activeFraction,
                    onValueChange = { draggingFraction = it },
                    onValueChangeFinished = {
                        val target = draggingFraction ?: activeFraction
                        draggingFraction = null
                        onSeekTo((target * duration).toLong())
                    },
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = formatCastTime((activeFraction * duration).toLong()),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(
                        text = formatCastTime(duration),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = { onSeekBy(-10_000L) }) {
                Icon(
                    imageVector = Icons.Rounded.Replay10,
                    contentDescription = "Back 10 seconds",
                    modifier = Modifier.size(30.dp),
                )
            }
            Surface(
                onClick = onTogglePlayPause,
                shape = CircleShape,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(54.dp),
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = if (status.isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                        contentDescription = if (status.isPlaying) "Pause" else "Play",
                        tint = MaterialTheme.colorScheme.onPrimary,
                        modifier = Modifier.size(30.dp),
                    )
                }
            }
            IconButton(onClick = { onSeekBy(10_000L) }) {
                Icon(
                    imageVector = Icons.Rounded.Forward10,
                    contentDescription = "Forward 10 seconds",
                    modifier = Modifier.size(30.dp),
                )
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Button(
                onClick = onStop,
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.errorContainer,
                    contentColor = MaterialTheme.colorScheme.onErrorContainer,
                ),
                modifier = Modifier.weight(1f),
            ) {
                Icon(Icons.Rounded.Stop, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(modifier = Modifier.width(6.dp))
                Text("Stop on TV")
            }
            TextButton(
                onClick = onDisconnect,
                modifier = Modifier.weight(1f),
            ) {
                Text("Disconnect")
            }
        }
    }
}

@Composable
internal fun CastMiniRemoteBar(
    onOpenRemote: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val connected by CastRepository.connectedDevice.collectAsStateWithLifecycle()
    val status by CastRepository.playbackStatus.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    val visible = connected != null && status?.isActive == true

    AnimatedVisibility(
        visible = visible,
        enter = fadeIn() + slideInVertically { it / 2 },
        exit = fadeOut() + slideOutVertically { it / 2 },
        modifier = modifier,
    ) {
        val currentStatus = status ?: return@AnimatedVisibility
        val device = connected ?: return@AnimatedVisibility
        val progress = if (currentStatus.durationMs > 0L) {
            (currentStatus.positionMs.toFloat() / currentStatus.durationMs.toFloat()).coerceIn(0f, 1f)
        } else {
            0f
        }
        Surface(
            shape = RoundedCornerShape(20.dp),
            color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.96f),
            border = androidx.compose.foundation.BorderStroke(
                width = 1.dp,
                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f),
            ),
            tonalElevation = 8.dp,
            shadowElevation = 12.dp,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp)
                .clickable(onClick = onOpenRemote),
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 10.dp, end = 8.dp, top = 8.dp, bottom = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    val posterUrl = currentStatus.poster?.takeIf { it.isNotBlank() }
                    if (posterUrl != null) {
                        AsyncImage(
                            model = posterUrl,
                            contentDescription = null,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier
                                .size(width = 34.dp, height = 46.dp)
                                .clip(RoundedCornerShape(8.dp))
                                .background(MaterialTheme.colorScheme.surfaceVariant),
                        )
                    } else {
                        Box(
                            modifier = Modifier
                                .size(40.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.14f)),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Tv,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(20.dp),
                            )
                        }
                    }

                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        Text(
                            text = currentStatus.title.ifBlank { "Playing on ${device.name}" },
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.CastConnected,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(13.dp),
                            )
                            Text(
                                text = device.name + (currentStatus.subtitle?.takeIf { it.isNotBlank() }?.let { " • $it" } ?: ""),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }

                    Surface(
                        onClick = { scope.launch { CastRepository.togglePlayPause() } },
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.primary.copy(alpha = 0.16f),
                        modifier = Modifier.size(36.dp),
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = if (currentStatus.isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                                contentDescription = if (currentStatus.isPlaying) "Pause" else "Play",
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(20.dp),
                            )
                        }
                    }

                    IconButton(
                        onClick = { CastRepository.disconnect() },
                        modifier = Modifier.size(32.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Close,
                            contentDescription = "Disconnect",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                }

                if (currentStatus.durationMs > 0L) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(2.5.dp)
                            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f)),
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth(progress)
                                .height(2.5.dp)
                                .background(MaterialTheme.colorScheme.primary),
                        )
                    }
                }
            }
        }
    }
}

internal fun showCastToast(message: String) {
    NuvioToastController.show(message)
}

private fun formatCastTime(ms: Long): String {
    val totalSeconds = (ms / 1000L).coerceAtLeast(0L)
    val hours = totalSeconds / 3600L
    val minutes = (totalSeconds % 3600L) / 60L
    val seconds = totalSeconds % 60L
    return if (hours > 0L) {
        "$hours:${minutes.toString().padStart(2, '0')}:${seconds.toString().padStart(2, '0')}"
    } else {
        "$minutes:${seconds.toString().padStart(2, '0')}"
    }
}
