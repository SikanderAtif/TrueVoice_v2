package com.truevoice.app.data

import com.google.android.gms.tasks.Task
import com.google.firebase.Firebase
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.firestore
import com.google.firebase.messaging.FirebaseMessaging
import kotlinx.coroutines.tasks.await

/** Stores this device's FCM token at pushTokens/{uid} so the Cloud Function can ring it (one device per account). */
object PushTokens {
    suspend fun register(uid: String) {
        save(uid, FirebaseMessaging.getInstance().token.await()).await()
    }

    fun save(uid: String, token: String): Task<Void> =
        Firebase.firestore.collection("pushTokens").document(uid)
            .set(mapOf("token" to token, "updatedAt" to FieldValue.serverTimestamp()))

    /** Invalidates the token so a signed-out device stops ringing (the Function then deletes the stale doc). */
    fun forget() {
        FirebaseMessaging.getInstance().deleteToken()
    }
}
