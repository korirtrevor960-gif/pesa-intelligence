package ke.pesa.intelligence

import android.app.Application
import android.content.Context
import ke.pesa.intelligence.core.parser.DefaultMpesaParser
import ke.pesa.intelligence.data.Settings
import ke.pesa.intelligence.data.db.AppDatabase
import ke.pesa.intelligence.forwarding.DeliveryService
import ke.pesa.intelligence.forwarding.OkHttpSender
import ke.pesa.intelligence.forwarding.Scheduler
import ke.pesa.intelligence.forwarding.WebhookRepository
import ke.pesa.intelligence.security.SecretBox
import ke.pesa.intelligence.backup.BackupService
import ke.pesa.intelligence.sync.SyncService
import ke.pesa.intelligence.sms.SmsHistoryImporter
import ke.pesa.intelligence.sms.SmsCatchUp
import ke.pesa.intelligence.sms.SmsIngestor
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

/** Manual dependency wiring (no DI framework, to keep builds light). */
class AppContainer(private val context: Context) {
    val db: AppDatabase by lazy { AppDatabase.build(context) }
    val secretBox = SecretBox()
    val settings = Settings(context, secretBox)
    val parser = DefaultMpesaParser()
    val webhooks by lazy { WebhookRepository(db, secretBox) }
    val ingestor by lazy { SmsIngestor(db, parser, webhooks, settings) }
    val historyImporter by lazy { SmsHistoryImporter(context, ingestor) }
    val catchUp by lazy { SmsCatchUp(context, historyImporter, ingestor, settings) }
    val backup by lazy { BackupService(db) }
    val sync by lazy { SyncService(db, settings, android.os.Build.MODEL ?: "Android phone") }
    val sender = OkHttpSender()
    val delivery by lazy {
        DeliveryService(db, webhooks, sender, { settings.deviceId }, { delay -> Scheduler.deliverAfter(context, delay) })
    }
}

class PesaApplication : Application() {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
        Scheduler.ensurePeriodic(this)
    }
}
