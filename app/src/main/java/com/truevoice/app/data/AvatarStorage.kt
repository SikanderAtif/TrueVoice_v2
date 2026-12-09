package com.truevoice.app.data

import com.google.firebase.auth.FirebaseAuth
import com.truevoice.app.net.Net
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

/**
 * Profile photos in the Supabase "avatars" bucket, stored as `<firebase-uid>.jpg`.
 * Requests carry the user's Firebase ID token, so Supabase storage policies only let
 * each user write or delete their own file. The publishable key is sent only as `apikey`.
 */
object AvatarStorage {
    private const val SUPABASE_URL = "https://dehtfdlbxrholqgglxsy.supabase.co"
    private const val SUPABASE_KEY = "sb_publishable_3CaOy4kmEtsgyemcb4EXaQ_AAeUxKJg"
    private const val BUCKET = "avatars"

    /** Uploads (or replaces) the signed-in user's photo and returns its public, cache-busted URL. */
    suspend fun upload(bytes: ByteArray, contentType: String = "image/jpeg"): String {
        val uid = FirebaseAuth.getInstance().currentUser?.uid ?: error("Not signed in")
        val path = "$uid.jpg"
        val request = Request.Builder()
            .url("$SUPABASE_URL/storage/v1/object/$BUCKET/$path")
            .header("Authorization", "Bearer ${token()}")
            .header("apikey", SUPABASE_KEY)
            .header("x-upsert", "true")   // overwrite in one request instead of POST-then-PUT
            .post(bytes.toRequestBody(contentType.toMediaTypeOrNull()))
            .build()
        withContext(Dispatchers.IO) {
            Net.client.newCall(request).execute().use { res ->
                if (!res.isSuccessful) throw Exception("Failed to upload photo: ${res.code} ${res.body?.string()}")
            }
        }
        return "$SUPABASE_URL/storage/v1/object/public/$BUCKET/$path?t=${System.currentTimeMillis()}"
    }

    /** Deletes the signed-in user's photo file. A missing file counts as success. */
    suspend fun delete() {
        val uid = FirebaseAuth.getInstance().currentUser?.uid ?: error("Not signed in")
        val request = Request.Builder()
            .url("$SUPABASE_URL/storage/v1/object/$BUCKET/$uid.jpg")
            .header("Authorization", "Bearer ${token()}")
            .header("apikey", SUPABASE_KEY)
            .delete()
            .build()
        withContext(Dispatchers.IO) {
            Net.client.newCall(request).execute().use { res ->
                if (!res.isSuccessful && res.code != 404 && res.code != 400) {
                    throw Exception("Failed to delete photo: ${res.code} ${res.body?.string()}")
                }
            }
        }
    }

    /**
     * Firebase ID token carrying role=authenticated, which Supabase requires.
     * The first time, asks our Vercel server to add that claim to the account, then refreshes the token.
     */
    private suspend fun token(): String {
        val user = FirebaseAuth.getInstance().currentUser ?: error("Not signed in")
        var result = user.getIdToken(false).await()
        if (result.claims["role"] != "authenticated") {
            val request = Request.Builder()
                .url(ROLE_URL)
                .header("Authorization", "Bearer ${result.token}")
                .post(ByteArray(0).toRequestBody(null))
                .build()
            withContext(Dispatchers.IO) {
                Net.client.newCall(request).execute().use { res ->
                    if (!res.isSuccessful) throw Exception("Could not enable photo uploads: ${res.code} ${res.body?.string()}")
                }
            }
            result = user.getIdToken(true).await()   // new token now includes the claim
        }
        return result.token ?: error("Could not get sign-in token")
    }

    private const val ROLE_URL = "https://vercel-push-sender.vercel.app/api/supabase-role"
}
