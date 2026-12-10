package com.truevoice.app.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import com.truevoice.app.notify.MessageNotifier
import com.truevoice.app.R
import com.truevoice.app.data.ChatMessage
import com.truevoice.app.data.MessageStatus
import com.truevoice.app.data.Messenger
import com.truevoice.app.data.UserHit
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

/** One row in the chat list: a day header or a message. */
private sealed interface ChatRow {
    val key: String
    data class Day(val label: String) : ChatRow { override val key = "day-$label" }
    data class Msg(val m: ChatMessage) : ChatRow { override val key = m.id }
}

@Composable
fun ChatScreen(
    messenger: Messenger,
    peer: UserHit,
    isFriend: Boolean,
    draft: String,
    onDraftChange: (String) -> Unit,
    onCall: () -> Unit,
    onOpenProfile: () -> Unit,
    onBack: () -> Unit,
) {
    BackHandler(onBack = onBack)
    val messages by remember(peer.uid) { messenger.messages(peer.uid) }.collectAsStateWithLifecycle(emptyList())
    // Ids picked by long-pressing messages, or null when not selecting.
    var selection by remember(peer.uid) { mutableStateOf<Set<String>?>(null) }
    val picked = selection?.let { ids -> messages.mapNotNullTo(mutableSetOf()) { m -> m.id.takeIf { it in ids } } }
    var confirmDelete by remember { mutableStateOf(false) }
    BackHandler(enabled = selection != null) { selection = null }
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

    // Anything shown on this screen counts as read.
    LaunchedEffect(messages) { messenger.markRead(peer.uid) }
    // Jump to a message that just arrived or was sent, but stay put when older ones are deleted.
    val newest = messages.lastOrNull()
    var newestSeen by remember(peer.uid) { mutableLongStateOf(0L) }
    LaunchedEffect(newest?.id) {
        if (newest != null && newest.timestamp >= newestSeen) {
            newestSeen = newest.timestamp
            listState.animateScrollToItem(0)
        }
    }

    Scaffold(
        topBar = {
            BrandHeader {
                val bar = Modifier.fillMaxWidth().padding(start = 4.dp, end = 8.dp, top = 6.dp, bottom = 12.dp).heightIn(min = 52.dp)
                if (picked != null) SelectionHeader(
                    picked.size, fontSize = 19.sp,
                    onClose = { selection = null }, onDelete = { confirmDelete = true }, modifier = bar
                ) else Row(bar, verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = onBack) { Icon(painterResource(R.drawable.ic_back), "Back", tint = Color.White) }
                    Row(
                        Modifier.weight(1f).clip(RoundedCornerShape(26.dp))
                            .clickable(onClickLabel = "Open profile", onClick = onOpenProfile).padding(4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Avatar(peer.displayName, peer.photoUrl, 42.dp, Modifier.border(2.dp, Color.White, CircleShape))
                        Spacer(Modifier.width(12.dp))
                        Text(peer.displayName, fontWeight = FontWeight.Bold, fontSize = 19.sp, color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    IconButton(onClick = onCall) { Icon(painterResource(R.drawable.ic_phone), "Call ${peer.displayName}", tint = Color.White) }
                }
            }
        },
        bottomBar = {
            Surface(color = Color.White, modifier = Modifier.fillMaxWidth()) {
              // Stay above the navigation bar, and above the keyboard while typing.
              Box(Modifier.windowInsetsPadding(WindowInsets.navigationBars.union(WindowInsets.ime))) {
                if (!isFriend) {
                    Text(
                        "You can only message friends.",
                        color = Brand.Slate, fontSize = 13.sp,
                        modifier = Modifier.fillMaxWidth().padding(16.dp)
                    )
                } else {
                    Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        TextField(
                            value = draft,
                            onValueChange = { onDraftChange(it.take(Messenger.MAX_LENGTH)) },
                            placeholder = { Text("Message", color = Brand.Slate) },
                            maxLines = 5,
                            shape = RoundedCornerShape(24.dp),
                            colors = TextFieldDefaults.colors(
                                focusedContainerColor = Brand.Mist, unfocusedContainerColor = Brand.Mist,
                                focusedIndicatorColor = Color.Transparent, unfocusedIndicatorColor = Color.Transparent
                            ),
                            modifier = Modifier.weight(1f)
                        )
                        Spacer(Modifier.width(8.dp))
                        val canSend = draft.isNotBlank()
                        IconButton(
                            onClick = { messenger.send(peer.uid, draft); onDraftChange("") },
                            enabled = canSend,
                            modifier = Modifier.size(48.dp).clip(CircleShape).background(if (canSend) Brand.Blue else Color(0xFFA9BEDA))
                        ) {
                            Icon(painterResource(R.drawable.ic_send), contentDescription = "Send", tint = Color.White, modifier = Modifier.size(22.dp))
                        }
                    }
                }
              }
            }
        },
        containerColor = Brand.Mist
    ) { padding ->
        if (messages.isEmpty()) {
            Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.Center) {
                EmptyState(R.drawable.ic_chat, "Say hello to ${peer.displayName}", "Messages are stored only on this phone.")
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
                        is ChatRow.Msg -> Bubble(
                            row.m,
                            selected = picked?.contains(row.m.id),
                            onToggle = { selection = selection.orEmpty().toggle(row.m.id) },
                            onRetry = { messenger.retry(row.m.id) }
                        )
                    }
                }
            }
        }
    }

    if (confirmDelete && !picked.isNullOrEmpty()) DeleteDialog(
        title = if (picked.size == 1) "Delete this message?" else "Delete ${picked.size} messages?",
        text = "Permanently deleted from this phone only. ${peer.displayName} keeps their copy.",
        onConfirm = {
            messenger.deleteMessages(picked)
            confirmDelete = false
            selection = null
        },
        onDismiss = { confirmDelete = false }
    )
}

