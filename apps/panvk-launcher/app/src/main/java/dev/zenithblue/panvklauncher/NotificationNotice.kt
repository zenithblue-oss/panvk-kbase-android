// SPDX-License-Identifier: MIT
package dev.zenithblue.panvklauncher

import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.provider.Settings
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect

/** [importance]: of the channel, null before the first download. */
internal fun notificationsBlocked(enabled: Boolean, importance: Int?) = !enabled || importance == NotificationManager.IMPORTANCE_NONE

private fun downloadsBlocked(ctx: Context) = ctx.getSystemService(NotificationManager::class.java)
    .let { notificationsBlocked(it.areNotificationsEnabled(), it.getNotificationChannel(StoreDownloadService.CHANNEL)?.importance) }

/** Nothing, or one line while Android hides the notification of the downloads. It never asks by itself. */
@Composable
fun NotificationNotice(modifier: Modifier = Modifier) {
    val ctx = LocalContext.current
    var blocked by remember { mutableStateOf(downloadsBlocked(ctx)) }
    LifecycleResumeEffect(Unit) { // back from Android's settings
        blocked = downloadsBlocked(ctx)
        onPauseOrDispose { }
    }
    if (!blocked) return
    Card(modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer, contentColor = MaterialTheme.colorScheme.onSecondaryContainer)) {
        Row(Modifier.padding(start = 16.dp, end = 4.dp, top = 4.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("Notifications of PanPlay are blocked. Downloads work, but you cannot see them outside the app.", Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
            TextButton(onClick = {
                StoreDownloadService.channel(ctx) // Android has no switch for an app without a channel
                ctx.startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, ctx.packageName))
            }, modifier = Modifier.heightIn(min = 48.dp)) { Text("Allow") }
        }
    }
}
