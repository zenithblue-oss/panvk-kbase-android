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
        internal const val CHANNEL = "games"
        private const val ID = 1
        private const val ENDED = 2
        // Extras: the key of a download, or "" for all.
        private const val PAUSE = "pause"
        private const val GO_ON = "continue"

        private fun manager(ctx: Context) = ctx.getSystemService(NotificationManager::class.java)

        fun channel(ctx: Context) = manager(ctx).createNotificationChannel(NotificationChannel(CHANNEL, Lang.s(R.string.downloads_channel), NotificationManager.IMPORTANCE_LOW))

        /** The name of the channel, if there is one, in the language of the app. */
        fun renew(ctx: Context) { if (manager(ctx).getNotificationChannel(CHANNEL) != null) channel(ctx) }

        /** The files of a stopped download are gone: nothing to continue. */
        fun forgetEnded(ctx: Context) = manager(ctx).cancel(ENDED)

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
    /** Key of the download that was paused in the notification: it stays there, to be continued. */
    private var paused: String? = null
    private var pausedAll = false
    private val manager get() = manager(this)

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val queue = StoreInstall.queue(this)
        channel(this)
        intent?.getStringExtra(GO_ON)?.let { if (it.isEmpty()) queue.resumeAll() else queue.resume(it) }
        startForeground(ID, notification(queue))
        manager.cancel(ENDED)
        intent?.getStringExtra(PAUSE)?.let {
            paused = it.ifEmpty { queue.running?.key }
            pausedAll = it.isEmpty()
            if (pausedAll) queue.pauseAll() else queue.pause(it)
        }
        last = startId
        val first = queue.running?.key.orEmpty() // it can end before the loop below sees it, and its reason must be shown
        if (follow?.isActive != true) follow = scope.launch {
            // No time limit: a large game can take hours, and onDestroy always releases it.
            @Suppress("WakelockTimeout")
            if (wake == null) wake = getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "PanPlay:download").apply { acquire() }
            var key = first
            while (true) {
                key = queue.running?.key ?: break
                manager.notify(ID, notification(queue))
                // At once for another game or state, else as often as the page.
                withTimeoutOrNull(1000) { snapshotFlow { queue.running?.key }.first { it != key } }
            }
            // Ended by itself, maybe while nobody looked.
            queue.find(key)?.takeIf { it.state != LoadState.PAUSED || it.reason.isNotEmpty() || it.key == paused }?.let { manager.notify(ENDED, ended(it)) }
            stopSelf(last) // not if the next download has already asked for the service
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        scope.cancel()
        wake?.release()
        super.onDestroy()
    }

    /** Brings the activity that is there to the front, also from behind a game. */
    private fun open(stop: String = "") = PendingIntent.getActivity(
        this, if (stop.isEmpty()) 0 else 1,
        Intent(this, MainActivity::class.java).putExtra(DownloadsView.EXTRA, stop).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
    )

    private fun action(text: String, intent: PendingIntent) = Notification.Action.Builder(null as Icon?, text, intent).build()

    /** [what]: [PAUSE] or [GO_ON]. */
    private fun action(text: String, code: Int, what: String, key: String) = action(text, PendingIntent.getForegroundService(
        this, code, Intent(this, StoreDownloadService::class.java).putExtra(what, key), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
    ))

    private fun notification(queue: DownloadQueue): Notification {
        val b = Notification.Builder(this, CHANNEL).setSmallIcon(R.drawable.ic_notification).setContentIntent(open()).setOngoing(true).setOnlyAlertOnce(true)
        val d = queue.running ?: return b.setContentTitle(Lang.s(R.string.downloads_channel)).build()
        val p = queue.progress
        val waiting = queue.all.count { it.state == LoadState.WAITING }
        val lines = loadLines(d, p, waiting)
        // Android shows three buttons at most. After "Pause this" the next game starts.
        b.addAction(action(Lang.s(if (waiting > 0) R.string.downloads_pause_this else R.string.downloads_pause), 2, PAUSE, d.key))
        if (waiting > 0) b.addAction(action(Lang.s(R.string.downloads_pause_all), 4, PAUSE, ""))
        return b.setContentTitle(d.game.title)
            .setSubText(StoreBrand.of(d.store)?.title)
            .setContentText(Lang.line(lines, ", ")).setStyle(Notification.BigTextStyle().bigText(lines.joinToString("\n")))
            .setProgress(100, ((p?.part ?: 0f) * 100).toInt(), p?.part == null)
            .addAction(action(Lang.s(R.string.common_stop), open(d.key))) // the page asks first
            .build()
    }

    private fun ended(d: Download): Notification {
        val text = loadText(d, null).let { if (d.reason.isEmpty()) it else Lang.s(R.string.downloads_state_reason, it, d.reason) }
        val b = Notification.Builder(this, CHANNEL).setSmallIcon(R.drawable.ic_notification).setContentTitle(d.game.title).setSubText(StoreBrand.of(d.store)?.title)
            .setContentText(text).setStyle(Notification.BigTextStyle().bigText(text)).setContentIntent(open()).setAutoCancel(true)
        if (d.state == LoadState.DONE) return b.build()
        val all = pausedAll && d.key == paused
        return b.addAction(action(if (all) Lang.s(R.string.downloads_continue_all) else goOnText(d), 3, GO_ON, if (all) "" else d.key)).addAction(action(Lang.s(R.string.common_stop), open(d.key))).build()
    }
}
