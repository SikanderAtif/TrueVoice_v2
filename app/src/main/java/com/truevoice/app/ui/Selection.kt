package com.truevoice.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.truevoice.app.R

/** Adds the item if it is missing, removes it if present. */
internal fun Set<String>.toggle(id: String): Set<String> = if (id in this) this - id else this + id

/** Empty circle, or a filled one with a tick when selected. */
@Composable
internal fun SelectionCircle(selected: Boolean, modifier: Modifier = Modifier) {
    Box(
        modifier.size(24.dp)
            .background(if (selected) Brand.Blue else Brand.Card, CircleShape)
            .border(2.dp, if (selected) Color.White else Brand.Slate, CircleShape),
        contentAlignment = Alignment.Center
    ) {
        if (selected) Icon(painterResource(R.drawable.ic_check), contentDescription = null, tint = Color.White, modifier = Modifier.size(16.dp))
    }
}

/** Header row while selecting: close, how many are picked, and a red trash button once something is. */
@Composable
internal fun SelectionHeader(count: Int, fontSize: TextUnit, onClose: () -> Unit, onDelete: () -> Unit, modifier: Modifier = Modifier) {
    Row(modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = onClose) { Icon(painterResource(R.drawable.ic_close), "Cancel selection", tint = Color.White) }
        Spacer(Modifier.width(4.dp))
        Text(
            if (count == 0) "None selected" else "$count selected", Modifier.weight(1f),
            fontSize = fontSize, fontWeight = FontWeight.Bold, color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis
        )
        // White disc behind it: plain red is hard to see on the blue header.
        if (count > 0) IconButton(onClick = onDelete, colors = IconButtonDefaults.iconButtonColors(containerColor = Color.White)) {
            Icon(painterResource(R.drawable.ic_delete), "Delete selected", tint = Brand.Danger)
        }
    }
}

@Composable
internal fun DeleteDialog(title: String, text: String, onConfirm: () -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = { Icon(painterResource(R.drawable.ic_delete), contentDescription = null, tint = Brand.DangerText) },
        title = { Text(title, fontSize = 20.sp, fontWeight = FontWeight.Bold) },
        text = { Text(text) },
        confirmButton = {
            Button(onClick = onConfirm, colors = ButtonDefaults.buttonColors(containerColor = Brand.Danger, contentColor = Color.White)) { Text("Delete") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}
