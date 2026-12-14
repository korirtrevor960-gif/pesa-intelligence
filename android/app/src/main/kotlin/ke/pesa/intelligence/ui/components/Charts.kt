package ke.pesa.intelligence.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

/** One group of bars (for example income and spending for a day). Values are cents. */
data class BarGroup(val label: String, val values: List<Long>)

/**
 * Grouped bar chart drawn with Canvas. Heights are proportional to real values; a chart
 * with no non-zero value shows a message instead of an empty frame.
 */
@Composable
fun GroupedBarChart(groups: List<BarGroup>, colors: List<Color>, modifier: Modifier = Modifier, labelEvery: Int = 1) {
    val max = groups.maxOfOrNull { g -> g.values.maxOrNull() ?: 0L } ?: 0L
    if (max <= 0L) {
        Muted("No activity in this period.", modifier)
        return
    }
    val axis = MaterialTheme.colorScheme.outline
    Column(modifier, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Canvas(Modifier.fillMaxWidth().height(140.dp)) {
            val groupWidth = size.width / groups.size
            val barArea = groupWidth * 0.7f
            val seriesCount = colors.size.coerceAtLeast(1)
            val barWidth = barArea / seriesCount
            drawLine(axis, Offset(0f, size.height), Offset(size.width, size.height), strokeWidth = 1f)
            groups.forEachIndexed { gi, g ->
                val left = gi * groupWidth + (groupWidth - barArea) / 2
                g.values.forEachIndexed { si, v ->
                    if (v > 0) {
                        val h = (v.toFloat() / max.toFloat()) * (size.height - 4f)
                        drawRoundRect(
                            color = colors[si.coerceAtMost(colors.lastIndex)],
                            topLeft = Offset(left + si * barWidth, size.height - h),
                            size = Size((barWidth - 2f).coerceAtLeast(1f), h),
                            cornerRadius = CornerRadius(3f, 3f),
                        )
                    }
                }
            }
        }
        Row(Modifier.fillMaxWidth()) {
            groups.forEachIndexed { i, g ->
                Text(
                    if (i % labelEvery == 0) g.label else "",
                    modifier = Modifier.weight(1f),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                )
            }
        }
    }
}

val CategoryPalette = listOf(
    Color(0xFF10B981), Color(0xFF60A5FA), Color(0xFFF59E0B), Color(0xFFA78BFA), Color(0xFFF472B6),
    Color(0xFF34D399), Color(0xFFFB7185), Color(0xFF38BDF8), Color(0xFFFACC15), Color(0xFF94A3B8),
)

/** Horizontal share bar plus a legend row per slice. [slices] are (label, cents, percent). */
@Composable
fun ShareBars(slices: List<Triple<String, String, Int>>, modifier: Modifier = Modifier) {
    if (slices.isEmpty()) {
        Muted("Nothing to show yet.", modifier)
        return
    }
    Column(modifier, verticalArrangement = Arrangement.spacedBy(10.dp)) {
        slices.forEachIndexed { i, (label, amount, percent) ->
            val color = CategoryPalette[i % CategoryPalette.size]
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(10.dp).background(color, CircleShape))
                    Text(label, Modifier.weight(1f).padding(start = 8.dp), style = MaterialTheme.typography.bodyMedium, maxLines = 1)
                    Text("$amount  ·  $percent%", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Box(Modifier.fillMaxWidth().height(6.dp).background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(3.dp))) {
                    Box(Modifier.fillMaxWidth(percent.coerceIn(1, 100) / 100f).height(6.dp).background(color, RoundedCornerShape(3.dp)))
                }
            }
        }
    }
}

/** Progress bar for budgets and goals. */
@Composable
fun ProgressBar(percent: Int, color: Color, modifier: Modifier = Modifier) {
    Box(modifier.fillMaxWidth().height(8.dp).background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(4.dp))) {
        Box(Modifier.fillMaxWidth(percent.coerceIn(0, 100) / 100f).height(8.dp).background(color, RoundedCornerShape(4.dp)))
    }
}
