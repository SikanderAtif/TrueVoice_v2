package com.truevoice.app.net

import org.json.JSONArray
import org.webrtc.PeerConnection

object Api {
    /** Parses `[{urls, username, credential}]` into WebRTC ICE servers. */
    fun parseIce(json: String): List<PeerConnection.IceServer> = runCatching {
        val arr = JSONArray(json)
        (0 until arr.length()).map { i ->
            val o = arr.getJSONObject(i)
            val u = o.optJSONArray("urls")
            val urls = if (u != null) List(u.length()) { u.getString(it) } else listOf(o.getString("urls"))
            PeerConnection.IceServer.builder(urls)
                .setUsername(o.optString("username"))
                .setPassword(o.optString("credential"))
                .createIceServer()
        }
    }.getOrDefault(emptyList())
}
