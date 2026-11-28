package com.truevoice.app.call

import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.content.ContextCompat
import com.truevoice.app.TrueVoiceApp

/** Foreground service (type=microphone) that keeps the mic + network alive while a call is running. */
class CallService : Service() {
    companion object {
        const val ACTION_HANGUP = "com.truevoice.app.HANGUP"
        private const val EXTRA_PEER = "peer"

        fun start(ctx: Context, peer: String) =
            ContextCompat.startForegroundService(ctx, Intent(ctx, CallService::class.java).putExtra(EXTRA_PEER, peer))

        fun stop(ctx: Context) { ctx.stopService(Intent(ctx, CallService::class.java)) }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_HANGUP) {
            (application as TrueVoiceApp).callManager.hangup()
            return START_NOT_STICKY
        }
        val n = Notifier.ongoing(this, intent?.getStringExtra(EXTRA_PEER) ?: "Call")
        if (Build.VERSION.SDK_INT >= 29) {
            startForeground(Notifier.ID_ONGOING, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
        } else startForeground(Notifier.ID_ONGOING, n)
        return START_NOT_STICKY
    }
}
