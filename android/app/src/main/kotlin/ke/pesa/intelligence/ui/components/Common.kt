package ke.pesa.intelligence.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.background
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import ke.pesa.intelligence.core.common.NairobiTime
import ke.pesa.intelligence.core.model.Categories
import java.time.Instant
import java.time.format.DateTimeFormatter
import java.util.Locale

val Positive = Color(0xFF34D399)
val Negative = Color(0xFFF87171)
val Warning = Color(0xFFFBBF24)

private val dayFmt = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.US)
private val dayTimeFmt = DateTimeFormatter.ofPattern("d MMM yyyy, h:mm a", Locale.US)

fun formatDay(at: Instant): String = NairobiTime.toLocal(at).format(dayFmt)
fun formatDayTime(at: Instant): String = NairobiTime.toLocal(at).format(dayTimeFmt)
fun formatDayTime(epochMs: Long): String = formatDayTime(Instant.ofEpochMilli(epochMs))

/** "MONEY_RECEIVED" -> "Money received" */
fun humanize(name: String): String = name.lowercase().replace('_', ' ').replaceFirstChar { it.uppercase() }

@Composable
fun SectionCard(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    Card(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.6f)),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) { content() }
    }
}

@Composable
fun SectionTitle(text: String) {
    Text(text, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
}

@Composable
fun Muted(text: String, modifier: Modifier = Modifier) {
    Text(text, modifier = modifier, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
fun LabelValue(label: String, value: String, valueColor: Color = Color.Unspecified) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
        Text(label, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium, color = valueColor)
    }
}

/** Honest empty state: says what is missing and why, never shows fake numbers. */
@Composable
fun EmptyState(title: String, message: String, modifier: Modifier = Modifier) {
    Column(modifier.fillMaxWidth().padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(title, style = MaterialTheme.typography.titleMedium)
        Text(message, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
fun Badge(text: String, color: Color) {
    Box(Modifier.background(color.copy(alpha = 0.18f), RoundedCornerShape(50)).padding(horizontal = 10.dp, vertical = 3.dp)) {
        Text(text, style = MaterialTheme.typography.labelSmall, color = color)
    }
}

val ScreenPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp)

fun categoryColor(categoryId: String?): Color {
    val i = Categories.ALL.indexOfFirst { it.id == categoryId }.coerceAtLeast(0)
    return CategoryPalette[i % CategoryPalette.size]
}

/** Round initial badge, tinted by category. */
@Composable
fun Avatar(text: String, color: Color, modifier: Modifier = Modifier) {
    Box(modifier.size(42.dp).background(color.copy(alpha = 0.18f), CircleShape), contentAlignment = Alignment.Center) {
        Text(text.trim().take(1).uppercase().ifEmpty { "?" }, color = color, fontWeight = FontWeight.SemiBold)
    }
}

/** Small tinted tile for a headline number (income, spending). */
@Composable
fun StatTile(label: String, value: String, color: Color, modifier: Modifier = Modifier) {
    Column(
        modifier.background(color.copy(alpha = 0.10f), RoundedCornerShape(18.dp)).padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(label, style = MaterialTheme.typography.labelMedium, color = color)
        Text(value, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, maxLines = 1)
    }
}
