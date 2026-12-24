// SPDX-License-Identifier: MIT
package dev.zenithblue.panvklauncher

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.graphics.drawable.Icon
import android.os.IBinder
import android.os.PowerManager
import android.util.Log
import androidx.compose.runtime.snapshotFlow
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Keeps the app alive while the queue of [StoreInstall] loads a game, and shows the same as the Downloads page. It does no work itself:
 * without it, or when the user refuses notifications, the download goes on as long as Android lets the app run.
 *
 * It starts from a page of the app and is not sticky: after a kill the next start of the app continues. The limit of six hours a day
 * for downloads in Android 15 is for apps with targetSdk 35 or more; with that, onTimeout must pause the queue.
 */
class StoreDownloadService : Service() {
    companion object {
        private const val CHANNEL = "games"
        private const val ID = 1
        private const val ENDED = 2
        private const val PAUSE = "pause"

        /** After the start of a download: without one the service ends at once. */
        fun start(ctx: Context) {
            try { ctx.startForegroundService(Intent(ctx, StoreDownloadService::class.java)) }
            catch (e: RuntimeException) { Log.w("PanPlayDownload", "no download service", e) } // Android refuses it in the background
        }
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var follow: Job? = null
    private var wake: PowerManager.WakeLock? = null
    private var last = 0
    private val manager get() = getSystemService(NotificationManager::class.java)

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val queue = StoreInstall.queue(this)
        manager.createNotificationChannel(NotificationChannel(CHANNEL, "Game downloads", NotificationManager.IMPORTANCE_LOW))
        startForeground(ID, notification(queue))
        manager.cancel(ENDED)
        intent?.getStringExtra(PAUSE)?.let(queue::pause)
        last = startId
        if (follow?.isActive != true) follow = scope.launch {
            // No time limit: a large game can take hours, and onDestroy always releases it.
            @Suppress("WakelockTimeout")
            if (wake == null) wake = getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "PanPlay:download").apply { acquire() }
            var key = ""
            while (true) {
                key = queue.running?.key ?: break
                manager.notify(ID, notification(queue))
                // At once for another game or state, else as often as the page.
                withTimeoutOrNull(1000) { snapshotFlow { queue.running?.key }.first { it != key } }
            }
            // Ended by itself, maybe while nobody looked.
            queue.find(key)?.takeIf { it.state != LoadState.PAUSED || it.reason.isNotEmpty() }?.let { manager.notify(ENDED, ended(it)) }
            stopSelf(last) // not if the next download has already asked for the service
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        scope.cancel()
        wake?.release()
        super.onDestroy()
    }

    private fun open(stop: String = "") = PendingIntent.getActivity(
        this, if (stop.isEmpty()) 0 else 1, Intent(this, MainActivity::class.java).putExtra(DownloadsView.EXTRA, stop), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
    )

    private fun action(text: String, intent: PendingIntent) = Notification.Action.Builder(null as Icon?, text, intent).build()

    private fun notification(queue: DownloadQueue): Notification {
        val b = Notification.Builder(this, CHANNEL).setSmallIcon(android.R.drawable.stat_sys_download).setContentIntent(open()).setOngoing(true).setOnlyAlertOnce(true)
        val d = queue.running ?: return b.setContentTitle("Game downloads").build()
        val p = queue.progress
        val waiting = queue.all.count { it.state == LoadState.WAITING }
        if (waiting > 0) b.setSubText("$waiting waiting")
        val pause = Intent(this, StoreDownloadService::class.java).putExtra(PAUSE, d.key)
        return b.setContentTitle(d.game.title)
            .setContentText(listOf(loadText(d, p), loadFacts(d, p)).filter { it.isNotEmpty() }.joinToString(", "))
            .setProgress(100, ((p?.part ?: 0f) * 100).toInt(), p?.part == null)
            .addAction(action("Pause", PendingIntent.getForegroundService(this, 2, pause, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)))
            .addAction(action("Stop", open(d.key))) // the page asks first
            .build()
    }

    private fun ended(d: Download): Notification = Notification.Builder(this, CHANNEL).setSmallIcon(android.R.drawable.stat_sys_download_done)
        .setContentTitle(d.game.title).setContentText("${loadText(d, null)}. ${d.reason}".trim()).setStyle(Notification.BigTextStyle().bigText("${loadText(d, null)}. ${d.reason}".trim()))
        .setContentIntent(open()).setAutoCancel(true).build()
}
