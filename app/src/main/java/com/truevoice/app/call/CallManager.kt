package com.truevoice.app.call

import android.app.Application
import android.media.*
import android.os.*
import android.util.Log
import com.truevoice.app.BuildConfig
import com.truevoice.app.data.AuthRepository
import com.truevoice.app.data.SecureStore
import com.truevoice.app.data.UserDirectory
import com.truevoice.app.net.Api
import com.truevoice.app.net.SignalingClient
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import org.json.JSONObject
import org.webrtc.*
import org.webrtc.AudioSource
import org.webrtc.AudioTrack
import org.webrtc.audio.JavaAudioDeviceModule
import java.util.UUID
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.time.Duration.Companion.milliseconds

sealed interface CallState {
    data object Idle : CallState
    data class Outgoing(val peer: String) : CallState
    data class Incoming(val peer: String, val peerAnalyses: Boolean) : CallState
    data class Connecting(val peer: String) : CallState
    data class Active(val peer: String, val startedAt: Long) : CallState   // SystemClock.elapsedRealtime()
    data class Ended(val reason: String) : CallState

    /** The other party's uid while a call is being made or running, else null. */
    val peerUid: String? get() = when (this) {
        is Outgoing -> peer
        is Incoming -> peer
        is Connecting -> peer
        is Active -> peer
        is Ended, Idle -> null
    }
}

/**
 * Owns the whole call lifecycle: signaling <-> WebRTC (DTLS-SRTP, Opus) <-> deepfake detector.
 * All mutable call state is touched on ONE single-threaded dispatcher, so no locks are needed.
 *
 * Analysis model (each side only ever analyses the OTHER side's voice, and each side decides for itself):
 *   - Caller: chooses per call: "Call with analysis" (ON) or "Call without analysis" (OFF).
 *   - Callee: chooses per call: "Answer with analysis" (ON) or "Answer without analysis" (OFF).
 *   - Nobody's analysis depends on the other party's choice. The other party is only NOTIFIED:
 *       offer.analysisActive  = "the caller's app is analysing this call"
 *       answer.analysisActive = "the callee's app is analysing this call"
 */
