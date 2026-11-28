package com.truevoice.app.net

import android.util.Log
import com.google.firebase.Firebase
import com.google.firebase.firestore.DocumentChange
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.ListenerRegistration
import com.google.firebase.firestore.MetadataChanges
import com.google.firebase.firestore.firestore
import kotlinx.coroutines.flow.*
import org.json.JSONObject

/**
 * Call signaling (offer/answer/ice/hangup/reject) over Firestore — no server needed (free Spark plan).
 *
 *   inbox/{recipientUid}/msgs/{autoId}  { from, type, body: "<JSON message>", createdAt: serverTimestamp }
 *
 * Each user listens to their own inbox and deletes messages once read. firestore.rules force `from` to be the
 * sender's real uid, so a caller's identity can't be spoofed. Media never goes through Firestore (WebRTC P2P).
 */
class SignalingClient {
    private companion object {
        const val TAG = "Signaling"
        /** Older messages are leftovers from calls that are already over (e.g. while this user was offline). */
        const val MAX_AGE_MS = 60_000L
    }

    private val db = Firebase.firestore
    private val _messages = MutableSharedFlow<JSONObject>(extraBufferCapacity = 64)
    val messages: SharedFlow<JSONObject> = _messages.asSharedFlow()

    private val _connected = MutableStateFlow(false)
    /** True while the inbox listener is in sync with the server (not just serving the offline cache). */
    val connected: StateFlow<Boolean> = _connected.asStateFlow()

    @Volatile private var me: String? = null
    private var registration: ListenerRegistration? = null
    val running: Boolean get() = registration != null

    private fun inbox(uid: String) = db.collection("inbox").document(uid).collection("msgs")

    fun start(myUid: String) {
        stop()
        me = myUid
        registration = inbox(myUid).orderBy("createdAt")
            .addSnapshotListener(MetadataChanges.INCLUDE) { snap, err ->
                if (err != null) { Log.w(TAG, "inbox listener failed", err); _connected.value = false; return@addSnapshotListener }
                if (snap == null) return@addSnapshotListener
                _connected.value = !snap.metadata.isFromCache

                // Offers first, so ICE that committed in the same instant is never seen before its call exists.
                val added = snap.documentChanges.filter { it.type == DocumentChange.Type.ADDED }
                    .sortedBy { if (it.document.getString("type") == "offer") 0 else 1 }
                for (change in added) {
                    val d = change.document
                    d.reference.delete()   // consume
                    val ts = d.getTimestamp("createdAt")?.toDate()?.time ?: continue
                    if (System.currentTimeMillis() - ts > MAX_AGE_MS) continue
                    val from = d.getString("from") ?: continue
                    val body = runCatching { JSONObject(d.getString("body").orEmpty()) }.getOrNull() ?: continue
                    body.put("from", from)   // trusted value (enforced by rules), never the client-supplied one
                    _messages.tryEmit(body)
                }
            }
    }

    /** Delivers [obj] to the inbox of `obj.to`. Firestore queues it if briefly offline. */
    fun send(obj: JSONObject): Boolean {
        val from = me ?: return false
        val to = obj.optString("to").takeIf { it.isNotBlank() } ?: return false
        val type = obj.optString("type")
        inbox(to).add(mapOf(
            "from" to from,
            "type" to type,
            "body" to obj.toString(),
            "createdAt" to FieldValue.serverTimestamp(),
        )).addOnFailureListener { Log.w(TAG, "send '$type' failed", it) }
        return true
    }

    fun stop() {
        registration?.remove(); registration = null
        me = null
        _connected.value = false
    }
}
