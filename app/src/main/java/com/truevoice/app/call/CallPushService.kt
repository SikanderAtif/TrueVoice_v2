package com.truevoice.app.call

import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage
import com.truevoice.app.TrueVoiceApp
import com.truevoice.app.data.PushTokens
import com.truevoice.app.notify.MessageNotifier
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.time.Duration.Companion.seconds

/**
 * Receives the high-priority "call" push from the ringCallee Cloud Function. If the app was closed, Android has just
 * started our process for this: TrueVoiceApp.onCreate signs in and starts the inbox listener, which picks up the
 * offer and rings via CallManager. We show the incoming-call notification immediately and keep the process alive
 * until CallManager has taken over.
 */
class CallPushService : FirebaseMessagingService() {
    private companion object { val HANDOFF_TIMEOUT = 12.seconds }

    override fun onNewToken(token: String) {
        val uid = FirebaseAuth.getInstance().currentUser?.uid ?: return
        PushTokens.save(uid, token)
    }

    override fun onMessageReceived(message: RemoteMessage) {
        if (message.data["type"] == "message") { showMessage(message.data); return }
        if (message.data["type"] != "call") return
        val cm = (application as TrueVoiceApp).callManager
        val st = cm.state.value
        if (st !is CallState.Idle && st !is CallState.Ended) return   // app was running and already handled it

        Notifier.showIncoming(this, message.data["callerName"] ?: "Incoming call")
        // Runs on a background thread; blocking here keeps the freshly started process alive.
        val ringing = runBlocking {
            withTimeoutOrNull(HANDOFF_TIMEOUT) { cm.state.first { it is CallState.Incoming } }
        }
        if (ringing == null) Notifier.cancelIncoming(this)   // offer expired or caller already hung up
    }

    /** New chat message from a friend (sent by the Vercel /api/message route). */
    private fun showMessage(data: Map<String, String>) {
        val me = FirebaseAuth.getInstance().currentUser ?: return   // signed out on this phone: ignore
        val fromUid = data["fromUid"] ?: return
        val messageId = data["messageId"] ?: return
        if (fromUid == me.uid) return
        MessageNotifier.show(
            this, fromUid,
            fromName = data["fromName"] ?: "New message",
            text = data["text"] ?: "",
            messageId = messageId,
            timestamp = data["sentAt"]?.toLongOrNull() ?: System.currentTimeMillis()
        )
    }
}
