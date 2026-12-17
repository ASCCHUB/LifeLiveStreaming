package com.lifelive.streaming.camera

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.IntentCompat
import com.lifelive.streaming.MainActivity
import com.lifelive.streaming.R
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * Android only lets an app capture the screen from a foreground service of type
 * "mediaProjection", so the screen share runs here and keeps going while the phone shows
 * slides or other apps.
 */
class ScreenShareService : Service() {
    private var client: ScreenShareClient? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopSharing()
            return START_NOT_STICKY
        }
        val url = intent?.getStringExtra(EXTRA_URL)
        val data = intent?.let { IntentCompat.getParcelableExtra(it, EXTRA_DATA, Intent::class.java) }
        if (url == null || data == null || client != null) return START_NOT_STICKY

        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CHANNEL, "Screen sharing", NotificationManager.IMPORTANCE_LOW))
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val stop = PendingIntent.getService(
            this, 1, Intent(this, ScreenShareService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val notification: Notification = NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setContentTitle("Life Live Streaming")
            .setContentText("Sharing this phone's screen with the director")
            .setOngoing(true)
            .setContentIntent(open)
            .addAction(0, "Stop sharing", stop)
            .build()
        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION else 0
        try {
            ServiceCompat.startForeground(this, NOTIFICATION_ID, notification, type)
        } catch (_: Throwable) {
            _state.value = ShareState(ShareState.Phase.FAILED, message = "Android did not allow screen sharing.")
            stopSelf()
            return START_NOT_STICKY
        }
        client = ScreenShareClient(this, url, data, ScreenShareClient.deviceName()) { s ->
            _state.value = s
            if (s.phase == ShareState.Phase.STOPPED || s.phase == ShareState.Phase.FAILED) {
                client?.stop()
                client = null
                ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
                stopSelf()
            }
        }.also { it.start() }
        return START_NOT_STICKY
    }

    private fun stopSharing() {
        client?.stop()
        client = null
        _state.value = ShareState(ShareState.Phase.STOPPED, message = "Screen sharing stopped.")
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        client?.stop()
        client = null
        super.onDestroy()
    }

    companion object {
        private const val CHANNEL = "screen_share"
        private const val NOTIFICATION_ID = 43
        private const val EXTRA_URL = "url"
        private const val EXTRA_DATA = "projection"
        private const val ACTION_STOP = "com.lifelive.streaming.STOP_SCREEN_SHARE"

        private val _state = MutableStateFlow(ShareState())
        val state: StateFlow<ShareState> = _state

        fun start(context: Context, url: String, projectionData: Intent) {
            _state.value = ShareState(ShareState.Phase.CONNECTING, message = "Connecting to the director…")
            context.startForegroundService(
                Intent(context, ScreenShareService::class.java)
                    .putExtra(EXTRA_URL, url)
                    .putExtra(EXTRA_DATA, projectionData)
            )
        }

        fun stop(context: Context) {
            context.startService(Intent(context, ScreenShareService::class.java).setAction(ACTION_STOP))
        }

        fun reset() { _state.value = ShareState() }
    }
}
