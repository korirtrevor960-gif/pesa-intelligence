package ke.pesa.intelligence.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

private val Ink = Color(0xFF0A0E0D)
private val Panel = Color(0xFF121817)
private val PanelHigh = Color(0xFF1A2220)
private val Line = Color(0xFF273330)
private val Emerald = Color(0xFF10B981)
private val EmeraldDeep = Color(0xFF047857)
private val OnEmerald = Color(0xFF03261C)
private val TextPrimary = Color(0xFFE8EEEC)
private val TextSecondary = Color(0xFF9FB0AA)

/** Gradient used for the hero balance card. */
val HeroBrush = Brush.linearGradient(listOf(Color(0xFF065F46), Color(0xFF0F766E), Color(0xFF134E4A)))

private val DarkColors = darkColorScheme(
    primary = Emerald, onPrimary = OnEmerald,
    primaryContainer = Color(0xFF0B3D2E), onPrimaryContainer = Color(0xFFB7F0DC),
    background = Ink, onBackground = TextPrimary,
    surface = Panel, onSurface = TextPrimary,
    surfaceVariant = PanelHigh, onSurfaceVariant = TextSecondary,
    outline = Line, outlineVariant = Line,
    error = Color(0xFFF87171),
)

private val LightColors = lightColorScheme(primary = EmeraldDeep, onPrimary = Color.White)

private val AppShapes = Shapes(
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(24.dp),
)

/** Dark-first: dark is the default regardless of system setting. */
@Composable
fun PesaTheme(darkTheme: Boolean = true, content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = if (darkTheme) DarkColors else LightColors, shapes = AppShapes, content = content)
}
