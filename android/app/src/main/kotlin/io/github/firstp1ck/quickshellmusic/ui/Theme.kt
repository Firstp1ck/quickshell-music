package io.github.firstp1ck.quickshellmusic.ui

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.firstp1ck.quickshellmusic.R

/** The colors of `Player.qml`. */
internal object Palette {
    val surface = Color(0xFF11111B)
    val primary = Color(0xFF96D8FF)
    val ink = Color(0xFFCDD6F4)
    val muted = Color(0xFFA6ADC8)
    val warning = Color(0xFFF9E2AF)
    val hover = Color(0xFF122646)
    val selection = primary.copy(alpha = 0.12f)
    val line = primary.copy(alpha = 0.22f)
    val disabled = muted.copy(alpha = 0.5f)
}

internal val Corner = RoundedCornerShape(6.dp)

private val Mono = FontFamily(
    Font(R.font.jetbrains_mono_regular),
    Font(R.font.jetbrains_mono_medium, FontWeight.Medium),
    Font(R.font.jetbrains_mono_bold, FontWeight.Bold),
)

internal object Type {
    val body = TextStyle(fontFamily = Mono, fontSize = 14.sp, lineHeight = 20.sp, color = Palette.ink)
    val small = body.copy(fontSize = 12.sp, lineHeight = 17.sp, color = Palette.muted)
    val label = body.copy(fontSize = 13.sp, lineHeight = 18.sp, fontWeight = FontWeight.Bold)
    val title = body.copy(fontSize = 17.sp, lineHeight = 23.sp, fontWeight = FontWeight.Bold, color = Palette.primary)
}

/** Whether text is so large that a line has no room for a second thing next to a name. */
@Composable
internal fun isLargeText(): Boolean = LocalDensity.current.fontScale > 1.3f

/** Lets Material's own parts, such as menus and text selection, follow the player's look. */
@Composable
internal fun MusicTheme(content: @Composable () -> Unit) = MaterialTheme(
    colorScheme = darkColorScheme(
        primary = Palette.primary,
        onPrimary = Palette.surface,
        background = Palette.surface,
        onBackground = Palette.ink,
        surface = Palette.surface,
        onSurface = Palette.ink,
        onSurfaceVariant = Palette.muted,
        surfaceContainer = Palette.surface,
        outline = Palette.line,
    ),
    typography = Typography(bodyLarge = Type.body, labelLarge = Type.label),
    content = content,
)
