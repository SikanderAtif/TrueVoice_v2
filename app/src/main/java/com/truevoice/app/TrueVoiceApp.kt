package com.truevoice.app

import android.app.Application
import com.truevoice.app.call.CallManager
import com.truevoice.app.call.Notifier
import com.truevoice.app.data.AuthRepository
import com.truevoice.app.data.AuthStage
import com.truevoice.app.data.PushTokens
import android.util.Log
import com.truevoice.app.data.SecureStore
import com.truevoice.app.data.UserDirectory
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

    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    override fun onCreate() {
        super.onCreate()
        store = SecureStore(this)
        directory = UserDirectory()
        auth = AuthRepository(directory)
        Notifier.createChannels(this)
        callManager = CallManager(this, store, auth, directory)

        appScope.launch { auth.refresh() }
        // Only go online for calls once the account is verified and has a display name.
        appScope.launch {
            auth.stage.collect { s ->
                if (s !is AuthStage.Ready) return@collect
                callManager.connect()
                // Lets the ringCallee Cloud Function wake this phone when the app is closed.
                appScope.launch { runCatching { PushTokens.register(s.uid) }.onFailure { Log.w("TrueVoiceApp", "push token", it) } }
            }
        }
    }
}
