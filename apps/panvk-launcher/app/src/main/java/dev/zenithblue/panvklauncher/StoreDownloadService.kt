// SPDX-License-Identifier: MIT
package dev.zenithblue.panvklauncher

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.IBinder
import android.os.PowerManager
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Keeps the app alive while [StoreInstall.task] works, and shows its progress. It does no work itself: without it, or when the
 * user refuses notifications, the download goes on as long as Android lets the app run.
 */
class StoreDownloadService : Service() {
    companion object {
        private const val CHANNEL = "games"
        private const val ID = 1

        /** After the start of the task: without a task the service ends at once. */
        fun start(ctx: Context) {
            try { ctx.startForegroundService(Intent(ctx, StoreDownloadService::class.java)) }
            catch (e: RuntimeException) { Log.w("PanPlayDownload", "no download service", e) } // Android refuses it in the background
        }
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var follow: Job? = null
    private var wake: PowerManager.WakeLock? = null
    private var last = 0

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        getSystemService(NotificationManager::class.java)
            .createNotificationChannel(NotificationChannel(CHANNEL, "Game downloads", NotificationManager.IMPORTANCE_LOW))
        startForeground(ID, notification(StoreInstall.task.progress))
        last = startId
        if (follow?.isActive != true) follow = scope.launch {
            // No time limit: a large game can take hours, and onDestroy always releases it.
            @Suppress("WakelockTimeout")
            if (wake == null) wake = getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "PanPlay:download").apply { acquire() }
            while (true) {
                val p = StoreInstall.task.progress ?: break
                getSystemService(NotificationManager::class.java).notify(ID, notification(p))
                delay(1000)
            }
            stopSelf(last) // not if the next download has already asked for the service
        }
        return START_NOT_STICKY // after a kill the user taps Continue
    }

    override fun onDestroy() {
        scope.cancel()
        wake?.release()
        super.onDestroy()
    }

    private fun notification(p: Pair<String, Float?>?): Notification = Notification.Builder(this, CHANNEL)
        .setSmallIcon(android.R.drawable.stat_sys_download)
        .setContentTitle(p?.first ?: "Game download")
        .setProgress(100, ((p?.second ?: 0f) * 100).toInt(), p?.second == null)
        .setContentIntent(PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE))
        .setOngoing(true).setOnlyAlertOnce(true)
        .build()
}
