package com.nuvio.app.core.cast

import android.app.Notification
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.util.Log
import androidx.core.content.IntentCompat
import com.nuvio.app.core.concurrent.ConflatedTaskDispatcher
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

internal const val CAST_MEDIA_NOTIFICATION_ID = 4208
internal const val CAST_MEDIA_LOG_TAG = "NuvioCastNotif"
private const val ACTION_START_FOREGROUND = "com.nuvio.app.cast.START_FOREGROUND"
private const val EXTRA_START_NOTIFICATION = "com.nuvio.app.cast.START_NOTIFICATION"

class CastMediaNotificationService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action != ACTION_START_FOREGROUND) {
            stopSelf(startId)
            return START_NOT_STICKY
        }

        val startNotification = IntentCompat.getParcelableExtra(
            intent,
            EXTRA_START_NOTIFICATION,
            Notification::class.java,
        ) ?: CastMediaNotificationServiceState.notification
        if (startNotification == null) {
            stopSelf(startId)
            return START_NOT_STICKY
        }

        val started = runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(
                    CAST_MEDIA_NOTIFICATION_ID,
                    startNotification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK,
                )
            } else {
                startForeground(CAST_MEDIA_NOTIFICATION_ID, startNotification)
            }
        }.onFailure { error ->
            Log.w(CAST_MEDIA_LOG_TAG, "Unable to promote cast notification service", error)
        }.isSuccess
        if (!started) {
            runCatching {
                getSystemService(NotificationManager::class.java)
                    ?.notify(CAST_MEDIA_NOTIFICATION_ID, startNotification)
            }
            stopSelf(startId)
            return START_NOT_STICKY
        }

        val currentNotification = CastMediaNotificationServiceState.notification
        if (currentNotification == null) {
            stopSelf(startId)
        } else if (currentNotification !== startNotification) {
            getSystemService(NotificationManager::class.java)
                ?.notify(CAST_MEDIA_NOTIFICATION_ID, currentNotification)
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            stopForeground(STOP_FOREGROUND_REMOVE)
        } else {
            @Suppress("DEPRECATION")
            stopForeground(true)
        }
        CastMediaNotificationServiceController.onServiceDestroyed()
        super.onDestroy()
    }

    companion object {
        internal fun publish(context: Context, notification: Notification) {
            CastMediaNotificationServiceController.publish(context.applicationContext, notification)
        }

        internal fun hide(context: Context) {
            CastMediaNotificationServiceController.hide(context.applicationContext)
        }
    }
}

private sealed interface CastNotificationCommand {
    data class Publish(val context: Context, val notification: Notification) : CastNotificationCommand
    data class Hide(val context: Context) : CastNotificationCommand
}

private object CastMediaNotificationServiceController {
    private val executor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "NuvioCastNotifService").apply { isDaemon = true }
    }
    private val startRequested = AtomicBoolean(false)
    private val commands = ConflatedTaskDispatcher<CastNotificationCommand>(
        schedule = { task -> executor.execute(task) },
        consume = ::execute,
    )

    fun publish(context: Context, notification: Notification) {
        CastMediaNotificationServiceState.notification = notification
        commands.dispatch(CastNotificationCommand.Publish(context, notification))
    }

    fun hide(context: Context) {
        CastMediaNotificationServiceState.notification = null
        commands.dispatch(CastNotificationCommand.Hide(context))
    }

    fun onServiceDestroyed() {
        startRequested.set(false)
    }

    private fun execute(command: CastNotificationCommand) {
        when (command) {
            is CastNotificationCommand.Publish -> publishNow(command)
            is CastNotificationCommand.Hide -> hideNow(command)
        }
    }

    private fun publishNow(command: CastNotificationCommand.Publish) {
        if (CastMediaNotificationServiceState.notification !== command.notification) return
        if (startRequested.compareAndSet(false, true)) {
            val intent = Intent(command.context, CastMediaNotificationService::class.java)
                .setAction(ACTION_START_FOREGROUND)
                .putExtra(EXTRA_START_NOTIFICATION, command.notification)
            val started = runCatching {
                startCastService(command.context, intent)
            }.onFailure { error ->
                Log.w(CAST_MEDIA_LOG_TAG, "Unable to start cast notification service", error)
            }.isSuccess
            if (!started) {
                startRequested.set(false)
                // Fall back to a direct notify so controls still appear when background start is blocked.
                runCatching {
                    command.context.getSystemService(NotificationManager::class.java)
                        ?.notify(CAST_MEDIA_NOTIFICATION_ID, command.notification)
                }.onFailure { error ->
                    Log.w(CAST_MEDIA_LOG_TAG, "Fallback cast notify failed", error)
                }
                return
            }
        }
        if (CastMediaNotificationServiceState.notification !== command.notification) return
        runCatching {
            command.context.getSystemService(NotificationManager::class.java)
                ?.notify(CAST_MEDIA_NOTIFICATION_ID, command.notification)
        }.onFailure { error ->
            Log.w(CAST_MEDIA_LOG_TAG, "Unable to update cast notification", error)
        }
    }

    private fun startCastService(context: Context, intent: Intent) {
        try {
            context.startService(intent)
        } catch (error: IllegalStateException) {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) throw error
            context.startForegroundService(intent)
        }
    }

    private fun hideNow(command: CastNotificationCommand.Hide) {
        if (CastMediaNotificationServiceState.notification != null) return
        startRequested.set(false)
        runCatching {
            command.context.stopService(Intent(command.context, CastMediaNotificationService::class.java))
        }.onFailure { error ->
            Log.w(CAST_MEDIA_LOG_TAG, "Unable to stop cast notification service", error)
        }
        runCatching {
            command.context.getSystemService(NotificationManager::class.java)
                ?.cancel(CAST_MEDIA_NOTIFICATION_ID)
        }.onFailure { error ->
            Log.w(CAST_MEDIA_LOG_TAG, "Unable to cancel cast notification", error)
        }
    }
}

private object CastMediaNotificationServiceState {
    @Volatile
    var notification: Notification? = null
}
