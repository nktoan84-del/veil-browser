package io.veilbrowser.app.service

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import io.veilbrowser.app.R
import io.veilbrowser.app.VeilApplication

/**
 * Lightweight background lifecycle watcher for ephemeral sessions.
 *
 * - Posts a pinned "Tap to erase session" notification (when permitted) while a session is active.
 * - Automatically wipes all ephemeral browsing data if the user swipes the app away from Recents.
 */
class SessionLifecycleService : Service() {

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_SHOW_NOTIFICATION -> showEraseNotification(this)
            ACTION_HIDE_NOTIFICATION -> {
                cancelEraseNotification(this)
                stopSelf()
            }
        }
        return START_NOT_STICKY
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        // User swiped Veil Browser out of Recents -> wipe ephemeral session immediately
        val app = applicationContext as? VeilApplication
        app?.performImmediateWipe()
        cancelEraseNotification(this)
        stopSelf()
        super.onTaskRemoved(rootIntent)
    }

    companion object {
        const val CHANNEL_ID = "veil_active_session"
        const val NOTIFICATION_ID = 4101
        const val ACTION_SHOW_NOTIFICATION = "io.veilbrowser.app.SHOW_SESSION_NOTIFICATION"
        const val ACTION_HIDE_NOTIFICATION = "io.veilbrowser.app.HIDE_SESSION_NOTIFICATION"

        fun createNotificationChannel(context: Context) {
            val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            val channel = NotificationChannel(
                CHANNEL_ID,
                context.getString(R.string.notification_channel_session),
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = context.getString(R.string.notification_channel_session_desc)
                setShowBadge(false)
                enableLights(false)
                enableVibration(false)
            }
            manager.createNotificationChannel(channel)
        }

        fun startWatching(context: Context) {
            val intent = Intent(context, SessionLifecycleService::class.java).apply {
                action = ACTION_SHOW_NOTIFICATION
            }
            runCatching { context.startService(intent) }
        }

        fun stopWatching(context: Context) {
            cancelEraseNotification(context)
            runCatching { context.stopService(Intent(context, SessionLifecycleService::class.java)) }
        }

        fun showEraseNotification(context: Context) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                val granted = ContextCompat.checkSelfPermission(
                    context,
                    Manifest.permission.POST_NOTIFICATIONS
                ) == PackageManager.PERMISSION_GRANTED
                if (!granted) return
            }

            val wipeIntent = Intent(context, WipeSessionReceiver::class.java).apply {
                action = WipeSessionReceiver.ACTION_WIPE_SESSION
            }
            val pendingIntent = PendingIntent.getBroadcast(
                context,
                NOTIFICATION_ID,
                wipeIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )

            val notification = NotificationCompat.Builder(context, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_shield_notification)
                .setContentTitle(context.getString(R.string.notification_session_title))
                .setContentText(context.getString(R.string.notification_session_text))
                .setPriority(NotificationCompat.PRIORITY_LOW)
                .setOngoing(true)
                .setAutoCancel(true)
                .setContentIntent(pendingIntent)
                .build()

            val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            manager.notify(NOTIFICATION_ID, notification)
        }

        fun cancelEraseNotification(context: Context) {
            val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            manager.cancel(NOTIFICATION_ID)
        }
    }
}
