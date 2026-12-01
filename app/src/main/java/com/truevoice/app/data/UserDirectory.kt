package com.truevoice.app.data

import com.google.firebase.Firebase
import com.google.firebase.firestore.FieldPath
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.firestore
import kotlinx.coroutines.tasks.await
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow

data class UserHit(val uid: String, val displayName: String, val photoUrl: String? = null)
data class FriendRequest(val uid: String, val name: String)

class NameTakenException : Exception("That display name is already taken.")

/**
 * Display names live in Firestore (free Spark plan):
 *   users/{uid}             { displayName, displayNameLower }     -> my profile
 *   usernames/{lowercase}   { uid, displayName }                  -> uniqueness + search
 * The document ID of `usernames` is the lowercase name, so two users can never hold the same name
 * (case-insensitive). firestore.rules enforces this server-side; the client checks are only for UX.
 */
class UserDirectory {
    companion object {
        private val NAME_RE = Regex("^[A-Za-z0-9_.]{3,20}$")

        /** @return an error message, or null when [name] is a valid display name. */
        fun validate(name: String): String? = when {
            name.length < 3 -> "At least 3 characters"
            name.length > 20 -> "At most 20 characters"
            !NAME_RE.matches(name) -> "Only letters, numbers, _ and ."
            else -> null
        }

        fun key(name: String): String = name.trim().lowercase(Locale.ROOT)
    }

    private val db = Firebase.firestore
    private val users get() = db.collection("users")
    private val usernames get() = db.collection("usernames")
    private val names = ConcurrentHashMap<String, String>()   // uid -> displayName

    /** My own display name, or null if I haven't picked one yet. */
    suspend fun myName(uid: String): String? =
        users.document(uid).get().await().getString("displayName")?.also { names[uid] = it }

    suspend fun isAvailable(name: String): Boolean = !usernames.document(key(name)).get().await().exists()

    /** Atomically updates profile [name] for [uid] (and releases previous name if changed), plus photoUrl. */
    suspend fun updateProfile(uid: String, name: String, photoUrl: String? = null) {
        val key = key(name)
        val nameRef = usernames.document(key)
        val userRef = users.document(uid)
        try {
            db.runTransaction { tx ->
                val existing = tx.get(nameRef)
                val oldUser = tx.get(userRef)
                val oldKey = oldUser.getString("displayNameLower")
                
                if (oldKey != key) {
                    if (existing.exists() && existing.getString("uid") != uid) throw NameTakenException()
                    if (oldKey != null) tx.delete(usernames.document(oldKey))
                    val newNameData = mutableMapOf<String, Any>("uid" to uid, "displayName" to name)
                    photoUrl?.let { newNameData["photoUrl"] = it } ?: oldUser.getString("photoUrl")?.let { newNameData["photoUrl"] = it }
                    tx.set(nameRef, newNameData)
                } else if (photoUrl != null) {
                    tx.update(nameRef, "photoUrl", photoUrl)
                }
                
                val userData = mutableMapOf<String, Any>("displayName" to name, "displayNameLower" to key)
                photoUrl?.let { userData["photoUrl"] = it } ?: oldUser.getString("photoUrl")?.let { userData["photoUrl"] = it }
                tx.set(userRef, userData)
            }.await()
        } catch (e: FirebaseFirestoreException) {
            // Lost a race with someone else claiming the same name -> rules reject the write.
            if (e.code == FirebaseFirestoreException.Code.PERMISSION_DENIED) throw NameTakenException()
            throw (e.cause as? NameTakenException) ?: e
        }
        names[uid] = name
    }

    /** Case-insensitive prefix search on display names. */
    suspend fun search(prefix: String, limit: Long = 20): List<UserHit> {
        val p = key(prefix)
        if (p.isEmpty()) return emptyList()
        return usernames.orderBy(FieldPath.documentId()).startAt(p).endAt(p + "").limit(limit)
            .get().await().documents.mapNotNull { d ->
                val uid = d.getString("uid") ?: return@mapNotNull null
                val n = d.getString("displayName") ?: return@mapNotNull null
                val photoUrl = d.getString("photoUrl")
                names[uid] = n
                UserHit(uid, n, photoUrl)
            }
    }

    fun cachedName(uid: String): String? = names[uid]

    /** Resolves a caller's uid to their display name (falls back to a neutral label). */
    suspend fun nameOf(uid: String): String =
        names[uid] ?: runCatching { users.document(uid).get().await().getString("displayName") }
            .getOrNull()?.also { names[uid] = it } ?: "Unknown caller"

    // --- Friends and Requests ---

    suspend fun sendFriendRequest(myUid: String, myName: String, targetUid: String) {
        users.document(targetUid).collection("friendRequests").document(myUid)
            .set(mapOf("from" to myUid, "name" to myName)).await()
    }

    suspend fun acceptFriendRequest(myUid: String, myName: String, myPhotoUrl: String?, peerUid: String, peerName: String, peerPhotoUrl: String?) {
        val batch = db.batch()
        val myData = mutableMapOf<String, Any>("name" to peerName)
        peerPhotoUrl?.let { myData["photoUrl"] = it }
        val peerData = mutableMapOf<String, Any>("name" to myName)
        myPhotoUrl?.let { peerData["photoUrl"] = it }
        
        batch.set(users.document(myUid).collection("friends").document(peerUid), myData)
        batch.set(users.document(peerUid).collection("friends").document(myUid), peerData)
        batch.delete(users.document(myUid).collection("friendRequests").document(peerUid))
        batch.commit().await()
    }

    suspend fun declineFriendRequest(myUid: String, peerUid: String) {
        users.document(myUid).collection("friendRequests").document(peerUid).delete().await()
    }

    fun friendsFlow(myUid: String): Flow<List<UserHit>> = callbackFlow {
        val listener = users.document(myUid).collection("friends").addSnapshotListener { snap, _ ->
            if (snap != null) {
                val list = snap.documents.mapNotNull { d -> UserHit(d.id, d.getString("name") ?: "", d.getString("photoUrl")) }
                trySend(list)
            }
        }
        awaitClose { listener.remove() }
    }

    fun friendRequestsFlow(myUid: String): Flow<List<FriendRequest>> = callbackFlow {
        val listener = users.document(myUid).collection("friendRequests").addSnapshotListener { snap, _ ->
            if (snap != null) {
                val list = snap.documents.mapNotNull { d ->
                    FriendRequest(d.getString("from") ?: return@mapNotNull null, d.getString("name") ?: "")
                }
                trySend(list)
            }
        }
        awaitClose { listener.remove() }
    }
}
