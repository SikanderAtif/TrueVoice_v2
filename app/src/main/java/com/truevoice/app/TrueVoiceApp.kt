package com.truevoice.app

import android.app.Application
import com.truevoice.app.call.CallManager
import com.truevoice.app.call.Notifier
import com.truevoice.app.data.AuthRepository
import com.truevoice.app.data.AuthStage
import com.truevoice.app.data.Messenger
import com.truevoice.app.data.PushTokens
import android.util.Log
import com.truevoice.app.data.SecureStore
import com.truevoice.app.data.UserDirectory
import com.truevoice.app.notify.MessageNotifier
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

class TrueVoiceApp : Application() {
    lateinit var store: SecureStore
        private set
    lateinit var directory: UserDirectory
        private set
    lateinit var auth: AuthRepository
        private set
    lateinit var callManager: CallManager
        private set
    lateinit var messenger: Messenger
        private set

    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    /** Friend uid whose chat should open (set when a message notification is tapped). */
    val openChat = MutableStateFlow<String?>(null)

    override fun onCreate() {
        super.onCreate()
        store = SecureStore(this)
        directory = UserDirectory()
        auth = AuthRepository(directory, store)
        Notifier.createChannels(this)
        callManager = CallManager(this, store, auth, directory)
        MessageNotifier.createChannel(this)
        // Messages picked up by the app's own listener (app open or in the background) also notify.
        messenger = Messenger(this) { m ->
            appScope.launch {
                val name = runCatching { directory.nameOf(m.peerUid) }.getOrDefault("New message")
                MessageNotifier.show(this@TrueVoiceApp, m.peerUid, name, m.text, m.id, m.timestamp)
            }
        }

        appScope.launch { auth.refresh() }
        // Only go online for calls once the account is verified and has a display name.
        appScope.launch {
            var wasReady = false
            auth.stage.collect { s ->
                // Went from signed in to signed out (e.g. the account signed in on another device): go offline.
                if (s is AuthStage.SignedOut && wasReady) { callManager.disconnect(); messenger.stop(); store.clearSession() }
                wasReady = s is AuthStage.Ready
                if (s !is AuthStage.Ready) return@collect
                callManager.connect()
                messenger.start(s.uid)   // chat history on this phone + receive new messages
                // Lets the ringCallee Cloud Function wake this phone when the app is closed.
                appScope.launch { runCatching { PushTokens.register(s.uid) }.onFailure { Log.w("TrueVoiceApp", "push token", it) } }
            }
        }
    }
}
