package com.truevoice.app.ui

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.SystemClock
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.truevoice.app.TrueVoiceApp
import com.truevoice.app.call.CallManager
import com.truevoice.app.call.CallState
import com.truevoice.app.call.Verdict
import com.truevoice.app.data.AuthStage
import com.truevoice.app.data.UserHit
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@Composable
fun TrueVoiceRoot(app: TrueVoiceApp) {
    MaterialTheme {
        Surface(Modifier.fillMaxSize()) {
            val state by app.callManager.state.collectAsStateWithLifecycle()
            val stage by app.auth.stage.collectAsStateWithLifecycle()
            var onboarded by remember { mutableStateOf(app.store.onboarded) }
            val scope = rememberCoroutineScope()
            when {
                state !is CallState.Idle -> CallScreen(app.callManager, state, app.store.analysisEnabled)
                !onboarded -> OnboardingScreen(app) { onboarded = true }
                else -> when (val s = stage) {
                    AuthStage.Loading -> LoadingScreen()
                    AuthStage.SignedOut -> AuthScreen(app.auth)
                    is AuthStage.NeedsVerification -> VerifyEmailScreen(app.auth, s.email)
                    AuthStage.NeedsName -> ChooseNameScreen(app.auth, app.directory)
                    is AuthStage.Error -> AuthErrorScreen(s.message,
                        onRetry = { scope.launch { app.auth.refresh() } },
                        onSignOut = { app.auth.signOut() })
                    is AuthStage.Ready -> HomeScreen(app, s)
                }
            }
        }
    }
}

// ---------------------------------------------------------------- permissions
/** Runs [action] once the microphone permission is granted, asking first if needed. */
@Composable
private fun rememberMicGate(): (() -> Unit) -> Unit {
    val ctx = LocalContext.current
    var pending by remember { mutableStateOf<(() -> Unit)?>(null) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        if (ok) pending?.invoke()
        else Toast.makeText(ctx, "Microphone access is required for calls. Enable it in Settings > Apps > TrueVoice.", Toast.LENGTH_LONG).show()
        pending = null
    }
    return { action ->
        if (ContextCompat.checkSelfPermission(ctx, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) action()
        else { pending = action; launcher.launch(Manifest.permission.RECORD_AUDIO) }
    }
}

// ---------------------------------------------------------------- onboarding / consent
@Composable
private fun OnboardingScreen(app: TrueVoiceApp, onDone: () -> Unit) {
    var analysis by remember { mutableStateOf(false) }
    var understood by remember { mutableStateOf(false) }
    val perms = buildList {
        add(Manifest.permission.RECORD_AUDIO)
        if (Build.VERSION.SDK_INT >= 33) add(Manifest.permission.POST_NOTIFICATIONS)
    }.toTypedArray()
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { onDone() }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(24.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Text("Welcome to TrueVoice", fontSize = 26.sp, fontWeight = FontWeight.Bold)
        Text("Private VoIP calls with optional AI-voice (deepfake) detection to help protect you from voice-clone scams.")

        SectionTitle("Permissions we will ask for")
        Text("• Microphone — to carry your voice in calls. Used only during a call.")
        Text("• Notifications — to show incoming calls and the ongoing-call controls.")

        SectionTitle("How deepfake detection works")
        Text("If you turn it on, the voice of the PERSON YOU ARE TALKING TO is sent, live and encrypted (TLS), to our detection server while the call is in progress. The server returns a real-time warning if the voice looks AI-generated.")
        Text("• Your own microphone audio is never sent to the detection server by your app.")
        Text("• The audio is analysed live and discarded immediately. It is never recorded or stored.")
        Text("• Your detection setting only controls whether YOU analyse the other person. The other person can do the same to you; you are told on the call screen when their app is analysing the call.")
        Text("• You can turn it off at any time. Calls work the same without it.")

        Card { Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Enable deepfake detection", fontWeight = FontWeight.SemiBold)
                Text("Off by default. Optional.", fontSize = 13.sp)
            }
            Switch(checked = analysis, onCheckedChange = { analysis = it })
        } }

        Row(verticalAlignment = Alignment.CenterVertically) {
            Checkbox(checked = understood, onCheckedChange = { understood = it })
            Text("I have read and understand how my call data is handled.", Modifier.weight(1f))
        }
        Button(
            enabled = understood,
            modifier = Modifier.fillMaxWidth(),
            onClick = { app.store.saveConsent(analysis); launcher.launch(perms) }
        ) { Text("Continue") }
    }
}

