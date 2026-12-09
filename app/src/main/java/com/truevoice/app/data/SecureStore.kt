package com.truevoice.app.data

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey

/**
 * Keystore-backed encrypted prefs for local settings (consent record, analysis toggle, ICE config).
 * Account identity/tokens are owned by Firebase Auth (see [AuthRepository]), not stored here.
 */
class SecureStore(ctx: Context) {
    companion object {
        /** Bump when the privacy notice changes; users are then asked to consent again. */
        const val CONSENT_VERSION = 1
    }

    private val prefs: SharedPreferences = EncryptedSharedPreferences.create(
        ctx, "tv_secure",
        MasterKey.Builder(ctx).setKeyScheme(MasterKey.KeyScheme.AES256_GCM).build(),
        EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
        EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
    )

    /** Optional TURN/STUN servers (JSON array). Empty -> CallManager falls back to public STUN. */
    val iceJson: String get() = prefs.getString("ice", "[]") ?: "[]"

    /** True only if the user saw and accepted the CURRENT privacy notice. */
    val onboarded: Boolean get() = prefs.getInt("consent_v", 0) == CONSENT_VERSION

    /** User opted in to streaming incoming call audio to the detection server. Off by default. */
    var analysisEnabled: Boolean
        get() = prefs.getBoolean("analysis", false)
        set(v) = prefs.edit().putBoolean("analysis", v).putLong("analysis_changed_at", System.currentTimeMillis()).apply()

    /** Id of this device's sign-in session; must match sessions/{uid}.id or the device is signed out. */
    var sessionId: String?
        get() = prefs.getString("session_id", null)
        set(v) { prefs.edit().apply { if (v == null) remove("session_id") else putString("session_id", v) }.apply() }

    fun saveConsent(analysis: Boolean) {
        prefs.edit()
            .putInt("consent_v", CONSENT_VERSION)
            .putLong("consent_at", System.currentTimeMillis())
            .putBoolean("analysis", analysis)
            .apply()
    }

    /** Wipes per-account data on sign-out (incl. the pre-Firebase uid/token keys). */
    fun clearSession() {
        prefs.edit().remove("uid").remove("token").remove("ice").apply()
    }
}