@Composable
private fun DayHeader(label: String) {
    Box(Modifier.fillMaxWidth().padding(vertical = 8.dp), contentAlignment = Alignment.Center) {
        Text(
            label, fontSize = 12.sp, color = Brand.Deep, fontWeight = FontWeight.SemiBold,
            modifier = Modifier.background(Brand.Ice, RoundedCornerShape(10.dp)).padding(horizontal = 10.dp, vertical = 4.dp)
        )
    }
}

/** @param selected null when not selecting, otherwise whether this message is picked. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun Bubble(m: ChatMessage, selected: Boolean?, onToggle: () -> Unit, onRetry: () -> Unit) {
    val mine = m.outgoing
    val failed = m.status == MessageStatus.FAILED
    val haptics = LocalHapticFeedback.current
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
            .background(if (selected == true) Brand.Sky.copy(alpha = 0.28f) else Color.Transparent)
            // The whole row reacts, so short messages are easy to pick.
            .combinedClickable(
                interactionSource = null, indication = null,
                onLongClickLabel = "Select message",
                onLongClick = { haptics.performHapticFeedback(HapticFeedbackType.LongPress); onToggle() },
                onClick = { if (selected != null) onToggle() else if (failed) onRetry() }
            )
            .semantics { if (selected != null) this.selected = selected }
            .padding(horizontal = 4.dp, vertical = 3.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (selected != null) { SelectionCircle(selected); Spacer(Modifier.width(8.dp)) }
        Box(Modifier.weight(1f), contentAlignment = if (mine) Alignment.CenterEnd else Alignment.CenterStart) {
        Column(
            Modifier
                .widthIn(max = 290.dp)
                .background(
                    if (mine) Brand.Blue else Color.White,
                    RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp, bottomStart = if (mine) 16.dp else 4.dp, bottomEnd = if (mine) 4.dp else 16.dp)
                )
                .padding(horizontal = 12.dp, vertical = 8.dp),
            horizontalAlignment = Alignment.End
        ) {
            Text(m.text, color = if (mine) Color.White else Brand.Ink, fontSize = 15.sp)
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
                    mine -> Color.White.copy(alpha = 0.85f)
                    else -> Brand.Slate
                }
            )
        }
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

/** Time for today's messages, otherwise the day, for the chat list. */
internal fun chatListTime(ts: Long): String = dayLabel(ts).let {
    if (it == "Today") SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(ts)) else it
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
