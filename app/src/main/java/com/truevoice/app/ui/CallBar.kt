package com.truevoice.app.ui

import android.os.SystemClock
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.truevoice.app.R
import com.truevoice.app.call.CallManager
import com.truevoice.app.call.CallState
import com.truevoice.app.call.Verdict
import kotlinx.coroutines.delay

/** The minimised call, drawn by every [BrandHeader] while a call is minimised. Null the rest of the time. */
internal val LocalCallBar = staticCompositionLocalOf<(@Composable () -> Unit)?> { null }

/** "02:13", ticking. */
@Composable
internal fun rememberCallTime(startedAt: Long): String {
    var secs by remember(startedAt) { mutableLongStateOf((SystemClock.elapsedRealtime() - startedAt) / 1000) }
    LaunchedEffect(startedAt) {
        while (true) { secs = (SystemClock.elapsedRealtime() - startedAt) / 1000; delay(500) }
    }
    return "%02d:%02d".format(secs / 60, secs % 60)
}

/** A running call in the app header. Tapping it returns to the call screen; the deepfake warning shows here too. */
@Composable
internal fun CallBar(cm: CallManager, state: CallState) {
    val name by cm.peerName.collectAsStateWithLifecycle()
    val photo by cm.peerPhoto.collectAsStateWithLifecycle()
    val muted by cm.muted.collectAsStateWithLifecycle()
    val verdict by cm.analysis.collectAsStateWithLifecycle()
    val ended = state is CallState.Ended
    val suspicious = verdict as? Verdict.Suspicious

    val status = when (state) {
        is CallState.Active -> {
            val time = rememberCallTime(state.startedAt)
            when (verdict) {
                is Verdict.Suspicious -> "⚠ Possible AI voice (${((suspicious?.score ?: 0f) * 100).toInt()}%). Don't share codes or money."
                is Verdict.Clear -> "$time · No AI voice detected"
                Verdict.Starting -> "$time · Checking voice…"
                Verdict.Unavailable -> "$time · Voice not checked"
                is Verdict.Off -> time
            }
        }
        is CallState.Ended -> state.reason
        is CallState.Connecting -> "Connecting…"
        else -> "Calling…"
    }
    val color = when {
        ended -> Color(0xFF455A64)
        suspicious != null -> Brand.Danger
        else -> Brand.Success
    }

    Row(
        Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, top = 8.dp)
            .clip(RoundedCornerShape(20.dp)).background(color)
            .clickable(enabled = !ended, onClickLabel = "Return to call") { cm.setMinimised(false) }
            .padding(start = 10.dp, end = 6.dp, top = 6.dp, bottom = 6.dp).heightIn(min = 44.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Avatar(name, photo, 36.dp, Modifier.border(1.5.dp, Color.White, CircleShape))
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(name, color = Color.White, fontSize = 15.sp, lineHeight = 19.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(status, color = Color.White, fontSize = 13.sp, lineHeight = 16.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        if (!ended) {
            if (state is CallState.Active) IconButton(
                onClick = { cm.setMuted(!muted) },
                colors = IconButtonDefaults.iconButtonColors(
                    containerColor = if (muted) Color.White else Color.White.copy(alpha = 0.2f),
                    contentColor = if (muted) Brand.Navy else Color.White
                )
            ) { Icon(painterResource(if (muted) R.drawable.ic_mic_off else R.drawable.ic_mic), if (muted) "Unmute" else "Mute", Modifier.size(22.dp)) }
            IconButton(onClick = { cm.hangup() }, colors = IconButtonDefaults.iconButtonColors(containerColor = Color.White, contentColor = Brand.Danger)) {
                Icon(painterResource(R.drawable.ic_call_end), "Hang up", Modifier.size(24.dp))
            }
        }
    }
}
