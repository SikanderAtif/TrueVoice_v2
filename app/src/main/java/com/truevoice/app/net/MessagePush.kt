package com.truevoice.app.net

import android.util.Log
import com.google.firebase.auth.FirebaseAuth
import kotlinx.coroutines.tasks.await
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject

/** Asks our Vercel server to send a "new message" push to the recipient's phone. Best effort. */
object MessagePush {
    private const val URL = "https://vercel-push-sender.vercel.app/api/message"

    suspend fun notify(recipientUid: String, messageId: String, text: String) {
        runCatching {
            val token = FirebaseAuth.getInstance().currentUser?.getIdToken(false)?.await()?.token ?: return
            val body = JSONObject()
                .put("recipientUid", recipientUid)
                .put("messageId", messageId)
                .put("text", text.take(300))
                .toString()
                .toRequestBody("application/json".toMediaType())
            val request = Request.Builder().url(URL).header("Authorization", "Bearer $token").post(body).build()
            Net.client.newCall(request).execute().use { res ->
                if (!res.isSuccessful) Log.w("MessagePush", "push failed: ${res.code}")
            }
        }.onFailure { Log.w("MessagePush", "push failed", it) }
    }
}
