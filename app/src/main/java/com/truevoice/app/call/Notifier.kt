package com.truevoice.app.call

import android.annotation.SuppressLint
import android.app.*
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.truevoice.app.MainActivity

object Notifier {
    private const val CH_INCOMING = "incoming_calls"
    private const val CH_ONGOING = "ongoing_call"
    private const val ID_INCOMING = 1001
    const val ID_ONGOING = 1002

    fun createChannels(ctx: Context) {
        val nm = ctx.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(CH_INCOMING, "Incoming calls", NotificationManager.IMPORTANCE_HIGH).apply {
                lockscreenVisibility = Notification.VISIBILITY_PUBLIC
                setSound(null, null) // CallManager plays the ringtone itself
            })
        nm.createNotificationChannel(
            NotificationChannel(CH_ONGOING, "Ongoing call", NotificationManager.IMPORTANCE_LOW))
    }

    private fun openApp(ctx: Context): PendingIntent = PendingIntent.getActivity(
        ctx, 0,
        Intent(ctx, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            .putExtra(MainActivity.EXTRA_INCOMING, true),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
    )

    @SuppressLint("MissingPermission")
    fun showIncoming(ctx: Context, peer: String) {
        val pi = openApp(ctx)
        val n = NotificationCompat.Builder(ctx, CH_INCOMING)
            .setSmallIcon(android.R.drawable.sym_call_incoming)
            .setContentTitle("Incoming call").setContentText(peer)
            .setCategory(NotificationCompat.CATEGORY_CALL)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setOngoing(true).setContentIntent(pi).setFullScreenIntent(pi, true)
            .build()
        NotificationManagerCompat.from(ctx).notify(ID_INCOMING, n)
    }

    fun cancelIncoming(ctx: Context) = NotificationManagerCompat.from(ctx).cancel(ID_INCOMING)

    fun ongoing(ctx: Context, peer: String): Notification {
        val hangup = PendingIntent.getService(
            ctx, 1, Intent(ctx, CallService::class.java).setAction(CallService.ACTION_HANGUP),
            PendingIntent.FLAG_IMMUTABLE)
        return NotificationCompat.Builder(ctx, CH_ONGOING)
            .setSmallIcon(android.R.drawable.sym_action_call)
            .setContentTitle("TrueVoice call").setContentText(peer)
            .setCategory(NotificationCompat.CATEGORY_CALL)
            .setOngoing(true).setContentIntent(openApp(ctx))
            .addAction(0, "Hang up", hangup)
            .build()
    }
}
