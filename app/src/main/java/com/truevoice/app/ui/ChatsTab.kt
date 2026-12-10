package com.truevoice.app.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.truevoice.app.R
import com.truevoice.app.data.Conversation
import com.truevoice.app.data.MessageStatus
import com.truevoice.app.data.UserHit

/**
 * All chats, most recent first, each with its last message, time and unread count.
 * Long-pressing a chat starts selecting ([selected] becomes non-null); taps then pick chats instead of opening them.
 */
@Composable
fun ChatsTab(
    conversations: List<Conversation>,
    personFor: (uid: String) -> UserHit,
    selected: Set<String>?,
    onSelectedChange: (Set<String>?) -> Unit,
    onOpen: (UserHit) -> Unit,
    onFindFriends: () -> Unit,
    modifier: Modifier = Modifier,
) {
    BackHandler(enabled = selected != null) { onSelectedChange(null) }
    LazyColumn(
        modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        if (conversations.isEmpty()) item {
            EmptyState(R.drawable.ic_chat, "No chats yet", "Open a friend's profile and tap Message to start one.") {
                Button(onClick = onFindFriends) { Text("Go to friends") }
            }
        }
        items(conversations, key = { it.peerUid }) { c ->
            val person = personFor(c.peerUid)
            ChatRowCard(
                person, c,
                selected = selected?.contains(c.peerUid),
                onClick = { if (selected != null) onSelectedChange(selected.toggle(c.peerUid)) else onOpen(person) },
                onLongClick = { onSelectedChange(selected.orEmpty().toggle(c.peerUid)) },
                modifier = Modifier.animateItem()
            )
        }
    }
}

/** @param selected null when not selecting, otherwise whether this chat is picked. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ChatRowCard(
    person: UserHit, c: Conversation, selected: Boolean?, onClick: () -> Unit, onLongClick: () -> Unit, modifier: Modifier = Modifier
) {
    val unread = c.unread > 0
    val haptics = LocalHapticFeedback.current
    BrandCard(modifier) {
        Row(
            Modifier
                .background(if (selected == true) Brand.Ice else Color.Transparent)
                .combinedClickable(
                    onClick = onClick,
                    onLongClickLabel = "Select chat",
                    onLongClick = { haptics.performHapticFeedback(HapticFeedbackType.LongPress); onLongClick() }
                )
                .semantics { if (selected != null) this.selected = selected }
                .padding(14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box {
                Avatar(person.displayName, person.photoUrl, 52.dp)
                if (selected != null) SelectionCircle(selected, Modifier.align(Alignment.BottomEnd).offset(x = 4.dp, y = 4.dp))
            }
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        person.displayName, Modifier.weight(1f), fontWeight = FontWeight.Bold, fontSize = 16.sp,
                        maxLines = 1, overflow = TextOverflow.Ellipsis
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        chatListTime(c.last.timestamp), fontSize = 12.sp,
                        color = if (unread) Brand.Accent else Brand.Slate,
                        fontWeight = if (unread) FontWeight.Bold else FontWeight.Normal
                    )
                }
                Spacer(Modifier.height(4.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    StatusIcon(c.last.status)
                    Text(
                        c.last.text.replace('\n', ' '), Modifier.weight(1f), fontSize = 14.sp,
                        color = if (unread) Brand.Ink else Brand.Slate,
                        fontWeight = if (unread) FontWeight.SemiBold else FontWeight.Normal,
                        maxLines = 1, overflow = TextOverflow.Ellipsis
                    )
                    if (unread) CountBadge(c.unread, Modifier.padding(start = 8.dp))
                }
            }
        }
    }
}

/** Sending / sent / failed mark in front of a message you sent. Nothing for received messages. */
@Composable
private fun StatusIcon(status: MessageStatus) {
    val (icon, label, tint) = when (status) {
        MessageStatus.SENDING -> Triple(R.drawable.ic_pending, "Sending", Brand.Slate)
        MessageStatus.SENT -> Triple(R.drawable.ic_check, "Sent", Brand.Accent)
        MessageStatus.FAILED -> Triple(R.drawable.ic_close, "Not sent", Brand.DangerText)
        MessageStatus.RECEIVED -> return
    }
    Icon(painterResource(icon), contentDescription = label, tint = tint, modifier = Modifier.padding(end = 4.dp).size(16.dp))
}
