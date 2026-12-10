package com.truevoice.app

import android.content.Intent
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import com.truevoice.app.ui.TrueVoiceRoot

class MainActivity : ComponentActivity() {
    companion object {
        const val EXTRA_INCOMING = "incoming"
        const val EXTRA_CHAT_UID = "chat_uid"
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Draw behind the status bar on every Android version (15+ forces this); every screen has a dark blue top.
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.light(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT)
        )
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
        // Tapped a message notification: ask the home screen to open that friend's chat.
        i?.getStringExtra(EXTRA_CHAT_UID)?.let { (application as TrueVoiceApp).openChat.value = it }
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
