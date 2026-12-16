package dev.apkcontainer.app.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

object Palette {
    val Bg = Color(0xFF0D1015)
    val Surface = Color(0xFF151A22)
    val SurfaceHigh = Color(0xFF1C2330)
    val Stroke = Color(0xFF242D3A)
    val Text = Color(0xFFE8EDF4)
    val Muted = Color(0xFF8D99A8)
    val Accent = Color(0xFF7EE7D6)
    val Blue = Color(0xFF6FA8FF)
    val Ok = Color(0xFF5BD68A)
    val Warn = Color(0xFFF2C14E)
    val Bad = Color(0xFFFF6B6B)
}

private val scheme = darkColorScheme(
    primary = Palette.Accent,
    onPrimary = Color(0xFF00201C),
    primaryContainer = Color(0xFF173A36),
    onPrimaryContainer = Palette.Accent,
    secondary = Palette.Blue,
    onSecondary = Color(0xFF001A3A),
    secondaryContainer = Color(0xFF1A2A44),
    onSecondaryContainer = Color(0xFFCFE0FF),
    background = Palette.Bg,
    onBackground = Palette.Text,
    surface = Palette.Bg,
    onSurface = Palette.Text,
    surfaceVariant = Palette.SurfaceHigh,
    onSurfaceVariant = Palette.Muted,
    surfaceContainer = Palette.Surface,
    surfaceContainerLow = Palette.Surface,
    surfaceContainerHigh = Palette.SurfaceHigh,
    surfaceContainerHighest = Color(0xFF242C3A),
    outline = Palette.Stroke,
    outlineVariant = Palette.Stroke,
    error = Palette.Bad,
)

val Mono = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 11.sp, lineHeight = 15.sp)

@Composable
fun ApkContainerTheme(content: @Composable () -> Unit) {
    val t = Typography()
    MaterialTheme(
        colorScheme = scheme,
        typography = t.copy(
            headlineSmall = t.headlineSmall.copy(fontWeight = FontWeight.SemiBold),
            titleLarge = t.titleLarge.copy(fontWeight = FontWeight.SemiBold),
            titleMedium = t.titleMedium.copy(fontWeight = FontWeight.SemiBold),
            labelSmall = t.labelSmall.copy(letterSpacing = 0.8.sp, fontWeight = FontWeight.SemiBold),
        ),
        shapes = Shapes(
            small = RoundedCornerShape(10.dp), medium = RoundedCornerShape(16.dp), large = RoundedCornerShape(22.dp),
        ),
        content = content,
    )
}
