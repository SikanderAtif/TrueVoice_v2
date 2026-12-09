package com.truevoice.app.data

import com.google.firebase.FirebaseNetworkException
import com.google.firebase.FirebaseTooManyRequestsException
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseAuthInvalidCredentialsException
import com.google.firebase.auth.FirebaseAuthInvalidUserException
import com.google.firebase.auth.FirebaseAuthUserCollisionException
import com.google.firebase.auth.FirebaseAuthWeakPasswordException
import com.google.firebase.auth.EmailAuthProvider
import com.google.firebase.Firebase
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.ListenerRegistration
import com.google.firebase.firestore.firestore
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.tasks.await

sealed interface AuthStage {
    data object Loading : AuthStage
    data object SignedOut : AuthStage
    data class NeedsVerification(val email: String) : AuthStage
    data object NeedsName : AuthStage
    data class Ready(val uid: String, val displayName: String, val photoUrl: String? = null) : AuthStage
    data class Error(val message: String) : AuthStage
}

/**
 * Firebase Auth (email + password) with mandatory email verification, then a unique display name.
 * The Firebase uid is the user's permanent unique ID (used for signaling); the display name is what people search.
 */
class AuthRepository(private val directory: UserDirectory, private val store: SecureStore) {
    private val auth = FirebaseAuth.getInstance()
    private val lock = Mutex()
    private val _stage = MutableStateFlow<AuthStage>(AuthStage.Loading)
    val stage: StateFlow<AuthStage> = _stage.asStateFlow()

    /** Why the user was last signed out automatically (shown on the sign-in screen), or null. */
    private val _notice = MutableStateFlow<String?>(null)
    val notice: StateFlow<String?> = _notice.asStateFlow()

    // One active device per account: sessions/{uid}.id holds the id of the device that signed in last.
    private val sessions get() = Firebase.firestore.collection("sessions")
    private var sessionListener: ListenerRegistration? = null
    private var watchedUid: String? = null

    val uid: String? get() = auth.currentUser?.uid
    val currentUser get() = auth.currentUser

    /** Fresh Firebase ID token (auto-refreshed by the SDK when close to expiry) for the signaling/detection servers. */
    suspend fun idToken(forceRefresh: Boolean = false): String? = auth.currentUser?.getIdToken(forceRefresh)?.await()?.token

    /** Re-evaluates where the user is in the sign-up funnel. Safe to call any time (e.g. on resume). */
    suspend fun refresh(): AuthStage = lock.withLock {
        val next = try {
            compute()
        } catch (e: CancellationException) {
            // The caller's screen went away (e.g. another refresh already moved us on). Not an error.
            throw e
        } catch (e: Exception) {
            AuthStage.Error(e.friendly())
        }
        _stage.value = next
        next
    }

    private suspend fun compute(): AuthStage {
        val u = auth.currentUser ?: return AuthStage.SignedOut
        runCatching { u.reload().await() }      // picks up emailVerified after the link was clicked
        val user = auth.currentUser ?: return AuthStage.SignedOut
        if (!user.isEmailVerified) return AuthStage.NeedsVerification(user.email.orEmpty())
        // The ID token only carries email_verified=true after a refresh; Firestore rules depend on it.
        if (user.getIdToken(false).await().claims["email_verified"] != true) user.getIdToken(true).await()
        val name = directory.myName(user.uid) ?: return AuthStage.NeedsName
        val photoUrl = directory.myPhotoUrl(user.uid)
        val finalPhoto = if (photoUrl == "") null else (photoUrl ?: user.photoUrl?.toString())
        android.util.Log.d("TrueVoice", "refresh(): Firestore photoUrl=$photoUrl, Firebase user photoUrl=${user.photoUrl}, final=$finalPhoto")
        // No local session yet (fresh sign-in, or first launch after this update): this device becomes the active one.
        if (store.sessionId == null) claimSession(user.uid)
        watchSession(user.uid)
        return AuthStage.Ready(user.uid, name, finalPhoto)
    }

