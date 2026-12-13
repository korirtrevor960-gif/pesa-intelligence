package ke.pesa.intelligence.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

private val Charcoal900 = Color(0xFF0F1214)
private val Charcoal800 = Color(0xFF171B1E)
private val Charcoal700 = Color(0xFF21272B)
private val Charcoal600 = Color(0xFF2E363B)
private val Emerald = Color(0xFF10B981)
private val EmeraldDeep = Color(0xFF047857)
private val OnEmerald = Color(0xFF04291F)
private val TextPrimary = Color(0xFFE6EBEE)
private val TextSecondary = Color(0xFFA3AEB5)

private val DarkColors = darkColorScheme(
    primary = Emerald,
    onPrimary = OnEmerald,
    primaryContainer = Color(0xFF0B3D2E),
    onPrimaryContainer = Color(0xFFB7F0DC),
    background = Charcoal900,
    onBackground = TextPrimary,
    surface = Charcoal800,
    onSurface = TextPrimary,
    surfaceVariant = Charcoal700,
    onSurfaceVariant = TextSecondary,
    outline = Charcoal600,
)

private val LightColors = lightColorScheme(
    primary = EmeraldDeep,
    onPrimary = Color.White,
)

/** Dark-first: dark is the default regardless of system setting. */
@Composable
fun PesaTheme(darkTheme: Boolean = true, content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = if (darkTheme) DarkColors else LightColors,
        content = content,
    )
}
