package com.truevoice.app.data

import com.google.firebase.Firebase
import com.google.firebase.firestore.FieldPath
import com.google.firebase.firestore.firestore
import kotlinx.coroutines.tasks.await
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import com.google.firebase.firestore.FirebaseFirestoreException
import kotlinx.coroutines.tasks.await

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
    private val photos = ConcurrentHashMap<String, String>()  // uid -> photoUrl, only people who have one

    /** My own display name, or null if I haven't picked one yet. */
    suspend fun myName(uid: String): String? =
        users.document(uid).get().await().getString("displayName")?.also { names[uid] = it }

    suspend fun myPhotoUrl(uid: String): String? =
        users.document(uid).get().await().getString("photoUrl")

    suspend fun isAvailable(name: String): Boolean = !usernames.document(key(name)).get().await().exists()

    /** Atomically updates profile [name] for [uid] (and releases previous name if changed), plus photoUrl. */
    suspend fun updateProfile(uid: String, name: String, photoUrl: String? = null, clearPhoto: Boolean = false) {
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
                    if (photoUrl != null) newNameData["photoUrl"] = photoUrl
                    else if (!clearPhoto) oldUser.getString("photoUrl")?.let { newNameData["photoUrl"] = it }
                    tx.set(nameRef, newNameData)
                } else if (photoUrl != null) {
                    tx.update(nameRef, "photoUrl", photoUrl)
                } else if (clearPhoto) {
                    tx.update(nameRef, "photoUrl", "")
                }
                
                val userData = mutableMapOf<String, Any>("displayName" to name, "displayNameLower" to key)
                if (photoUrl != null) userData["photoUrl"] = photoUrl
                else if (clearPhoto) userData["photoUrl"] = ""
                else oldUser.getString("photoUrl")?.let { userData["photoUrl"] = it }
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
                val photoUrl = d.getString("photoUrl")?.takeIf { it.isNotBlank() }
                names[uid] = n
                cachePhoto(uid, photoUrl)
                UserHit(uid, n, photoUrl)
            }
    }

    fun cachedName(uid: String): String? = names[uid]
    fun cachedPhoto(uid: String): String? = photos[uid]

    private fun cachePhoto(uid: String, url: String?) { if (url != null) photos[uid] = url else photos.remove(uid) }

    /** Someone's current name and photo (one read), or null if it can't be loaded. */
    suspend fun profileOf(uid: String): UserHit? = runCatching {
        val d = users.document(uid).get().await()
        val name = d.getString("displayName") ?: return@runCatching null
        val photo = d.getString("photoUrl")?.takeIf { it.isNotBlank() }
        names[uid] = name
        cachePhoto(uid, photo)
        UserHit(uid, name, photo)
    }.getOrNull()

    /** Resolves a caller's uid to their display name (falls back to a neutral label). */
    suspend fun nameOf(uid: String): String =
        names[uid] ?: runCatching { users.document(uid).get().await().getString("displayName") }
            .getOrNull()?.also { names[uid] = it } ?: "Unknown caller"

    // --- Friends and Requests ---

    suspend fun cancelFriendRequest(myUid: String, targetUid: String) {
        val batch = db.batch()
        batch.delete(users.document(targetUid).collection("friendRequests").document(myUid))
        batch.delete(users.document(myUid).collection("sentRequests").document(targetUid))
        batch.commit().await()
    }
    suspend fun sendFriendRequest(myUid: String, myName: String, targetUid: String) {
        val batch = db.batch()
        batch.set(users.document(targetUid).collection("friendRequests").document(myUid), mapOf("from" to myUid, "name" to myName))
        batch.set(users.document(myUid).collection("sentRequests").document(targetUid), mapOf("to" to targetUid))
        batch.commit().await()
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
        batch.delete(users.document(peerUid).collection("sentRequests").document(myUid))
        batch.commit().await()
    }

    suspend fun declineFriendRequest(myUid: String, peerUid: String) {
        val batch = db.batch()
        batch.delete(users.document(myUid).collection("friendRequests").document(peerUid))
        batch.delete(users.document(peerUid).collection("sentRequests").document(myUid))
        batch.commit().await()
    }

    suspend fun removeFriend(myUid: String, peerUid: String) {
        val batch = db.batch()
        batch.delete(users.document(myUid).collection("friends").document(peerUid))
        batch.delete(users.document(peerUid).collection("friends").document(myUid))
        batch.commit().await()
    }

    suspend fun syncFriendsProfiles(myUid: String) {
        val friendsSnap = users.document(myUid).collection("friends").get().await()
        val batch = db.batch()
        var updates = 0
        for (doc in friendsSnap.documents) {
            val friendUid = doc.id
            val realUser = users.document(friendUid).get().await()
            if (!realUser.exists()) continue
            val realName = realUser.getString("displayName") ?: continue
            val realPhoto = realUser.getString("photoUrl")?.takeIf { it.isNotBlank() }
            
            val currentName = doc.getString("name")
            val currentPhoto = doc.getString("photoUrl")
            
            if (realName != currentName || realPhoto != currentPhoto) {
                val data = mutableMapOf<String, Any>("name" to realName)
                if (realPhoto != null) data["photoUrl"] = realPhoto
                else data["photoUrl"] = com.google.firebase.firestore.FieldValue.delete()
                batch.update(doc.reference, data)
                updates++
            }
        }
        if (updates > 0) batch.commit().await()
    }

    fun friendsFlow(myUid: String): Flow<List<UserHit>> = callbackFlow {
        val listener = users.document(myUid).collection("friends").addSnapshotListener { snap, _ ->
            if (snap != null) {
                val list = snap.documents.mapNotNull { d -> UserHit(d.id, d.getString("name") ?: "", d.getString("photoUrl")?.takeIf { it.isNotBlank() }) }
                // So a call from a friend shows their name and photo straight away.
                list.forEach { f -> if (f.displayName.isNotEmpty()) names.putIfAbsent(f.uid, f.displayName); cachePhoto(f.uid, f.photoUrl) }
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

    fun sentRequestsFlow(myUid: String): Flow<Set<String>> = callbackFlow {
        val listener = users.document(myUid).collection("sentRequests").addSnapshotListener { snap, _ ->
            if (snap != null) {
                trySend(snap.documents.map { it.id }.toSet())
            }
        }
        awaitClose { listener.remove() }
    }
}