    /** Makes this device the account's only active session; any other signed-in device is signed out. */
    private fun claimSession(uid: String) {
        val id = UUID.randomUUID().toString()
        store.sessionId = id
        // Not awaited: the write is applied locally at once and syncs when online, so sign-in never hangs offline.
        sessions.document(uid).set(
            mapOf("id" to id, "device" to android.os.Build.MODEL, "at" to FieldValue.serverTimestamp())
        )
    }

    /** Signs this device out as soon as another device claims the session. */
    private fun watchSession(uid: String) {
        if (watchedUid == uid && sessionListener != null) return
        sessionListener?.remove()
        watchedUid = uid
        sessionListener = sessions.document(uid).addSnapshotListener { snap, err ->
            if (err != null) { android.util.Log.w("TrueVoice", "session listener", err); return@addSnapshotListener }
            if (snap == null || snap.metadata.hasPendingWrites()) return@addSnapshotListener
            val active = snap.getString("id") ?: return@addSnapshotListener
            val mine = store.sessionId ?: return@addSnapshotListener
            if (active != mine && auth.currentUser?.uid == uid) {
                signOut("You were signed out because your account was signed in on another device.")
            }
        }
    }

    suspend fun signUp(email: String, password: String): Result<Unit> = runCatching {
        val user = auth.createUserWithEmailAndPassword(email.trim(), password).await().user ?: error("Sign-up failed")
        store.sessionId = null
        _notice.value = null
        user.sendEmailVerification().await()
        refresh(); Unit
    }.mapError()

    suspend fun signIn(email: String, password: String): Result<Unit> = runCatching {
        auth.signInWithEmailAndPassword(email.trim(), password).await()
        store.sessionId = null   // a new sign-in always takes over the session (see claimSession)
        _notice.value = null
        refresh(); Unit
    }.mapError()

    suspend fun resendVerification(): Result<Unit> = runCatching {
        auth.currentUser?.sendEmailVerification()?.await() ?: error("Not signed in")
        Unit
    }.mapError()

    suspend fun sendPasswordReset(email: String): Result<Unit> = runCatching {
        auth.sendPasswordResetEmail(email.trim()).await(); Unit
    }.mapError()

    suspend fun claimName(name: String, photoUrl: String? = null): Result<Unit> = runCatching {
        val id = uid ?: error("Not signed in")
        directory.updateProfile(id, name.trim(), photoUrl)
        if (store.sessionId == null) claimSession(id)
        watchSession(id)
        _stage.value = AuthStage.Ready(id, name.trim(), photoUrl)
    }.mapError()

    suspend fun changeEmail(newEmail: String, pass: String): Result<Unit> = runCatching {
        val user = auth.currentUser ?: error("Not signed in")
        val cred = EmailAuthProvider.getCredential(user.email!!, pass)
        user.reauthenticate(cred).await()
        user.verifyBeforeUpdateEmail(newEmail.trim()).await()
        Unit
    }.mapError()

    fun signOut(reason: String? = null) {
        sessionListener?.remove()
        sessionListener = null
        watchedUid = null
        store.sessionId = null
        PushTokens.forget()   // this device must stop ringing for the old account
        auth.signOut()
        _notice.value = reason
        _stage.value = AuthStage.SignedOut
    }

    /** Turns failures into user-friendly messages; cancellation is propagated, never reported as an error. */
    private fun <T> Result<T>.mapError(): Result<T> {
        (exceptionOrNull() as? CancellationException)?.let { throw it }
        return recoverCatching { throw Exception(it.friendly(), it) }
    }

    private fun Throwable.friendly(): String = when (this) {
        is NameTakenException -> message!!
        is FirebaseAuthUserCollisionException -> "An account with this email already exists. Sign in instead."
        is FirebaseAuthWeakPasswordException -> "That password is too weak. Use at least 8 characters."
        is FirebaseAuthInvalidCredentialsException ->
            if (errorCode == "ERROR_INVALID_EMAIL") "That email address doesn't look right." else "Wrong email or password."
        is FirebaseAuthInvalidUserException -> "Wrong email or password."
        is FirebaseTooManyRequestsException -> "Too many attempts. Please wait a few minutes and try again."
        is FirebaseNetworkException -> "No internet connection."
        else -> message ?: "Something went wrong"
    }
}
