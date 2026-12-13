package ke.pesa.intelligence.sms

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.provider.Telephony
import ke.pesa.intelligence.PesaApplication
import ke.pesa.intelligence.forwarding.Scheduler
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.time.Instant

/**
 * Receives incoming SMS (needs only RECEIVE_SMS; the app is not the default SMS app).
 * Only messages from the M-Pesa sender are kept: the raw message is saved straight away and
 * parsing/forwarding continue in WorkManager so Android's background limits are respected.
 */
class SmsReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Telephony.Sms.Intents.SMS_RECEIVED_ACTION) return
        val parts = Telephony.Sms.Intents.getMessagesFromIntent(intent) ?: return
        if (parts.isEmpty()) return

        // Multi-part messages arrive as several parts from the same sender: join them in order.
        val grouped = parts.groupBy { it.originatingAddress.orEmpty() }
        val app = context.applicationContext as PesaApplication
        val pending = goAsync()
        app.scope.launch(Dispatchers.IO) {
            try {
                var stored = false
                for ((sender, pieces) in grouped) {
                    val body = pieces.joinToString("") { it.messageBody.orEmpty() }
                    val at = Instant.ofEpochMilli(pieces.first().timestampMillis)
                    if (app.container.ingestor.store(sender, body, at) > 0) stored = true
                }
                if (stored) Scheduler.processNow(app)
            } finally {
                pending.finish()
            }
        }
    }
}