class CallManager(
    private val app: Application,
    private val store: SecureStore,
    private val auth: AuthRepository,
    private val directory: UserDirectory,
) {
    private companion object { const val TAG = "CallManager"; const val RING_TIMEOUT_MS = 45_000L }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default.limitedParallelism(1))
    private val signaling = SignalingClient()

    private val _state = MutableStateFlow<CallState>(CallState.Idle)
    val state: StateFlow<CallState> = _state.asStateFlow()
    private val _analysis = MutableStateFlow<Verdict>(Verdict.Off("Not in a call"))
    val analysis: StateFlow<Verdict> = _analysis.asStateFlow()
    private val _muted = MutableStateFlow(false)
    val muted: StateFlow<Boolean> = _muted.asStateFlow()
    private val _speaker = MutableStateFlow(false)
    val speaker: StateFlow<Boolean> = _speaker.asStateFlow()
    private val _peerAnalysing = MutableStateFlow(false)
    /** The other party's app told us it is analysing this call (notice only, not a permission). */
    val peerAnalysing: StateFlow<Boolean> = _peerAnalysing.asStateFlow()
    private val _peerName = MutableStateFlow("")
    /** Display name of the other party (CallState.peer is their Firebase uid). */
    val peerName: StateFlow<String> = _peerName.asStateFlow()
    private val _peerPhoto = MutableStateFlow<String?>(null)
    /** Profile photo of the other party, or null if they have none. */
    val peerPhoto: StateFlow<String?> = _peerPhoto.asStateFlow()
    private val _minimised = MutableStateFlow(false)
    /** The call is shown as a bar in the app header instead of the full call screen. Every call starts full screen. */
    val minimised: StateFlow<Boolean> = _minimised.asStateFlow()
    val connected: StateFlow<Boolean> = signaling.connected

    // --- per-call fields ---
    @Volatile private var peer = ""
    @Volatile private var callId = ""
    @Volatile private var detector: DeepfakeDetector? = null
    private var pc: PeerConnection? = null
    private var source: AudioSource? = null
    private var track: AudioTrack? = null
    @Volatile private var remoteTrack: AudioTrack? = null
    private var pendingOffer: SessionDescription? = null
    private val pendingIce = mutableListOf<IceCandidate>()
    /** Caller only: local ICE gathered before the offer went out (sending it first would make the callee drop it). */
    private var heldLocalIce: MutableList<IceCandidate>? = null
    private var remoteDescSet = false
    private var analyseRemote = false   // do I analyse the other party in this call?
    private var isCaller = false
    private var timeoutJob: Job? = null
    private var detectorJob: Job? = null
    private var collector: Job? = null
    private var ringtone: Ringtone? = null
    private var focusReq: AudioFocusRequest? = null

    private val audioManager = app.getSystemService(AudioManager::class.java)
    private val factory: PeerConnectionFactory by lazy { buildFactory() }

    // ------------------------------------------------------------------ public API
    fun connect() {
        val me = auth.uid ?: return
        if (signaling.running) return
        signaling.start(me)
        collector?.cancel()
        collector = scope.launch { signaling.messages.collect { onSignal(it) } }
        scope.launch { factory } // warm up WebRTC so the first call starts fast
    }

    fun disconnect() {
        scope.launch { finish("Signed out", true); signaling.stop(); collector?.cancel() }
    }

    /** @param toUid the callee's Firebase uid, @param toName and @param toPhoto their name and photo (for the UI),
     *  @param analyse true = "Call with analysis", false = "Call without analysis" (own analysis only). */
    fun placeCall(toUid: String, toName: String, toPhoto: String?, analyse: Boolean) {
        scope.launch {
            val st = _state.value
            if (st !is CallState.Idle && st !is CallState.Ended) return@launch
            val target = toUid.trim()
            if (target.isEmpty() || target == auth.uid) return@launch
            if (!signaling.connected.value) { flashEnded("Not connected to server"); return@launch }

            resetCall()
            peer = target; callId = UUID.randomUUID().toString()
            _peerName.value = toName
            _peerPhoto.value = toPhoto
            isCaller = true
            analyseRemote = analyse
            _state.value = CallState.Outgoing(peer)
            beginCallRuntime()
            try {
                heldLocalIce = mutableListOf()
                val p = createPc(); pc = p
                val offer = p.awaitOffer(); p.awaitSetLocal(offer)
                if (!signal("offer") { put("sdp", offer.description); put("analysisActive", analyseRemote) })
                    error("signaling unavailable")
                heldLocalIce?.forEach { sendIce(it) }; heldLocalIce = null
                
                // Trigger the Vercel push notification after successfully sending the signaling offer
                triggerPushNotification(peer, callId)
                
                armTimeout()
            } catch (e: Exception) {
                Log.e(TAG, "placeCall failed", e); finish("Could not start call", false)
            }
        }
    }

    private fun triggerPushNotification(calleeUid: String, callId: String) {
        scope.launch(Dispatchers.IO) {
            try {
                val token = auth.idToken() ?: return@launch
                
                val url = java.net.URL("https://vercel-push-sender.vercel.app/api/ring")
                val conn = url.openConnection() as java.net.HttpURLConnection
                conn.requestMethod = "POST"
                conn.setRequestProperty("Content-Type", "application/json")
                conn.setRequestProperty("Authorization", "Bearer $token")
                conn.doOutput = true
                
                val body = JSONObject().apply {
                    put("calleeUid", calleeUid)
                    put("callId", callId)
                }.toString()
                
                conn.outputStream.use { os ->
                    val input = body.toByteArray(Charsets.UTF_8)
                    os.write(input, 0, input.size)
                }
                
                val responseCode = conn.responseCode
                Log.d(TAG, "Push notification triggered. Status: $responseCode")
            } catch (e: Exception) {
                Log.e(TAG, "Failed to trigger push notification", e)
            }
        }
    }

    /** @param analyse true = "Answer with analysis", false = "Answer without analysis" (own analysis only). */
    fun accept(analyse: Boolean) {
        scope.launch {
            val st = _state.value as? CallState.Incoming ?: return@launch
            val offer = pendingOffer ?: return@launch
            stopRinger(); timeoutJob?.cancel(); Notifier.cancelIncoming(app)
            analyseRemote = analyse
            _state.value = CallState.Connecting(st.peer)
            beginCallRuntime()
            try {
                val p = createPc(); pc = p
                p.awaitSetRemote(offer); remoteDescSet = true; drainIce(p)
                val answer = p.awaitAnswer(); p.awaitSetLocal(answer)
                signal("answer") { put("sdp", answer.description); put("analysisActive", analyseRemote) }
            } catch (e: Exception) {
                Log.e(TAG, "accept failed", e); finish("Could not connect", true)
            }
        }
    }

    fun reject() { scope.launch { finish("Declined", true) } }
    fun hangup() { scope.launch { finish("Call ended", true) } }

    /** An incoming call cannot be minimised: it has to be answered or declined first. */
    fun setMinimised(on: Boolean) {
        val st = _state.value
        _minimised.value = on && (st is CallState.Outgoing || st is CallState.Connecting || st is CallState.Active)
    }

    fun setMuted(m: Boolean) { _muted.value = m; track?.setEnabled(!m) }
    fun setSpeaker(on: Boolean) { _speaker.value = on; applySpeaker(on) }

    // ------------------------------------------------------------------ signaling
    private fun signal(type: String, extra: JSONObject.() -> Unit = {}): Boolean =
        signaling.send(JSONObject().put("type", type).put("to", peer).put("callId", callId).apply(extra))

    private fun onSignal(m: JSONObject) {
        val id = m.optString("callId")
        when (val type = m.optString("type")) {
            "offer" -> onOffer(m)
            "answer" -> if (id.isNotEmpty() && id == callId) onAnswer(m)
            "ice" -> if (id.isNotEmpty() && id == callId) onIce(m)
            "hangup", "reject" -> if (id.isNotEmpty() && id == callId) finish(
                when {
                    type == "hangup" -> "Call ended"
                    m.optString("reason") == "busy" -> "User is busy"
                    else -> "Call declined"
                }, false)
        }
    }

    private fun onOffer(m: JSONObject) {
        val from = m.optString("from"); val id = m.optString("callId"); val sdp = m.optString("sdp")
        if (from.isBlank() || id.isBlank() || sdp.isBlank()) return
        val st = _state.value
        if (st !is CallState.Idle && st !is CallState.Ended) {
            signaling.send(JSONObject().put("type", "reject").put("to", from).put("callId", id).put("reason", "busy"))
            return
        }
        resetCall()
        peer = from; callId = id
        pendingOffer = SessionDescription(SessionDescription.Type.OFFER, sdp)
        isCaller = false
        _peerAnalysing.value = m.optBoolean("analysisActive")
        _peerName.value = directory.cachedName(from) ?: "Unknown caller"
        _peerPhoto.value = directory.cachedPhoto(from)
        _state.value = CallState.Incoming(from, _peerAnalysing.value)
        Notifier.showIncoming(app, _peerName.value)
        startRinger()
        armTimeout()
        // Resolve uid -> name and photo, then update the UI + notification if the call is still ringing.
        scope.launch {
            val caller = directory.profileOf(from) ?: return@launch
            if (callId != id) return@launch
            _peerName.value = caller.displayName
            _peerPhoto.value = caller.photoUrl
            if (_state.value is CallState.Incoming) Notifier.showIncoming(app, caller.displayName)
        }
    }

    private fun onAnswer(m: JSONObject) {
        scope.launch {
            val p = pc ?: return@launch
            if (_state.value !is CallState.Outgoing) return@launch
            try {
                _peerAnalysing.value = m.optBoolean("analysisActive")
                p.awaitSetRemote(SessionDescription(SessionDescription.Type.ANSWER, m.getString("sdp")))
                remoteDescSet = true; drainIce(p)
                timeoutJob?.cancel()
                _state.value = CallState.Connecting(peer)
            } catch (e: Exception) { Log.e(TAG, "answer failed", e); finish("Could not connect", true) }
        }
    }

    private fun onIce(m: JSONObject) {
        val s = _state.value
        if (s is CallState.Idle || s is CallState.Ended) return
        val cand = m.optString("candidate")
        if (cand.isEmpty() || cand.length > 2048) return
        val c = IceCandidate(m.optString("sdpMid"), m.optInt("sdpMLineIndex"), cand)
        Log.d(TAG, "remote candidate: ${c.kind()}")
        val p = pc
        if (p != null && remoteDescSet) p.addIceCandidate(c) else pendingIce += c
    }

    private fun sendIce(c: IceCandidate) {
        signal("ice") { put("sdpMid", c.sdpMid); put("sdpMLineIndex", c.sdpMLineIndex); put("candidate", c.sdp) }
    }

    private fun drainIce(p: PeerConnection) { pendingIce.forEach { p.addIceCandidate(it) }; pendingIce.clear() }

    // ------------------------------------------------------------------ WebRTC
    private fun buildFactory(): PeerConnectionFactory {
        PeerConnectionFactory.initialize(
            PeerConnectionFactory.InitializationOptions.builder(app).createInitializationOptions())
        val adm = JavaAudioDeviceModule.builder(app).createAudioDeviceModule()
        return PeerConnectionFactory.builder().setAudioDeviceModule(adm).createPeerConnectionFactory()
    }

    /** Tap of exactly what the user HEARS = the remote party's decoded voice. Never the local mic. */
    private val remoteSink = AudioTrackSink { data, bitsPerSample, sampleRate, channels, frames, _ ->
        if (bitsPerSample != 16) return@AudioTrackSink
        val d = detector ?: return@AudioTrackSink
        val n = frames * channels * 2
        val buf = data.duplicate()
        if (buf.remaining() < n) return@AudioTrackSink
        val bytes = ByteArray(n).also { buf.get(it) }
        d.feed(bytes, sampleRate, channels)
    }

    private val observer = object : PcObserver() {
        override fun onAddTrack(receiver: RtpReceiver, streams: Array<out MediaStream>) {
            (receiver.track() as? AudioTrack)?.let { it.addSink(remoteSink); remoteTrack = it }
        }
        override fun onIceCandidate(c: IceCandidate) {
            Log.d(TAG, "local candidate: ${c.kind()}")
            scope.launch { heldLocalIce?.add(c) ?: sendIce(c) }
        }
        override fun onIceGatheringChange(s: PeerConnection.IceGatheringState) { Log.d(TAG, "ICE gathering: $s") }
        override fun onIceConnectionChange(s: PeerConnection.IceConnectionState) { Log.i(TAG, "ICE connection: $s") }
        override fun onConnectionChange(s: PeerConnection.PeerConnectionState) {
            Log.i(TAG, "peer connection: $s")
            scope.launch { onPcState(s) }
        }
    }

    /** host = LAN address, srflx = public address via STUN, relay = via TURN. */
    private fun IceCandidate.kind(): String = Regex("typ (\\w+)").find(sdp)?.groupValues?.get(1) ?: "?"

    /** STUN + optional TURN (local.properties: turn.urls / turn.username / turn.credential) + any server-provided list. */
    private fun iceServers(): List<PeerConnection.IceServer> = buildList {
        add(PeerConnection.IceServer.builder("stun:stun.l.google.com:19302").createIceServer())
        val turn = BuildConfig.TURN_URLS.split(',').map { it.trim() }.filter { it.isNotEmpty() }
        if (turn.isNotEmpty()) add(PeerConnection.IceServer.builder(turn)
            .setUsername(BuildConfig.TURN_USERNAME).setPassword(BuildConfig.TURN_CREDENTIAL).createIceServer())
        addAll(Api.parseIce(store.iceJson))
    }

    private fun createPc(): PeerConnection {
        val ice = iceServers()
        Log.i(TAG, "ICE servers: STUN" + if (BuildConfig.TURN_URLS.isBlank()) " only (no TURN configured)" else " + TURN")
        val cfg = PeerConnection.RTCConfiguration(ice).apply {
            sdpSemantics = PeerConnection.SdpSemantics.UNIFIED_PLAN
            continualGatheringPolicy = PeerConnection.ContinualGatheringPolicy.GATHER_CONTINUALLY
            bundlePolicy = PeerConnection.BundlePolicy.MAXBUNDLE
            rtcpMuxPolicy = PeerConnection.RtcpMuxPolicy.REQUIRE
        }
        val p = factory.createPeerConnection(cfg, observer) ?: error("PeerConnection creation failed")
        source = factory.createAudioSource(MediaConstraints())
        track = factory.createAudioTrack("mic0", source).also { it.setEnabled(true); p.addTrack(it, listOf("stream0")) }
        return p
    }

    private fun onPcState(s: PeerConnection.PeerConnectionState) {
        when (s) {
            PeerConnection.PeerConnectionState.CONNECTED -> {
                val st = _state.value
                if (st is CallState.Connecting || st is CallState.Outgoing) {
                    timeoutJob?.cancel()
                    _state.value = CallState.Active(peer, SystemClock.elapsedRealtime())
                    startDetection()
                }
            }
            PeerConnection.PeerConnectionState.FAILED -> finish(
                if (_state.value is CallState.Active) "Connection lost"
                else "Couldn't connect: your networks blocked a direct connection", true)
            else -> Unit
        }
    }

    // ------------------------------------------------------------------ deepfake detection
    private fun startDetection() {
        if (!analyseRemote) {
            _analysis.value = Verdict.Off(if (isCaller) "you called without analysis" else "you answered without analysis")
            return
        }
        val id = callId
        detectorJob = scope.launch {
            if (auth.idToken() == null) { _analysis.value = Verdict.Off("not signed in"); return@launch }
            if (callId != id || _state.value !is CallState.Active) return@launch
            val d = DeepfakeDetector(callId, peer) { force -> auth.idToken(force) }
            detector = d
            d.start()
            var wasBad = false
            d.verdict.collect { v ->
                _analysis.value = v
                val bad = v is Verdict.Suspicious
                if (bad && !wasBad) alertUser()
                wasBad = bad
            }
        }
    }

    private fun alertUser() {
        runCatching {
            val vib = app.getSystemService(Vibrator::class.java)
            vib?.vibrate(VibrationEffect.createWaveform(longArrayOf(0, 400, 150, 400, 150, 400), -1))
        }
    }

    // ------------------------------------------------------------------ lifecycle helpers
    private fun armTimeout() {
        timeoutJob?.cancel()
        timeoutJob = scope.launch {
            delay(RING_TIMEOUT_MS.milliseconds)
            finish(if (_state.value is CallState.Incoming) "Missed call" else "No answer", true)
        }
    }

    private fun resetCall() {
        pendingOffer = null; pendingIce.clear(); remoteDescSet = false; heldLocalIce = null
        analyseRemote = false; _peerAnalysing.value = false
        _muted.value = false; _speaker.value = false; _minimised.value = false
        _analysis.value = Verdict.Off("Not in a call")
    }

    private fun flashEnded(reason: String) {
        _state.value = CallState.Ended(reason)
        scope.launch { delay(1_800.milliseconds); if (_state.value is CallState.Ended) { _state.value = CallState.Idle; _minimised.value = false } }
    }

    private fun finish(reason: String, notifyPeer: Boolean) {
        val st = _state.value
        if (st is CallState.Idle || st is CallState.Ended) return
        Log.i(TAG, "call ended: $reason (state was ${st::class.simpleName}, notifyPeer=$notifyPeer)")
        if (notifyPeer) signal(if (st is CallState.Incoming) "reject" else "hangup")

        stopRinger(); timeoutJob?.cancel(); detectorJob?.cancel()
        val d = detector; detector = null; d?.stop()
        runCatching { remoteTrack?.removeSink(remoteSink) }; remoteTrack = null
        runCatching { pc?.close(); pc?.dispose() }; pc = null
        runCatching { track?.dispose(); source?.dispose() }; track = null; source = null
        pendingOffer = null; pendingIce.clear(); remoteDescSet = false

        endCallRuntime()
        Notifier.cancelIncoming(app)
        _analysis.value = Verdict.Off("Not in a call")
        flashEnded(reason)
    }

    private fun beginCallRuntime() {
        runCatching { CallService.start(app, _peerName.value) }.onFailure { Log.w(TAG, "FGS start failed", it) }
        audioManager.mode = AudioManager.MODE_IN_COMMUNICATION
        focusReq = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
            .setAudioAttributes(AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
            .build().also { audioManager.requestAudioFocus(it) }
        applySpeaker(false)
    }

    @Suppress("DEPRECATION")
    private fun endCallRuntime() {
        focusReq?.let { audioManager.abandonAudioFocusRequest(it) }; focusReq = null
        if (Build.VERSION.SDK_INT >= 31) audioManager.clearCommunicationDevice()
        else audioManager.isSpeakerphoneOn = false
        audioManager.mode = AudioManager.MODE_NORMAL
        CallService.stop(app)
    }

    @Suppress("DEPRECATION")
    private fun applySpeaker(on: Boolean) {
        if (Build.VERSION.SDK_INT >= 31) {
            val type = if (on) AudioDeviceInfo.TYPE_BUILTIN_SPEAKER else AudioDeviceInfo.TYPE_BUILTIN_EARPIECE
            audioManager.availableCommunicationDevices.firstOrNull { it.type == type }
                ?.let { audioManager.setCommunicationDevice(it) }
        } else audioManager.isSpeakerphoneOn = on
    }

    private fun startRinger() {
        runCatching {
            ringtone = RingtoneManager.getRingtone(app, RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE))
                ?.apply { if (Build.VERSION.SDK_INT >= 28) isLooping = true; play() }
        }
    }
    private fun stopRinger() { ringtone?.stop(); ringtone = null }
}