// ---------------------------------------------------------------- home / dialer
@Composable
private fun HomeScreen(app: TrueVoiceApp, me: AuthStage.Ready) {
    val cm = app.callManager
    val online by cm.connected.collectAsStateWithLifecycle()
    var query by remember { mutableStateOf("") }
    var results by remember { mutableStateOf<List<UserHit>>(emptyList()) }
    var searching by remember { mutableStateOf(false) }
    var searchError by remember { mutableStateOf<String?>(null) }
    var enabled by remember { mutableStateOf(app.store.analysisEnabled) }
    var confirm by remember { mutableStateOf(false) }
    val micGate = rememberMicGate()

    // Debounced prefix search over unique display names.
    LaunchedEffect(query) {
        searchError = null
        if (query.length < 2) { results = emptyList(); searching = false; return@LaunchedEffect }
        delay(300)
        searching = true
        runCatching { app.directory.search(query) }
            .onSuccess { hits -> results = hits.filter { it.uid != me.uid } }
            .onFailure { results = emptyList(); searchError = "Search failed. Check your connection." }
        searching = false
    }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(24.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Text("TrueVoice", fontSize = 26.sp, fontWeight = FontWeight.Bold)
        Text("Signed in as ${me.displayName}  •  " + if (online) "online" else "connecting…")

        OutlinedTextField(query, { query = it.trim().take(20) }, label = { Text("Search people by display name") },
            singleLine = true, modifier = Modifier.fillMaxWidth(),
            trailingIcon = { if (searching) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp) })
        searchError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        if (query.length >= 2 && !searching && results.isEmpty() && searchError == null) Text("No one found with that name.", fontSize = 13.sp)
        results.forEach { hit ->
            Card { Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(hit.displayName, Modifier.weight(1f), fontWeight = FontWeight.SemiBold)
                Button(enabled = online, onClick = { micGate { cm.placeCall(hit.uid, hit.displayName) } }) { Text("Call") }
            } }
        }

        Card { Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Deepfake detection", Modifier.weight(1f), fontWeight = FontWeight.SemiBold)
                Switch(checked = enabled, onCheckedChange = { on ->
                    if (on) confirm = true else { app.store.analysisEnabled = false; enabled = false }
                })
            }
            Text("When on, the other person's voice is analysed live by the detection server during calls you place. When you answer a call you choose \"with\" or \"without\" analysis for that call. Audio is not stored. The other person is told when analysis is in use.", fontSize = 13.sp)
        } }

        TextButton(onClick = { cm.disconnect(); app.store.clearSession(); app.auth.signOut() }) { Text("Sign out") }
    }

    if (confirm) AlertDialog(
        onDismissRequest = { confirm = false },
        title = { Text("Allow voice analysis?") },
        text = { Text("During calls, the other person's decoded voice will be sent over an encrypted connection to the detection server, in real time, so it can warn you about AI-generated voices. It is analysed live and not stored. The other person is told that call analysis is in use. You can turn this off at any time.") },
        confirmButton = { TextButton(onClick = { app.store.analysisEnabled = true; enabled = true; confirm = false }) { Text("Allow") } },
        dismissButton = { TextButton(onClick = { confirm = false }) { Text("Cancel") } }
    )
}

