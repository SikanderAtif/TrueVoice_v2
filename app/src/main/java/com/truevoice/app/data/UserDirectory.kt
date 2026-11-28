package com.truevoice.app.data

import com.google.firebase.Firebase
import com.google.firebase.firestore.FieldPath
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.firestore
import kotlinx.coroutines.tasks.await
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

data class UserHit(val uid: String, val displayName: String)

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

    /** Atomically reserves [name] for [uid] (and releases the user's previous name, if any). */
    suspend fun claim(uid: String, name: String) {
        val key = key(name)
        val nameRef = usernames.document(key)
        val userRef = users.document(uid)
        try {
            db.runTransaction { tx ->
                val existing = tx.get(nameRef)
                val old = tx.get(userRef).getString("displayNameLower")
                if (existing.exists() && existing.getString("uid") != uid) throw NameTakenException()
                if (old != null && old != key) tx.delete(usernames.document(old))
                if (!existing.exists()) tx.set(nameRef, mapOf("uid" to uid, "displayName" to name))
                tx.set(userRef, mapOf("displayName" to name, "displayNameLower" to key))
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
                names[uid] = n
                UserHit(uid, n)
            }
    }

    fun cachedName(uid: String): String? = names[uid]

    /** Resolves a caller's uid to their display name (falls back to a neutral label). */
    suspend fun nameOf(uid: String): String =
        names[uid] ?: runCatching { users.document(uid).get().await().getString("displayName") }
            .getOrNull()?.also { names[uid] = it } ?: "Unknown caller"
}
