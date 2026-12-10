package com.truevoice.app.data

import android.content.Context
import android.util.Log
import com.google.firebase.Firebase
import com.google.firebase.firestore.DocumentChange
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.ListenerRegistration
import com.google.firebase.firestore.firestore
import com.truevoice.app.net.MessagePush
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import java.util.UUID

/**
 * Text chat between friends, WhatsApp-style:
 *  - History lives only on the phone ([ChatStore]).
 *  - Firestore is just a mailbox: the sender writes chatInbox/{recipientUid}/msgs/{id};
 *    the recipient's phone saves it locally and deletes it from the cloud right away.
 *  Cost per message: 1 write + 1 read + 1 delete (+1 rule lookup), whatever the history size.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class Messenger(
    private val context: Context,
    /** Called for each newly received message (used to show a notification). */
    private val onIncoming: (ChatMessage) -> Unit = {},
) {
    companion object {
        const val MAX_LENGTH = 2000
        private const val TAG = "Messenger"
    }

    private val db get() = Firebase.firestore
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val store = MutableStateFlow<ChatStore?>(null)
    private var myUid: String? = null
    private var listener: ListenerRegistration? = null

    private fun inbox(uid: String) = db.collection("chatInbox").document(uid).collection("msgs")

    /** Opens this account's chat history and starts receiving. Safe to call repeatedly. */
    fun start(uid: String) {
        if (myUid == uid) return
        stop()
        val s = ChatStore(context, uid)
        myUid = uid
        store.value = s
        listener = inbox(uid).addSnapshotListener { snap, err ->
            if (err != null) { Log.w(TAG, "inbox listener", err); return@addSnapshotListener }
            val docs = snap?.documentChanges?.filter { it.type == DocumentChange.Type.ADDED }?.map { it.document }
            if (!docs.isNullOrEmpty()) scope.launch { receive(s, docs) }
        }
        // Messages still "sending" when the app last closed: Firestore kept them queued, so mark them
        // sent once the queue has reached the server.
        scope.launch {
            val pending = runCatching { s.idsWithStatus(MessageStatus.SENDING) }.getOrDefault(emptyList())
            if (pending.isNotEmpty()) db.waitForPendingWrites().addOnSuccessListener {
                scope.launch { runCatching { pending.forEach { if (s.get(it)?.status == MessageStatus.SENDING) s.setStatus(it, MessageStatus.SENT) } } }
            }
        }
    }

    /** Stops receiving and closes the history (on sign-out). Messages stay on the phone. */
    fun stop() {
        listener?.remove()
        listener = null
        val old = store.value
        store.value = null   // screens switch to empty lists before the database closes
        old?.close()
        myUid = null
    }

    fun messages(peerUid: String): Flow<List<ChatMessage>> =
        store.flatMapLatest { it?.messagesFlow(peerUid) ?: flowOf(emptyList()) }

    /** The chat list: latest message and unread count per friend, most recent first. */
    fun conversations(): Flow<List<Conversation>> =
        store.flatMapLatest { it?.conversationsFlow() ?: flowOf(emptyList()) }

    fun markRead(peerUid: String) {
        val s = store.value ?: return
        scope.launch { runCatching { s.markRead(peerUid) } }
    }

    /** Deletes messages from this phone only; the other person keeps their copy. */
    fun deleteMessages(ids: Collection<String>) {
        val s = store.value ?: return
        scope.launch { runCatching { s.deleteMessages(ids) }.onFailure { Log.w(TAG, "delete messages", it) } }
    }

    /** Deletes whole chats from this phone only. */
    fun deleteChats(peerUids: Collection<String>) {
        val s = store.value ?: return
        scope.launch { runCatching { s.deleteChats(peerUids) }.onFailure { Log.w(TAG, "delete chats", it) } }
    }

    fun send(peerUid: String, text: String) {
        val s = store.value ?: return
        val me = myUid ?: return
        val clean = text.trim().take(MAX_LENGTH)
        if (clean.isEmpty()) return
        val id = UUID.randomUUID().toString()
        scope.launch {
            runCatching {
                s.insert(ChatMessage(id, peerUid, true, clean, System.currentTimeMillis(), MessageStatus.SENDING))
                upload(s, me, id, peerUid, clean)
            }.onFailure { Log.w(TAG, "send", it) }
        }
    }

    /** Re-sends a message that failed (for example, because you were not friends at the time). */
    fun retry(messageId: String) {
        val s = store.value ?: return
        val me = myUid ?: return
        scope.launch {
            runCatching {
                val m = s.get(messageId) ?: return@launch
                if (!m.outgoing || m.status != MessageStatus.FAILED) return@launch
                s.setStatus(m.id, MessageStatus.SENDING)
                upload(s, me, m.id, m.peerUid, m.text)
            }
        }
    }

    /** Not awaited: offline, Firestore queues the write and sends it when back online. */
    private fun upload(s: ChatStore, me: String, id: String, peerUid: String, text: String) {
        inbox(peerUid).document(id)
            .set(mapOf("from" to me, "text" to text, "sentAt" to FieldValue.serverTimestamp()))
            .addOnSuccessListener {
                scope.launch {
                    runCatching { s.setStatus(id, MessageStatus.SENT) }
                    MessagePush.notify(peerUid, id, text)   // wakes their phone if the app is closed
                }
            }
            .addOnFailureListener { e ->
                Log.w(TAG, "upload", e)
                scope.launch { runCatching { s.setStatus(id, MessageStatus.FAILED) } }
            }
    }

    private fun receive(s: ChatStore, docs: List<DocumentSnapshot>) {
        runCatching {
            docs.chunked(400).forEach { chunk ->   // Firestore batches hold at most 500 writes
                val batch = db.batch()
                for (d in chunk) {
                    val from = d.getString("from")
                    val text = d.getString("text")
                    if (from != null && text != null) {
                        val ts = d.getTimestamp("sentAt", DocumentSnapshot.ServerTimestampBehavior.ESTIMATE)
                            ?.toDate()?.time ?: System.currentTimeMillis()
                        val m = ChatMessage(d.id, from, false, text.take(MAX_LENGTH), ts, MessageStatus.RECEIVED)
                        if (s.insert(m)) runCatching { onIncoming(m) }
                    }
                    batch.delete(d.reference)   // saved on the phone, so remove it from the cloud
                }
                batch.commit().addOnFailureListener { Log.w(TAG, "inbox cleanup", it) }
            }
        }.onFailure { Log.w(TAG, "receive", it) }
    }
}
