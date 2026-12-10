package com.truevoice.app

import android.app.KeyguardManager
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.LaunchedEffect
import androidx.lifecycle.lifecycleScope
import com.truevoice.app.call.CallState
import com.truevoice.app.ui.TrueVoiceRoot
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    companion object {
        const val EXTRA_INCOMING = "incoming"
        const val EXTRA_CHAT_UID = "chat_uid"
    }

    private val app get() = application as TrueVoiceApp

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Block screenshots / screen recording / recents thumbnails of call + scam-alert screens.
        window.setFlags(WindowManager.LayoutParams.FLAG_SECURE, WindowManager.LayoutParams.FLAG_SECURE)
        applyIntent(intent, isNew = savedInstanceState == null)
        app.callManager.connect()
        // Only the full call screen may show over the lock screen, never the chats behind it.
        lifecycleScope.launch {
            var wasInCall = false
            combine(app.callManager.state, app.callManager.minimised) { s, min -> (s !is CallState.Idle) to min }.collect { (inCall, min) ->
                if (min || (wasInCall && !inCall)) showOverLockScreen(false)
                wasInCall = inCall
            }
        }
        setContent {
            // The phone can switch between light and dark while the app is open.
            val dark = isSystemInDarkTheme()
            LaunchedEffect(dark) { drawBehindSystemBars(dark) }
            TrueVoiceRoot(app, onMinimiseCall = ::minimiseCall)
        }
    }

    /** Draw behind the system bars on every Android version (15+ forces this); every screen has a dark blue top. */
    private fun drawBehindSystemBars(dark: Boolean) {
        val clear = android.graphics.Color.TRANSPARENT
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(clear),
            navigationBarStyle = if (dark) SystemBarStyle.dark(clear) else SystemBarStyle.light(clear, clear)
        )
    }

    /** Minimising opens the rest of the app, so a locked phone has to be unlocked first. */
    private fun minimiseCall() {
        val keyguard = getSystemService(KeyguardManager::class.java)
        if (!keyguard.isKeyguardLocked) { app.callManager.setMinimised(true); return }
        keyguard.requestDismissKeyguard(this, object : KeyguardManager.KeyguardDismissCallback() {
            override fun onDismissSucceeded() = app.callManager.setMinimised(true)
        })
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        applyIntent(intent, isNew = true)
    }

    /** @param isNew false when Android re-creates the screen (e.g. rotation) with an intent that was already handled. */
    private fun applyIntent(i: Intent?, isNew: Boolean) {
        // Tapped a message notification: ask the home screen to open that friend's chat.
        if (isNew) i?.getStringExtra(EXTRA_CHAT_UID)?.let { app.openChat.value = it }
        // Only show over the lock screen when launched by a call notification, which also brings a minimised call back.
        if (i?.getBooleanExtra(EXTRA_INCOMING, false) == true) {
            if (isNew) app.callManager.setMinimised(false)
            if (isNew || app.callManager.state.value !is CallState.Idle) showOverLockScreen(true)
        }
    }

    private fun showOverLockScreen(on: Boolean) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            setShowWhenLocked(on)
            setTurnScreenOn(on)
        } else {
            @Suppress("DEPRECATION")
            val flags = WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON
            if (on) window.addFlags(flags) else window.clearFlags(flags)
        }
    }
}