// ---------------------------------------------------------------- call screen
@Composable
private fun CallScreen(cm: CallManager, state: CallState, defaultAnalysis: Boolean) {
    val micGate = rememberMicGate()
    val verdict by cm.analysis.collectAsStateWithLifecycle()
    val muted by cm.muted.collectAsStateWithLifecycle()
    val speaker by cm.speaker.collectAsStateWithLifecycle()
    val peerAnalysing by cm.peerAnalysing.collectAsStateWithLifecycle()
    val peerName by cm.peerName.collectAsStateWithLifecycle()   // display name; state.peer is the uid

    Column(Modifier.fillMaxSize().padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.SpaceBetween) {
        when (state) {
            is CallState.Incoming -> {
                Header("Incoming call", peerName)
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    if (state.peerAnalyses) {
                        Card { Text("$peerName's app analyses call audio live to detect AI-generated voices. Audio is not recorded or stored.", Modifier.padding(16.dp)) }
                    }
                    Text("Analysis checks the other person's voice for AI generation. Your choice below applies to this call only.", fontSize = 13.sp)
                    val withA = { micGate { cm.accept(true) } }
                    val withoutA = { micGate { cm.accept(false) } }
                    if (defaultAnalysis) {
                        Button(modifier = Modifier.fillMaxWidth(), onClick = withA) { Text("Answer with analysis") }
                        OutlinedButton(modifier = Modifier.fillMaxWidth(), onClick = withoutA) { Text("Answer without analysis") }
                    } else {
                        Button(modifier = Modifier.fillMaxWidth(), onClick = withoutA) { Text("Answer without analysis") }
                        OutlinedButton(modifier = Modifier.fillMaxWidth(), onClick = withA) { Text("Answer with analysis") }
                    }
                    Button(modifier = Modifier.fillMaxWidth(), colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFB3261E)),
                        onClick = { cm.reject() }) { Text("Decline") }
                }
            }
            is CallState.Outgoing -> { Header("Calling…", peerName); HangUp(cm) }
            is CallState.Connecting -> { Header("Connecting…", peerName); HangUp(cm) }
            is CallState.Active -> {
                var secs by remember { mutableLongStateOf(0L) }
                LaunchedEffect(state.startedAt) {
                    while (true) { secs = (SystemClock.elapsedRealtime() - state.startedAt) / 1000; delay(500) }
                }
                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(20.dp)) {
                    Header("%02d:%02d".format(secs / 60, secs % 60), peerName)
                    VerdictBanner(verdict)
                    if (peerAnalysing) Text("$peerName's app is also analysing this call for AI-generated voices (live, not stored).", fontSize = 13.sp)
                }
                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        FilterChip(selected = muted, onClick = { cm.setMuted(!muted) }, label = { Text(if (muted) "Muted" else "Mute") })
                        FilterChip(selected = speaker, onClick = { cm.setSpeaker(!speaker) }, label = { Text("Speaker") })
                    }
                    HangUp(cm)
                }
            }
            is CallState.Ended -> { Header(state.reason, ""); Spacer(Modifier.height(1.dp)) }
            CallState.Idle -> Unit
        }
    }
}

@Composable private fun Header(title: String, sub: String) {
    Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.padding(top = 48.dp)) {
        Text(title, fontSize = 28.sp, fontWeight = FontWeight.Bold)
        if (sub.isNotEmpty()) Text(sub, fontSize = 20.sp)
    }
}

@Composable private fun HangUp(cm: CallManager) {
    Button(modifier = Modifier.fillMaxWidth(), colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFB3261E)),
        onClick = { cm.hangup() }) { Text("Hang up") }
}

@Composable private fun VerdictBanner(v: Verdict) {
    val (bg, text) = when (v) {
        is Verdict.Suspicious -> Color(0xFFB3261E) to "⚠ Possible AI-generated voice (${(v.score * 100).toInt()}%).\nDo not share codes, passwords or money."
        is Verdict.Clear -> Color(0xFF1B6B3A) to "No AI-generated voice detected"
        Verdict.Starting -> Color(0xFF455A64) to "Starting voice analysis…"
        Verdict.Unavailable -> Color(0xFF9A5B00) to "Voice analysis unavailable — this call is NOT being checked"
        is Verdict.Off -> Color(0xFF455A64) to "Voice analysis off: ${v.reason}"
    }
    Box(Modifier.fillMaxWidth().background(bg, RoundedCornerShape(14.dp)).padding(18.dp)) {
        Text(text, color = Color.White, fontWeight = FontWeight.Bold, fontSize = 16.sp)
    }
}

@Composable private fun SectionTitle(t: String) = Text(t, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
