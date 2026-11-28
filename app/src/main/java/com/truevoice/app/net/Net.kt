package com.truevoice.app.net

import com.truevoice.app.BuildConfig
import okhttp3.CertificatePinner
import okhttp3.ConnectionSpec
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit

/** One hardened client for REST + both WebSockets: TLS 1.2+ only, optional certificate pinning. */
object Net {
    val client: OkHttpClient by lazy {
        val b = OkHttpClient.Builder()
            .connectionSpecs(listOf(ConnectionSpec.RESTRICTED_TLS))
            .connectTimeout(10, TimeUnit.SECONDS)
            .pingInterval(15, TimeUnit.SECONDS) // detects dead sockets quickly
        if (BuildConfig.CERT_PIN.isNotBlank()) {
            b.certificatePinner(CertificatePinner.Builder().add(BuildConfig.PIN_HOST, BuildConfig.CERT_PIN).build())
        }
        b.build()
    }
}
