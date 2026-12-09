package com.truevoice.app.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.ui.platform.LocalContext
import com.truevoice.app.notify.MessageNotifier
import coil.compose.AsyncImage
import com.truevoice.app.R
import com.truevoice.app.data.ChatMessage
import com.truevoice.app.data.MessageStatus
import com.truevoice.app.data.Messenger
import com.truevoice.app.data.UserHit
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

private val Blue = Color(0xFF0099FF)
private val Ink = Color(0xFF2C3E50)

/** One row in the chat list: a day header or a message. */
private sealed interface ChatRow {
    val key: String
    data class Day(val label: String) : ChatRow { override val key = "day-$label" }
    data class Msg(val m: ChatMessage) : ChatRow { override val key = m.id }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChatScreen(
    messenger: Messenger,
    peer: UserHit,
    isFriend: Boolean,
    onBack: () -> Unit,
) {
    BackHandler(onBack = onBack)
    val messages by remember(peer.uid) { messenger.messages(peer.uid) }.collectAsStateWithLifecycle(emptyList())
    var draft by rememberSaveable(peer.uid) { mutableStateOf("") }
    val listState = rememberLazyListState()
    val ctx = LocalContext.current

    // While this chat is on screen: no notifications for it, and clear any already showing.
    LifecycleResumeEffect(peer.uid) {
        MessageNotifier.activeChat = peer.uid
        MessageNotifier.cancel(ctx, peer.uid)
        onPauseOrDispose { if (MessageNotifier.activeChat == peer.uid) MessageNotifier.activeChat = null }
    }

    // Newest first, because the list is drawn bottom-up (reverseLayout) like a messenger.
    val rows = remember(messages) { buildRows(messages).asReversed() }

    // Anything shown on this screen counts as read; also keep the view pinned to the newest message.
    LaunchedEffect(messages.size) {
        messenger.markRead(peer.uid)
        if (messages.isNotEmpty()) listState.animateScrollToItem(0)
    }

    Scaffold(
        topBar = {
            TopAppBar(
                navigationIcon = {
                    IconButton(onClick = onBack) { Icon(painterResource(R.drawable.ic_back), "Back") }
                },
                title = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(38.dp).clip(CircleShape).background(Color(0xFFE0E0E0)), contentAlignment = Alignment.Center) {
                            if (peer.photoUrl != null) {
                                AsyncImage(model = peer.photoUrl, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                            } else {
                                Icon(painterResource(R.drawable.ic_person), null, tint = Color.White, modifier = Modifier.size(22.dp))
                            }
                        }
                        Spacer(Modifier.width(12.dp))
                        Text(peer.displayName, fontWeight = FontWeight.Bold, fontSize = 18.sp, color = Ink)
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = Color.White)
            )
        },
        bottomBar = {
            Surface(color = Color.White, shadowElevation = 6.dp) {
                if (!isFriend) {
                    Text(
                        "You can only message friends.",
                        color = Color.Gray, fontSize = 13.sp,
                        modifier = Modifier.fillMaxWidth().padding(16.dp)
                    )
                } else {
                    Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        OutlinedTextField(
                            value = draft,
                            onValueChange = { draft = it.take(Messenger.MAX_LENGTH) },
                            placeholder = { Text("Message", color = Color.Gray) },
                            maxLines = 5,
                            shape = RoundedCornerShape(24.dp),
                            modifier = Modifier.weight(1f)
                        )
                        Spacer(Modifier.width(8.dp))
                        val canSend = draft.isNotBlank()
                        IconButton(
                            onClick = { messenger.send(peer.uid, draft); draft = "" },
                            enabled = canSend,
                            modifier = Modifier.size(48.dp).clip(CircleShape).background(if (canSend) Blue else Color(0xFFB0BEC5))
                        ) {
                            Icon(painterResource(R.drawable.ic_send), contentDescription = "Send", tint = Color.White, modifier = Modifier.size(22.dp))
                        }
                    }
                }
            }
        },
        containerColor = Color(0xFFF0F4F8)
    ) { padding ->
        if (messages.isEmpty()) {
            Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.Center) {
                Text(
                    "No messages yet.\nMessages are stored only on this phone.",
                    color = Color.Gray, fontSize = 13.sp, textAlign = androidx.compose.ui.text.style.TextAlign.Center
                )
            }
        } else {
            LazyColumn(
                state = listState,
                reverseLayout = true,
                modifier = Modifier.fillMaxSize().padding(padding),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp)
            ) {
                items(rows, key = { it.key }) { row ->
                    when (row) {
                        is ChatRow.Day -> DayHeader(row.label)
                        is ChatRow.Msg -> Bubble(row.m, onRetry = { messenger.retry(row.m.id) })
                    }
                }
            }
        }
    }
}

