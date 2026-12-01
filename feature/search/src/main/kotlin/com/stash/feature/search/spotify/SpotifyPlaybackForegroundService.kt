package com.stash.feature.search.spotify

import com.stash.core.data.diagnostics.SonoraFlight

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
import androidx.core.content.ContextCompat
import com.stash.feature.search.R

/**
 * Keeps the process important only while real browser media activity is observed.
 * This is not a Media3 session, and does not promise a hidden WebView won't throttle.
 * A bounded watchdog prevents indefinite foreground service use after a dead renderer.
 */
internal class SpotifyPlaybackForegroundService : Service() {
    private val handler = Handler(Looper.getMainLooper())
    private val watchdog = object : Runnable {
        override fun run() {
            if (SystemClock.elapsedRealtime() - lastSignal > WATCHDOG_MS) {
                SonoraFlight.record("spotify service state=watchdog")
                stopSelf()
            } else handler.postDelayed(this, 15_000)
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            sendBroadcast(Intent(ACTION_CLOSE_PLAYER).setPackage(packageName))
            stopSelf()
            return START_NOT_STICKY
        }
        if (intent == null || intent.action != ACTION_START) {
            stopSelf()
            return START_NOT_STICKY
        }
        val manager = getSystemService(NotificationManager::class.java) ?: run {
            stopSelf()
            return START_NOT_STICKY
        }
        manager.createNotificationChannel(NotificationChannel(
            CHANNEL, getString(R.string.sonora_spotify_notification_channel), NotificationManager.IMPORTANCE_LOW,
        ))
        val open = Intent(this, SpotifyWebPlaybackActivity::class.java)
            .putExtras(intent).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        val reopen = PendingIntent.getActivity(this, 8431, open, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val stop = PendingIntent.getService(this, 8432, Intent(this, javaClass).setAction(ACTION_STOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val notification = Notification.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.ic_media_play)
            .setContentTitle(getString(R.string.sonora_spotify_player_title))
            .setContentText(getString(R.string.sonora_spotify_notification_text))
            .setContentIntent(reopen)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .addAction(Notification.Action.Builder(android.R.drawable.ic_menu_close_clear_cancel,
                getString(R.string.sonora_spotify_stop), stop).build())
            .build()
        if (Build.VERSION.SDK_INT >= 29) {
            startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK)
        } else startForeground(NOTIFICATION_ID, notification)
        running = true
        lastSignal = SystemClock.elapsedRealtime()
        SonoraFlight.record("spotify service state=started")
        handler.removeCallbacks(watchdog)
        handler.postDelayed(watchdog, 15_000)
        return START_NOT_STICKY
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        sendBroadcast(Intent(ACTION_CLOSE_PLAYER).setPackage(packageName))
        stopSelf()
        super.onTaskRemoved(rootIntent)
    }

    override fun onDestroy() {
        running = false
        starting = false
        handler.removeCallbacks(watchdog)
        stopForeground(STOP_FOREGROUND_REMOVE)
        SonoraFlight.record("spotify service state=stopped")
        super.onDestroy()
    }

    companion object {
        const val ACTION_CLOSE_PLAYER = "com.stash.sonora.spotify.CLOSE_PLAYER"
        private const val ACTION_START = "com.stash.sonora.spotify.START"
        private const val ACTION_STOP = "com.stash.sonora.spotify.STOP"
        private const val CHANNEL = "sonora_spotify_web"
        private const val NOTIFICATION_ID = 8430
        private const val WATCHDOG_MS = 120_000L
        private var lastSignal = 0L
        private var running = false
        private var starting = false

        /** Main thread, only actual media events. Start from a visible Activity. */
        fun signal(context: Context, route: Intent, visible: Boolean) {
            lastSignal = SystemClock.elapsedRealtime()
            if (running || starting || !visible) return
            try {
                starting = true
                ContextCompat.startForegroundService(context,
                    Intent(context, SpotifyPlaybackForegroundService::class.java).setAction(ACTION_START).putExtras(route))
            } catch (_: Exception) {
                starting = false
                SonoraFlight.record("spotify service state=start_failed")
            }
        }

        fun stop(context: Context) {
            starting = false
            context.stopService(Intent(context, SpotifyPlaybackForegroundService::class.java))
        }
    }
}
