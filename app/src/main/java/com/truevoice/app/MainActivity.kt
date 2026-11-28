package com.truevoice.app

import android.content.Intent
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import com.truevoice.app.ui.TrueVoiceRoot

class MainActivity : ComponentActivity() {
    companion object { const val EXTRA_INCOMING = "incoming" }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Block screenshots / screen recording / recents thumbnails of call + scam-alert screens.
        window.setFlags(WindowManager.LayoutParams.FLAG_SECURE, WindowManager.LayoutParams.FLAG_SECURE)
        applyIntent(intent)
        val app = application as TrueVoiceApp
        app.callManager.connect()
        setContent { TrueVoiceRoot(app) }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        applyIntent(intent)
    }

    /** Only show over the lock screen when launched by an incoming-call notification. */
    private fun applyIntent(i: Intent?) {
        if (i?.getBooleanExtra(EXTRA_INCOMING, false) == true) {
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O_MR1) {
                setShowWhenLocked(true)
                setTurnScreenOn(true)
            } else {
                @Suppress("DEPRECATION")
                window.addFlags(
                    WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or
                    WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON
                )
            }
        }
    }
}
