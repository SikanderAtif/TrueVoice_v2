package com.truevoice.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.staticCompositionLocalOf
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

/** The colours that differ between light and dark mode. */
private class Palette(
    val mist: Color, val card: Color, val dialog: Color, val ice: Color, val ink: Color, val slate: Color,
    val accent: Color, val chipText: Color, val dangerText: Color, val successText: Color, val disabled: Color,
    val outline: Color, val outlineSoft: Color, val header: List<Color>, val night: List<Color>,
)

private val LightPalette = Palette(
    mist = Color(0xFFE9F2FC), card = Color.White, dialog = Color.White, ice = Color(0xFFD6E8FC),
    ink = Color(0xFF10254A), slate = Color(0xFF536785),
    accent = Brand.Blue, chipText = Brand.Deep, dangerText = Brand.Danger, successText = Brand.Success, disabled = Color(0xFFA9BEDA),
    outline = Color(0xFF8FA9CB), outlineSoft = Color(0xFFC5D7EC),
    header = listOf(Brand.Navy, Brand.Blue, Brand.Sky), night = listOf(Brand.Navy, Brand.Deep, Brand.Blue),
)

private val DarkPalette = Palette(
    mist = Color(0xFF0A1322), card = Color(0xFF15233B), dialog = Color(0xFF1A2B47), ice = Color(0xFF203A60),
    ink = Color(0xFFE6EEFA), slate = Color(0xFF9FB2CF),
    accent = Color(0xFF85C1FF), chipText = Color(0xFFBBDAFF), dangerText = Color(0xFFFF9196), successText = Color(0xFF62D6A0), disabled = Color(0xFF33496B),
    outline = Color(0xFF5E7699), outlineSoft = Color(0xFF2C4265),
    header = listOf(Color(0xFF06142E), Color(0xFF0D3577), Color(0xFF1B62B0)), night = listOf(Color(0xFF050C1A), Color(0xFF0A2350), Color(0xFF103F8C)),
)

private val LocalPalette = staticCompositionLocalOf { LightPalette }

/** Every colour in the app. All blues are steps of the logo blue ([Sky]); change them here to restyle everything. */
object Brand {
    // Same in light and dark mode. Blue, Danger and Success are fills that sit under white text.
    val Sky = Color(0xFF42A5F5)      // the logo's own blue; too light for white text, so used for glow and accents
    val Blue = Color(0xFF1668D6)     // own chat bubbles, badges, selected tab
    val Deep = Color(0xFF1250B5)
    val Navy = Color(0xFF0A2A66)
    val Danger = Color(0xFFD0353C)
    val Success = Color(0xFF11804F)

    // Follow the phone's light/dark setting. The ...Text colours are for text and icons on a card or the background.
    val Mist @Composable @ReadOnlyComposable get() = LocalPalette.current.mist      // screen background
    val Card @Composable @ReadOnlyComposable get() = LocalPalette.current.card      // cards, bars, received bubbles
    val Ice @Composable @ReadOnlyComposable get() = LocalPalette.current.ice        // tinted chips and icon backgrounds
    val Ink @Composable @ReadOnlyComposable get() = LocalPalette.current.ink        // main text
    val Slate @Composable @ReadOnlyComposable get() = LocalPalette.current.slate    // secondary text
    val Accent @Composable @ReadOnlyComposable get() = LocalPalette.current.accent  // blue text and icons
    val ChipText @Composable @ReadOnlyComposable get() = LocalPalette.current.chipText
    val DangerText @Composable @ReadOnlyComposable get() = LocalPalette.current.dangerText
    val SuccessText @Composable @ReadOnlyComposable get() = LocalPalette.current.successText
    val Disabled @Composable @ReadOnlyComposable get() = LocalPalette.current.disabled

    val header @Composable @ReadOnlyComposable get() = Brush.linearGradient(LocalPalette.current.header, Offset.Zero, Offset.Infinite)
    val night @Composable @ReadOnlyComposable get() = Brush.verticalGradient(LocalPalette.current.night)

    /** Avatar colours, picked by name so each person always keeps the same one. None match the
     *  header blue, and all are readable under white text. */
    private val avatars = listOf(Color(0xFF0B7C8C), Color(0xFF6A4FD0), Color(0xFFB83F78), Color(0xFFB4540F), Success)
    fun avatarColor(name: String): Color = avatars[name.lowercase().hashCode().mod(avatars.size)]
}

/** Follows the phone's light/dark setting, also when it changes while the app is open. */
@Composable
fun TrueVoiceTheme(dark: Boolean = isSystemInDarkTheme(), content: @Composable () -> Unit) {
    val p = if (dark) DarkPalette else LightPalette
    val base = if (dark) darkColorScheme() else lightColorScheme()
    val onAccent = if (dark) Color(0xFF06224A) else Color.White
    CompositionLocalProvider(LocalPalette provides p) {
        MaterialTheme(
            colorScheme = base.copy(
                primary = p.accent, onPrimary = onAccent,
                primaryContainer = p.ice, onPrimaryContainer = p.chipText,
                secondary = p.accent, onSecondary = onAccent,
                secondaryContainer = p.ice, onSecondaryContainer = p.chipText,
                background = p.mist, onBackground = p.ink,
                surface = p.card, onSurface = p.ink,
                surfaceVariant = p.ice, onSurfaceVariant = p.slate,
                surfaceContainerHigh = p.dialog,
                outline = p.outline, outlineVariant = p.outlineSoft,
                error = p.dangerText, onError = onAccent,
            ),
            content = content
        )
    }
}

/** Blue gradient banner with the logo's shield as a faint watermark. Draws behind the status bar.
 *  While a call is minimised, the call bar sits at its top. */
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
        Column(Modifier.fillMaxWidth().statusBarsPadding()) {
            LocalCallBar.current?.invoke()
            content()
        }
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

/** Rounded card used for every list row and form. */
@Composable
fun BrandCard(modifier: Modifier = Modifier, onClick: (() -> Unit)? = null, content: @Composable ColumnScope.() -> Unit) {
    val shape = RoundedCornerShape(20.dp)
    val colors = CardDefaults.cardColors(containerColor = Brand.Card, contentColor = Brand.Ink)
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
            Icon(painterResource(iconRes), contentDescription = null, tint = Brand.Accent, modifier = Modifier.size(38.dp))
        }
        Spacer(Modifier.height(18.dp))
        Text(title, fontWeight = FontWeight.Bold, fontSize = 17.sp, color = Brand.Ink, textAlign = TextAlign.Center)
        Spacer(Modifier.height(6.dp))
        Text(text, color = Brand.Slate, fontSize = 14.sp, textAlign = TextAlign.Center)
        if (action != null) { Spacer(Modifier.height(18.dp)); action() }
    }
}
