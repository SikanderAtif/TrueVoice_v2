package com.truevoice.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.truevoice.app.R

/** Every colour in the app. All blues are steps of the logo blue ([Sky]); change them here to restyle everything. */
object Brand {
    val Sky = Color(0xFF42A5F5)      // the logo's own blue; too light for white text, so used for glow and accents
    val Blue = Color(0xFF1668D6)     // buttons, links, own chat bubbles
    val Deep = Color(0xFF1250B5)
    val Navy = Color(0xFF0A2A66)
    val Ice = Color(0xFFD6E8FC)      // tinted chips and icon backgrounds
    val Mist = Color(0xFFE9F2FC)     // screen background
    val Ink = Color(0xFF10254A)      // main text
    val Slate = Color(0xFF536785)    // secondary text
    val Danger = Color(0xFFD0353C)
    val Success = Color(0xFF11804F)

    val header = Brush.linearGradient(listOf(Navy, Blue, Sky), Offset.Zero, Offset.Infinite)
    val night = Brush.verticalGradient(listOf(Navy, Deep, Blue))

    /** Avatar colours, picked by name so each person always keeps the same one. None match the
     *  header blue, and all are readable under white text. */
    private val avatars = listOf(Color(0xFF0B7C8C), Color(0xFF6A4FD0), Color(0xFFB83F78), Color(0xFFB4540F), Success)
    fun avatarColor(name: String): Color = avatars[name.lowercase().hashCode().mod(avatars.size)]
}

@Composable
fun TrueVoiceTheme(content: @Composable () -> Unit) = MaterialTheme(
    colorScheme = lightColorScheme(
        primary = Brand.Blue, onPrimary = Color.White,
        primaryContainer = Brand.Ice, onPrimaryContainer = Brand.Navy,
        secondary = Brand.Deep, onSecondary = Color.White,
        secondaryContainer = Brand.Ice, onSecondaryContainer = Brand.Navy,
        background = Brand.Mist, onBackground = Brand.Ink,
        surface = Color.White, onSurface = Brand.Ink,
        surfaceVariant = Brand.Ice, onSurfaceVariant = Brand.Slate,
        surfaceContainerHigh = Color.White,
        outline = Color(0xFF8FA9CB), outlineVariant = Color(0xFFC5D7EC),
        error = Brand.Danger, onError = Color.White,
    ),
    content = content
)

/** Blue gradient banner with the logo's shield as a faint watermark. Draws behind the status bar. */
@Composable
fun BrandHeader(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Box(
        modifier.fillMaxWidth()
            .clip(RoundedCornerShape(bottomStart = 28.dp, bottomEnd = 28.dp))
            .background(Brand.header)
    ) {
        Box(Modifier.matchParentSize(), contentAlignment = Alignment.TopEnd) {
            Icon(
                painterResource(R.drawable.ic_shield), contentDescription = null, tint = Color.White.copy(alpha = 0.10f),
                modifier = Modifier.requiredSize(210.dp).offset(x = 48.dp, y = 8.dp)
            )
        }
        Column(Modifier.fillMaxWidth().statusBarsPadding(), content = content)
    }
}

/** Round profile photo, or the person's initial on their own colour. */
@Composable
fun Avatar(name: String, photo: Any?, size: Dp, modifier: Modifier = Modifier) {
    Box(modifier.size(size).clip(CircleShape).background(Brand.avatarColor(name)), contentAlignment = Alignment.Center) {
        Text(name.take(1).uppercase(), color = Color.White, fontWeight = FontWeight.Bold, fontSize = (size.value * 0.42f).sp)
        if (photo != null) {
            AsyncImage(model = photo, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
        }
    }
}

/** White rounded card used for every list row and form. */
@Composable
fun BrandCard(modifier: Modifier = Modifier, onClick: (() -> Unit)? = null, content: @Composable ColumnScope.() -> Unit) {
    val shape = RoundedCornerShape(20.dp)
    val colors = CardDefaults.cardColors(containerColor = Color.White, contentColor = Brand.Ink)
    if (onClick != null) Card(onClick, modifier.fillMaxWidth(), shape = shape, colors = colors, content = content)
    else Card(modifier.fillMaxWidth(), shape = shape, colors = colors, content = content)
}

/** Count pill for unread messages. */
@Composable
fun CountBadge(count: Int, modifier: Modifier = Modifier) {
    Box(
        modifier.defaultMinSize(minWidth = 22.dp, minHeight = 22.dp).background(Brand.Blue, CircleShape).padding(horizontal = 7.dp, vertical = 2.dp),
        contentAlignment = Alignment.Center
    ) { Text(countLabel(count), color = Color.White, fontSize = 12.sp, lineHeight = 16.sp, fontWeight = FontWeight.Bold) }
}

fun countLabel(count: Int) = if (count > 99) "99+" else count.toString()

@Composable
fun SectionTitle(text: String, modifier: Modifier = Modifier) =
    Text(text, modifier.fillMaxWidth(), fontWeight = FontWeight.Bold, color = Brand.Ink, fontSize = 18.sp)

/** Friendly placeholder for an empty list, with an optional next step. */
@Composable
fun EmptyState(iconRes: Int, title: String, text: String, action: (@Composable () -> Unit)? = null) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 48.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.size(84.dp).background(Brand.Ice, CircleShape), contentAlignment = Alignment.Center) {
            Icon(painterResource(iconRes), contentDescription = null, tint = Brand.Blue, modifier = Modifier.size(38.dp))
        }
        Spacer(Modifier.height(18.dp))
        Text(title, fontWeight = FontWeight.Bold, fontSize = 17.sp, color = Brand.Ink, textAlign = TextAlign.Center)
        Spacer(Modifier.height(6.dp))
        Text(text, color = Brand.Slate, fontSize = 14.sp, textAlign = TextAlign.Center)
        if (action != null) { Spacer(Modifier.height(18.dp)); action() }
    }
}
