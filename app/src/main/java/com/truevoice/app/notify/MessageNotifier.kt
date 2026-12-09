package com.truevoice.app.notify

import android.annotation.SuppressLint
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.Person
import com.truevoice.app.MainActivity

/**
 * "New message" notifications, one per friend, stacking recent lines WhatsApp-style.
 * Two paths can report the same message (the push from the server, and the app's own inbox listener when it
 * is running in the background), so each message id is only shown once.
 */
object MessageNotifier {
    private const val CHANNEL = "messages"

    /** Uid of the chat currently open on screen; no notifications for it. */
    @Volatile var activeChat: String? = null

    private val shown = LinkedHashSet<String>()
    private const val MAX_REMEMBERED = 500

    fun createChannel(ctx: Context) {
        ctx.getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL, "Messages", NotificationManager.IMPORTANCE_HIGH).apply {
                description = "New chat messages from friends"
            }
        )
    }

    private fun notificationId(peerUid: String) = 2000 + (peerUid.hashCode() and 0x0FFFFFFF)

    @SuppressLint("MissingPermission")
    fun show(ctx: Context, fromUid: String, fromName: String, text: String, messageId: String, timestamp: Long) {
        synchronized(shown) {
            if (!shown.add(messageId)) return
            if (shown.size > MAX_REMEMBERED) shown.remove(shown.first())
        }
        if (activeChat == fromUid) return
        val nmc = NotificationManagerCompat.from(ctx)
        if (!nmc.areNotificationsEnabled()) return

        val id = notificationId(fromUid)
        val sender = Person.Builder().setName(fromName).setKey(fromUid).build()
        // Add to the friend's existing notification, if it is still showing.
        val existing = ctx.getSystemService(NotificationManager::class.java)
            .activeNotifications.firstOrNull { it.id == id }?.notification
        val style = existing?.let { NotificationCompat.MessagingStyle.extractMessagingStyleFromNotification(it) }
            ?: NotificationCompat.MessagingStyle(Person.Builder().setName("You").build())
        style.addMessage(text, timestamp, sender)

        val open = PendingIntent.getActivity(
            ctx, id,
            Intent(ctx, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                .putExtra(MainActivity.EXTRA_CHAT_UID, fromUid),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        // On the lock screen, show only that a message arrived, not its text.
        val hidden = NotificationCompat.Builder(ctx, CHANNEL)
            .setSmallIcon(android.R.drawable.sym_action_chat)
            .setContentTitle("TrueVoice").setContentText("New message")
            .build()
        val n = NotificationCompat.Builder(ctx, CHANNEL)
            .setSmallIcon(android.R.drawable.sym_action_chat)
            .setContentTitle(fromName)
            .setContentText(text)
            .setStyle(style)
            .setCategory(NotificationCompat.CATEGORY_MESSAGE)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setPublicVersion(hidden)
            .setWhen(timestamp)
            .setAutoCancel(true)
            .setContentIntent(open)
            .build()
        nmc.notify(id, n)
    }

    /** Removes a friend's notification (when their chat is opened). */
    fun cancel(ctx: Context, peerUid: String) = NotificationManagerCompat.from(ctx).cancel(notificationId(peerUid))
}
