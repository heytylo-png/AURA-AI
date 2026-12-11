package com.example.ai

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
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.example.R

/**
 * Keeps a reply alive when the user leaves the app mid-answer.
 *
 * Without it, Android cuts a background app's network after it leaves the screen, so a reply that was
 * still streaming (or between tool steps) failed with "Unable to resolve host". While a reply is being
 * written this runs as a short foreground service with a quiet "Starai is replying…" notification; it
 * stops as soon as the reply ends. Android allows a short service about 3 minutes; past that it stops
 * itself (the reply then fails as before, with the same honest notice).
 */
class ReplyKeepAliveService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val name = intent?.getStringExtra(EXTRA_NAME)?.takeIf { it.isNotBlank() } ?: "Starai"
        try {
            ServiceCompat.startForeground(
                this, NOTIFICATION_ID, notification(this, name),
                if (Build.VERSION.SDK_INT >= 34) ServiceInfo.FOREGROUND_SERVICE_TYPE_SHORT_SERVICE else 0
            )
        } catch (e: Exception) {
            // Not allowed right now (e.g. started from the background): the reply carries on without it.
            Log.w(TAG, "Couldn't keep the reply alive in the background", e)
            stopSelf()
        }
        return START_NOT_STICKY
    }

    /** Android's time limit for a short service: stop at once (required, or Android treats it as hung). */
    override fun onTimeout(startId: Int) {
        stopSelf()
    }

    override fun onTimeout(startId: Int, fgsType: Int) {
        stopSelf()
    }

    companion object {
        private const val TAG = "ReplyKeepAlive"
        private const val CHANNEL_ID = "aura_reply_in_progress"
        private const val NOTIFICATION_ID = 4108
        private const val EXTRA_NAME = "name"

        /** Call when a reply starts (the app is on screen then, which Android requires). Never throws. */
        fun start(context: Context, aiName: String) {
            try {
                ContextCompat.startForegroundService(
                    context, Intent(context, ReplyKeepAliveService::class.java).putExtra(EXTRA_NAME, aiName)
                )
            } catch (e: Exception) {
                Log.w(TAG, "Couldn't start reply keep-alive", e)
            }
        }

        /** Call when the reply ends, fails or is cancelled. Never throws. */
        fun stop(context: Context) {
            try {
                context.stopService(Intent(context, ReplyKeepAliveService::class.java))
            } catch (e: Exception) {
                Log.w(TAG, "Couldn't stop reply keep-alive", e)
            }
        }

        private fun notification(context: Context, name: String): Notification {
            if (Build.VERSION.SDK_INT >= 26) {
                context.getSystemService(NotificationManager::class.java)?.createNotificationChannel(
                    NotificationChannel(CHANNEL_ID, "Reply in progress", NotificationManager.IMPORTANCE_LOW).apply {
                        description = "Shown while a reply finishes after you leave the app."
                        setShowBadge(false)
                    }
                )
            }
            val open = context.packageManager.getLaunchIntentForPackage(context.packageName)?.let {
                PendingIntent.getActivity(context, 0, it, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            }
            return NotificationCompat.Builder(context, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_stat_todo)
                .setContentTitle("$name is replying…")
                .setContentText("Her answer will be waiting when you come back.")
                .setOngoing(true)
                .setSilent(true)
                .setPriority(NotificationCompat.PRIORITY_LOW)
                .setContentIntent(open)
                .build()
        }
    }
}