// ---------------------------------------------------------------------- WebRTC helpers
private open class PcObserver : PeerConnection.Observer {
    override fun onSignalingChange(s: PeerConnection.SignalingState) {}
    override fun onIceConnectionChange(s: PeerConnection.IceConnectionState) {}
    override fun onIceConnectionReceivingChange(b: Boolean) {}
    override fun onIceGatheringChange(s: PeerConnection.IceGatheringState) {}
    override fun onIceCandidate(c: IceCandidate) {}
    override fun onIceCandidatesRemoved(c: Array<out IceCandidate>) {}
    override fun onAddStream(s: MediaStream) {}
    override fun onRemoveStream(s: MediaStream) {}
    override fun onDataChannel(d: DataChannel) {}
    override fun onRenegotiationNeeded() {}
}

private open class SdpAdapter : SdpObserver {
    override fun onCreateSuccess(d: SessionDescription) {}
    override fun onSetSuccess() {}
    override fun onCreateFailure(e: String?) {}
    override fun onSetFailure(e: String?) {}
}

private suspend fun PeerConnection.awaitOffer(): SessionDescription = suspendCancellableCoroutine { c ->
    createOffer(object : SdpAdapter() {
        override fun onCreateSuccess(d: SessionDescription) = c.resume(d)
        override fun onCreateFailure(e: String?) = c.resumeWithException(IllegalStateException(e))
    }, MediaConstraints())
}

private suspend fun PeerConnection.awaitAnswer(): SessionDescription = suspendCancellableCoroutine { c ->
    createAnswer(object : SdpAdapter() {
        override fun onCreateSuccess(d: SessionDescription) = c.resume(d)
        override fun onCreateFailure(e: String?) = c.resumeWithException(IllegalStateException(e))
    }, MediaConstraints())
}

private suspend fun PeerConnection.awaitSetLocal(d: SessionDescription): Unit = suspendCancellableCoroutine { c ->
    setLocalDescription(object : SdpAdapter() {
        override fun onSetSuccess() = c.resume(Unit)
        override fun onSetFailure(e: String?) = c.resumeWithException(IllegalStateException(e))
    }, d)
}

private suspend fun PeerConnection.awaitSetRemote(d: SessionDescription): Unit = suspendCancellableCoroutine { c ->
    setRemoteDescription(object : SdpAdapter() {
        override fun onSetSuccess() = c.resume(Unit)
        override fun onSetFailure(e: String?) = c.resumeWithException(IllegalStateException(e))
    }, d)
}
