package ke.pesa.intelligence.ui.screens

import android.content.Intent
import android.net.Uri
import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import ke.pesa.intelligence.BuildConfig
import ke.pesa.intelligence.PesaApplication
import ke.pesa.intelligence.core.webhook.PayloadBuilder
import ke.pesa.intelligence.ui.components.LabelValue
import ke.pesa.intelligence.ui.components.Muted
import ke.pesa.intelligence.ui.components.ScreenPadding
import ke.pesa.intelligence.ui.components.SectionCard
import ke.pesa.intelligence.ui.components.SectionTitle
import ke.pesa.intelligence.ui.theme.HeroBrush

private const val REPO_URL = "https://github.com/korirtrevor960-gif/pesa-intelligence"

@Composable
fun AboutScreen() {
    val context = LocalContext.current
    val container = (context.applicationContext as PesaApplication).container

    LazyColumn(contentPadding = ScreenPadding, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item {
            Column(
                Modifier.fillMaxWidth().background(HeroBrush, RoundedCornerShape(28.dp)).padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Box(Modifier.size(64.dp).background(Color.White.copy(alpha = 0.18f), RoundedCornerShape(20.dp)), contentAlignment = Alignment.Center) {
                    Text("P", color = Color.White, fontSize = 30.sp, fontWeight = FontWeight.Bold)
                }
                Text("Pesa Intelligence", color = Color.White, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                Text("Your M-Pesa, understood.", color = Color.White.copy(alpha = 0.85f), style = MaterialTheme.typography.bodyMedium)
                Text("Version ${BuildConfig.VERSION_NAME} (build ${BuildConfig.VERSION_CODE})", color = Color.White.copy(alpha = 0.75f), style = MaterialTheme.typography.labelMedium, textAlign = TextAlign.Center)
            }
        }
        item {
            SectionCard {
                SectionTitle("Developer")
                Text("Trevor Korir", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                Muted("Designed and built in Nairobi, Kenya.")
                OutlinedButton(onClick = { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(REPO_URL))) }) { Text("View source on GitHub") }
            }
        }
        item {
            SectionCard {
                SectionTitle("What this app does")
                Text(
                    "Pesa Intelligence reads the M-Pesa confirmation messages on your phone and turns them into a clean ledger: what came in, what went out, what it cost, and where your money goes. " +
                        "It works fully offline. Everything stays on your phone unless you choose to connect your own webhook or server.",
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
        }
        item {
            SectionCard {
                SectionTitle("Features")
                listOf(
                    "Automatic recording of M-Pesa SMS, with duplicate protection",
                    "Balance with an honest confirmed or estimated label and gap warnings",
                    "Spending analytics, month comparison, top merchants and recipients",
                    "Budgets (weekly and monthly) and savings goals",
                    "Recurring payment detection that you confirm or dismiss",
                    "Cash entries, notes and learned categories",
                    "Webhooks to your own URL with retries, signing and a delivery log",
                    "CSV and PDF export, encrypted backup and restore",
                    "Optional sync with a server you host yourself",
                    "App lock using your phone's screen lock",
                ).forEach { Text("•  $it", style = MaterialTheme.typography.bodyMedium) }
            }
        }
        item {
            SectionCard {
                SectionTitle("Your privacy")
                listOf(
                    "No ads and no analytics or tracking tools",
                    "M-Pesa PINs are never read or stored",
                    "Only messages from the sender MPESA are used",
                    "Raw SMS text is never sent anywhere unless you switch that on for a webhook",
                    "Phone numbers are masked in webhooks unless you allow full numbers",
                    "Webhook secrets are encrypted with an Android Keystore key",
                    "You can delete all app data from Settings at any time",
                ).forEach { Text("•  $it", style = MaterialTheme.typography.bodyMedium) }
            }
        }
        item {
            SectionCard {
                SectionTitle("Permissions explained")
                LabelValue("Receive SMS", "Records new M-Pesa messages")
                LabelValue("Read SMS", "Only for the optional history import")
                LabelValue("Internet", "Only for webhooks and your own server")
                Muted("On Android 13 and newer, apps installed outside the Play Store must first be allowed under App info > three dots > Allow restricted settings before SMS access can be granted.")
            }
        }
        item {
            SectionCard {
                SectionTitle("Build information")
                LabelValue("Version", BuildConfig.VERSION_NAME)
                LabelValue("Build number", BuildConfig.VERSION_CODE.toString())
                LabelValue("Build type", BuildConfig.BUILD_TYPE)
                LabelValue("Package", context.packageName)
                LabelValue("SMS parser", container.parser.version)
                LabelValue("Webhook format", "schema ${PayloadBuilder.SCHEMA_VERSION}")
                LabelValue("Database version", "2")
                LabelValue("This device", "${Build.MANUFACTURER} ${Build.MODEL}, Android ${Build.VERSION.RELEASE}")
                Muted("Built with Kotlin, Jetpack Compose, Room, WorkManager and OkHttp. Server (optional): FastAPI and PostgreSQL.")
            }
        }
        item {
            SectionCard {
                SectionTitle("Important")
                Text(
                    "Pesa Intelligence is an independent project. It is not made by, affiliated with, or endorsed by Safaricom or M-Pesa. " +
                        "Figures come from the SMS messages on your phone and may be incomplete if messages were missed; always treat your official M-Pesa statement as the final record. " +
                        "This app does not give financial advice.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        item { Muted("© Trevor Korir", Modifier.padding(horizontal = 4.dp)) }
    }
}
