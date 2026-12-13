package ke.pesa.intelligence.sms

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Telephony
import androidx.core.content.ContextCompat
import ke.pesa.intelligence.core.parser.IncomingSms
import java.time.Instant

object SmsPermission {
    fun canReceive(context: Context): Boolean =
        ContextCompat.checkSelfPermission(context, Manifest.permission.RECEIVE_SMS) == PackageManager.PERMISSION_GRANTED

    fun canReadHistory(context: Context): Boolean =
        ContextCompat.checkSelfPermission(context, Manifest.permission.READ_SMS) == PackageManager.PERMISSION_GRANTED

    /** Android 13+ blocks SMS permissions for sideloaded apps until "Allow restricted settings" is chosen. */
    val mayNeedRestrictedSettingsStep: Boolean get() = Build.VERSION.SDK_INT >= 33
}

/** Optional one-off import of existing M-Pesa messages (needs READ_SMS, requested only when the user asks). */
class SmsHistoryImporter(private val context: Context, private val ingestor: SmsIngestor) {
    /** Returns how many new messages were stored. Duplicates are skipped by fingerprint. */
    suspend fun import(): Int {
        var added = 0
        context.contentResolver.query(
            Telephony.Sms.Inbox.CONTENT_URI,
            arrayOf(Telephony.Sms.ADDRESS, Telephony.Sms.BODY, Telephony.Sms.DATE),
            "${Telephony.Sms.ADDRESS} LIKE ?", arrayOf("MPESA"), "${Telephony.Sms.DATE} ASC",
        )?.use { c ->
            val a = c.getColumnIndexOrThrow(Telephony.Sms.ADDRESS)
            val b = c.getColumnIndexOrThrow(Telephony.Sms.BODY)
            val d = c.getColumnIndexOrThrow(Telephony.Sms.DATE)
            while (c.moveToNext()) {
                val id = ingestor.store(c.getString(a).orEmpty(), c.getString(b).orEmpty(), Instant.ofEpochMilli(c.getLong(d)))
                if (id > 0) added++
            }
        }
        return added
    }
}
