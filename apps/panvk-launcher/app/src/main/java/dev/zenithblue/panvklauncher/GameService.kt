// SPDX-License-Identifier: MIT
package dev.zenithblue.panvklauncher

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.drawable.Icon
import android.os.Build
import android.os.IBinder
import android.os.Process
import android.util.Log
import androidx.annotation.StringRes
import androidx.compose.ui.graphics.asAndroidBitmap

/**
 * Keeps the app alive while a Windows program with a picture runs, and shows which one. It does no work itself: [ContainerManager]
 * starts it with the session and ends it with the session. A program runs without it when Android refuses it.
 */
class GameService : Service() {
    companion object {
        private const val CHANNEL = "running"
        private const val ID = 3 // 1 and 2: StoreDownloadService
        /** Of the running session. */
        @Volatile private var note: Notification? = null
        private lateinit var opts: LaunchOptions
        private var since = 0L
        /** The user swiped the app away, and that ended the last session: nothing may open after it. */
        @Volatile var swiped = false; private set

        private fun manager(ctx: Context) = ctx.getSystemService(NotificationManager::class.java)

        /** The first channel of the app makes Android 13 and newer ask whether it may show notifications. */
        fun channel(ctx: Context) = manager(ctx).createNotificationChannel(
            NotificationChannel(CHANNEL, Lang.s(R.string.game_channel), NotificationManager.IMPORTANCE_LOW).apply { setShowBadge(false) }
        )

        /** From the thread that runs the session. startService and not startForegroundService: that one ends the app if [stop] comes first. */
        @Synchronized fun start(ctx: Context, opts: LaunchOptions) {
            swiped = false
            try {
                val m = manager(ctx)
                if (wouldAsk(Build.VERSION.SDK_INT, m.areNotificationsEnabled(), m.notificationChannels.size)) return
                this.opts = opts
                since = System.currentTimeMillis()
                show(ctx)
            } catch (e: RuntimeException) { Log.w("PanPlay", "no game service", e) } // Android refuses it in the background
        }

        private fun show(ctx: Context) {
            channel(ctx)
            note = notification(ctx, opts)
            ctx.startService(Intent(ctx, GameService::class.java))
        }

        /** The channel, if there is one, and the notification of a running game in the language of the app. */
        @Synchronized fun renew(ctx: Context) {
            try {
                if (note != null) show(ctx) else if (manager(ctx).getNotificationChannel(CHANNEL) != null) channel(ctx)
            } catch (e: RuntimeException) { Log.w("PanPlay", "game notification not renewed", e) }
        }

        @Synchronized fun stop(ctx: Context) {
            note = null
            ctx.stopService(Intent(ctx, GameService::class.java))
        }

        private fun notification(ctx: Context, opts: LaunchOptions): Notification {
            val game = GameSession.shortcutId?.let { ShortcutStore.find(ctx, it) }
            val driver = DriverManager.chosen(ctx, DriverManager.getDrivers(ctx), opts.driverId)?.label.orEmpty()
            val lines = gameLines(ContainerManager.lastComponents, driver, RenderApi.norm(opts.env["PANPLAY_RENDER_API"] ?: opts.renderApi))
                .map { (line, value) -> if (line == GameLine.API) value else Lang.s(R.string.common_label_value, Lang.s(line.title), value) } // the API has its name in the value
            // The other display server is another app: stopping is on PanPlay's own page then.
            val display = if (DisplayServer.mode(ctx) == DisplayServer.Mode.BUILTIN) Intent(ctx, XServerActivity::class.java) else null
            val app = Intent(ctx, MainActivity::class.java)
            val back = open(ctx, 0, display ?: ctx.packageManager.getLaunchIntentForPackage(DisplayServer.PACKAGE) ?: app)
            val stop = open(ctx, 1, display?.let { Intent(it).putExtra(XServerActivity.STOP, true) } ?: app)
            return Notification.Builder(ctx, CHANNEL).setSmallIcon(R.drawable.ic_notification).setLargeIcon(picture(ctx, game))
                .setContentTitle(GameSession.name).setContentText(lines.joinToString(Lang.s(R.string.common_comma)))
                .setStyle(Notification.BigTextStyle().bigText(lines.joinToString("\n")))
                .setSubText(if (game != null && BuiltinTests.isBuiltin(game)) Lang.s(R.string.game_is_test) else null)
                .setWhen(since).setShowWhen(true).setUsesChronometer(true).setOngoing(true)
                .setContentIntent(back)
                .addAction(Notification.Action.Builder(null as Icon?, Lang.s(R.string.game_return), back).build())
                .addAction(Notification.Action.Builder(null as Icon?, Lang.s(R.string.game_stop), stop).build()) // the game screen asks first
                .build()
        }

        /** Brings the screen that is there to the front. */
        private fun open(ctx: Context, code: Int, to: Intent) = PendingIntent.getActivity(
            ctx, code, to.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        /** As [GameIcon]: the cover, else the icon of the program. Never from the network. */
        private fun picture(ctx: Context, g: Shortcut?): Bitmap? = when {
            g == null -> null
            g.icon == "res:ic_directx_cube" -> BitmapFactory.decodeResource(ctx.resources, R.drawable.ic_directx_cube)
            else -> Covers.local(ctx, g.store, g.storeId)?.asAndroidBitmap()?.copy(Bitmap.Config.ARGB_8888, false) // is in GPU memory
                ?: ShortcutStore.iconFile(ctx, g)?.let { BitmapFactory.decodeFile(it.path) }
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        note?.let { startForeground(ID, it) } // null: the session has ended already, and stopService is on its way
        return START_NOT_STICKY
    }

    /** Without this service Android ended the app here, and the game with it. */
    override fun onTaskRemoved(rootIntent: Intent?) {
        swiped = true
        val app = applicationContext
        Thread({
            ContainerManager.exitSession(app)
            if (GameLoop.active) Process.killProcess(Process.myPid()) // else it starts the next pass without a screen
        }, "exit-session").start()
    }
}

/** True if a new channel would open Android's question about notifications, which must not be over a game or hold up a test. */
internal fun wouldAsk(sdk: Int, enabled: Boolean, channels: Int) = sdk >= 33 && !enabled && channels == 0

/** A line of [gameLines]. */
internal enum class GameLine(@param:StringRes val title: Int) { DRIVER(R.string.session_driver), API(R.string.session_api), PROTON(R.string.session_proton) }

/** What the session uses, for the notification and the game menu, in the language of the app. [used]: component type to version. [api]: the choice of the game, see [RenderApi]. */
internal fun gameLines(used: Map<String, String>, driver: String, api: String): List<Pair<GameLine, String>> {
    fun version(type: String) = used[type]?.takeIf { it != "none" }?.let(::versionLabel)
    // Mesa is in [used] only when the session got the OpenGL stack: the game or WineD3D draws with it then.
    val dx = version(RenderApi.MESA_TYPE)?.let { "OpenGL (Mesa Zink $it)" } ?: Lang.list(listOfNotNull(
        version("DXVK")?.takeIf { api == RenderApi.AUTO || api == RenderApi.DXVK }?.let { "DXVK $it" },
        version("VKD3D")?.takeIf { api == RenderApi.AUTO || api == RenderApi.VKD3D }?.let { "vkd3d-proton $it" }
    ))
    // The driver first: the closed notification has room for about one of them.
    return listOf(GameLine.DRIVER to driver, GameLine.API to dx, GameLine.PROTON to version("Proton")?.let { "Proton $it" }.orEmpty()).filter { it.second.isNotEmpty() }
}