@Composable
private fun DayHeader(label: String) {
    Box(Modifier.fillMaxWidth().padding(vertical = 8.dp), contentAlignment = Alignment.Center) {
        Text(
            label, fontSize = 12.sp, color = Color(0xFF546E7A),
            modifier = Modifier.background(Color(0xFFE1E8EE), RoundedCornerShape(10.dp)).padding(horizontal = 10.dp, vertical = 4.dp)
        )
    }
}

@Composable
private fun Bubble(m: ChatMessage, onRetry: () -> Unit) {
    val mine = m.outgoing
    val failed = m.status == MessageStatus.FAILED
    Row(
        Modifier.fillMaxWidth().padding(vertical = 3.dp),
        horizontalArrangement = if (mine) Arrangement.End else Arrangement.Start
    ) {
        Column(
            Modifier
                .widthIn(max = 290.dp)
                .background(
                    if (mine) Blue else Color.White,
                    RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp, bottomStart = if (mine) 16.dp else 4.dp, bottomEnd = if (mine) 4.dp else 16.dp)
                )
                .then(if (failed) Modifier.clickable(onClick = onRetry) else Modifier)
                .padding(horizontal = 12.dp, vertical = 8.dp),
            horizontalAlignment = Alignment.End
        ) {
            Text(m.text, color = if (mine) Color.White else Ink, fontSize = 15.sp)
            Spacer(Modifier.height(2.dp))
            val time = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(m.timestamp))
            val status = when (m.status) {
                MessageStatus.SENDING -> " · Sending…"
                MessageStatus.SENT -> " · Sent"
                MessageStatus.FAILED -> " · Not sent, tap to retry"
                MessageStatus.RECEIVED -> ""
            }
            Text(
                time + status, fontSize = 11.sp,
                color = when {
                    failed -> Color(0xFFFFCDD2)
                    mine -> Color.White.copy(alpha = 0.8f)
                    else -> Color.Gray
                }
            )
        }
    }
}

/** Messages in time order with a day header before each new day. */
private fun buildRows(messages: List<ChatMessage>): List<ChatRow> {
    val out = ArrayList<ChatRow>(messages.size + 8)
    var lastDay: String? = null
    for (m in messages) {
        val day = dayLabel(m.timestamp)
        if (day != lastDay) { out += ChatRow.Day(day); lastDay = day }
        out += ChatRow.Msg(m)
    }
    return out
}

private fun dayLabel(ts: Long): String {
    val c = Calendar.getInstance().apply { timeInMillis = ts }
    val today = Calendar.getInstance()
    val yesterday = Calendar.getInstance().apply { add(Calendar.DAY_OF_YEAR, -1) }
    fun same(a: Calendar, b: Calendar) = a.get(Calendar.YEAR) == b.get(Calendar.YEAR) && a.get(Calendar.DAY_OF_YEAR) == b.get(Calendar.DAY_OF_YEAR)
    return when {
        same(c, today) -> "Today"
        same(c, yesterday) -> "Yesterday"
        c.get(Calendar.YEAR) == today.get(Calendar.YEAR) -> SimpleDateFormat("d MMMM", Locale.getDefault()).format(Date(ts))
        else -> SimpleDateFormat("d MMMM yyyy", Locale.getDefault()).format(Date(ts))
    }
}
