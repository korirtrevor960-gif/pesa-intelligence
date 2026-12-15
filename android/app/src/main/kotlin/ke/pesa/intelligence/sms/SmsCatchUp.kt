package ke.pesa.intelligence.sms

import android.content.Context
import ke.pesa.intelligence.data.Settings
import ke.pesa.intelligence.forwarding.Scheduler
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Automatic check-up: re-reads the M-Pesa messages in the phone's inbox and stores any the
 * live receiver missed (phone off, app killed, no signal). Safe to run any number of times:
 * messages already stored are skipped by fingerprint, so nothing is ever counted twice.
 */
class SmsCatchUp(
    private val context: Context,
    private val importer: SmsHistoryImporter,
    private val ingestor: SmsIngestor,
    private val settings: Settings,
) {
    private val lock = Mutex()

    /** Returns how many missed messages were found, or null if it could not run (no permission). */
    suspend fun run(): Int? {
        if (!SmsPermission.canReadHistory(context)) return null
        return lock.withLock {
            try {
                val added = importer.import()
                val queued = ingestor.processPending()
                settings.lastCatchUpAt = System.currentTimeMillis()
                settings.lastCatchUpAdded = added
                if (queued > 0) Scheduler.deliverNow(context)
                added
            } catch (e: SecurityException) {
                null
            }
        }
    }
}
