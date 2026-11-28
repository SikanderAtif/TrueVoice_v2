package com.truevoice.app.call

import com.truevoice.app.BuildConfig
import com.truevoice.app.data.SecureStore
import com.truevoice.app.net.Net
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString.Companion.toByteString
import org.json.JSONObject
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.max
import kotlin.math.min

sealed interface Verdict {
    data class Off(val reason: String) : Verdict
    data object Starting : Verdict
    data class Clear(val score: Float) : Verdict
    data class Suspicious(val score: Float) : Verdict
    /** Server unreachable / silent: the user must know the call is NOT being checked. */
    data object Unavailable : Verdict
}

/**
 * Streams the REMOTE party's decoded audio (16 kHz, mono, PCM16-LE, 100 ms binary frames)
 * to the detection server over wss and publishes the real-time verdicts it sends back.
 * Never blocks the audio thread: frames are dropped (oldest first) if the network can't keep up,
 * because stale audio is worthless for real-time detection.
 */
class DeepfakeDetector(
    private val callId: String,
    private val peer: String,
    private val tokenProvider: suspend (forceRefresh: Boolean) -> String?
) {
    private companion object {
        const val OUT_RATE = 16_000
        const val CHUNK_BYTES = 3_200          // 100 ms
        const val MAX_QUEUE_BYTES = 256_000L   // ~8 s of audio; beyond this we drop
        const val STALE_MS = 10_000L           // no message from server for this long => Unavailable
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _verdict = MutableStateFlow<Verdict>(Verdict.Starting)
    val verdict: StateFlow<Verdict> = _verdict.asStateFlow()

    private val chunks = Channel<ByteArray>(capacity = 50, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    @Volatile private var open = false
    @Volatile private var lastRx = 0L
    @Volatile private var socketRef: WebSocket? = null

    // accessed only from the (single) WebRTC playout thread
    private val buf = ByteArray(CHUNK_BYTES)
    private var fill = 0

    fun start() {
        scope.launch {
            var backoff = 500L
            var forceRefresh = false
            while (isActive) {
                val token = tokenProvider(forceRefresh)
                if (token == null) {
                    _verdict.value = Verdict.Off("not signed in")
                    delay(5000)
                    continue
                }
                forceRefresh = false

                val closed = CompletableDeferred<Unit>()
                val req = Request.Builder().url(BuildConfig.DETECT_URL)
                    .header("Authorization", "Bearer $token").build()
                val socket = Net.client.newWebSocket(req, object : WebSocketListener() {
                    override fun onOpen(webSocket: WebSocket, response: Response) {
                        webSocket.send(
                            JSONObject()
                                .put("type", "start").put("callId", callId).put("peer", peer)
                                .put("encoding", "pcm_s16le").put("sampleRate", OUT_RATE).put("channels", 1)
                                .put("consentVersion", SecureStore.CONSENT_VERSION)
                                .put("peerNotified", true) // the other party is told that call analysis is in use
                                .toString()
                        )
                        lastRx = System.currentTimeMillis()
                        backoff = 500L
                        _verdict.value = Verdict.Starting
                        open = true
                    }
                    override fun onMessage(webSocket: WebSocket, text: String) {
                        runCatching {
                            val j = JSONObject(text)
                            if (j.optString("type") == "verdict") {
                                lastRx = System.currentTimeMillis()
                                val s = j.optDouble("score", 0.0).toFloat()
                                _verdict.value = if (j.optBoolean("deepfake")) Verdict.Suspicious(s) else Verdict.Clear(s)
                            }
                        }
                    }
                    override fun onClosing(webSocket: WebSocket, code: Int, reason: String) { webSocket.close(code, null) }
                    override fun onClosed(webSocket: WebSocket, code: Int, reason: String) { open = false; closed.complete(Unit) }
                    override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                        open = false
                        if (response?.code == 403) forceRefresh = true
                        closed.complete(Unit)
                    }
                })
                socketRef = socket

                val sender = launch {
                    for (c in chunks) {
                        if (open && socket.queueSize() < MAX_QUEUE_BYTES) socket.send(c.toByteString())
                    }
                }
                val watchdog = launch {
                    while (true) {
                        delay(2_000)
                        if (open && System.currentTimeMillis() - lastRx > STALE_MS) _verdict.value = Verdict.Unavailable
                    }
                }
                closed.await()
                sender.cancel(); watchdog.cancel(); socket.cancel()
                if (isActive) {
                    _verdict.value = Verdict.Unavailable
                    delay(backoff); backoff = min(backoff * 2, 8_000L)
                }
            }
        }
    }

    /** Called on the WebRTC playout thread with ~10 ms of decoded remote audio. Must be fast. */
    fun feed(data: ByteArray, rate: Int, channels: Int) {
        val pcm = toMono16k(data, rate, channels)
        for (s in pcm) {
            buf[fill++] = (s.toInt() and 0xFF).toByte()
            buf[fill++] = (s.toInt() shr 8).toByte()
            if (fill == buf.size) { chunks.trySend(buf.copyOf()); fill = 0 }
        }
    }

    fun stop() {
        open = false
        socketRef?.send(JSONObject().put("type", "end").toString())
        socketRef?.close(1000, "call ended")
        scope.cancel()
        chunks.close()
    }

    /** Downmix to mono and resample to 16 kHz (box-average when down-sampling, linear when up-sampling). */
    private fun toMono16k(data: ByteArray, rate: Int, ch: Int): ShortArray {
        val sb = ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
        val frames = sb.remaining() / ch
        if (frames == 0) return ShortArray(0)
        val mono = FloatArray(frames) { i ->
            var sum = 0f
            for (c in 0 until ch) sum += sb.get(i * ch + c)
            sum / ch
        }
        if (rate == OUT_RATE) return ShortArray(frames) { mono[it].toInt().toShort() }
        val outN = (frames.toLong() * OUT_RATE / rate).toInt()
        val step = rate.toDouble() / OUT_RATE
        return ShortArray(outN) { i ->
            val v = if (step >= 1.0) {
                val a = (i * step).toInt().coerceAtMost(frames - 1)
                val b = max(a + 1, ((i + 1) * step).toInt()).coerceAtMost(frames)
                var s = 0f; for (k in a until b) s += mono[k]
                s / (b - a)
            } else {
                val p = i * step; val i0 = p.toInt().coerceAtMost(frames - 1); val i1 = min(i0 + 1, frames - 1)
                val f = (p - i0).toFloat(); mono[i0] * (1 - f) + mono[i1] * f
            }
            v.toInt().coerceIn(-32768, 32767).toShort()
        }
    }
}
