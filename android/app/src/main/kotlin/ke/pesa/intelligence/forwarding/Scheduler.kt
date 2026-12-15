package ke.pesa.intelligence.forwarding

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import ke.pesa.intelligence.PesaApplication
import java.util.concurrent.TimeUnit

object Scheduler {
    private val needsNetwork = Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()

    /** Parse stored SMS and queue deliveries. Runs sequentially so records are never processed twice at once. */
    fun processNow(context: Context) {
        WorkManager.getInstance(context).enqueueUniqueWork(
            "sms-process", ExistingWorkPolicy.APPEND_OR_REPLACE, OneTimeWorkRequestBuilder<ProcessSmsWorker>().build(),
        )
    }

    /** Immediate nudge. Kept if a run is already queued. */
    fun deliverNow(context: Context) = deliverAfter(context, 0)

    fun deliverAfter(context: Context, delayMillis: Long) {
        val req = OneTimeWorkRequestBuilder<DeliveryWorker>().setConstraints(needsNetwork)
            .setInitialDelay(delayMillis, TimeUnit.MILLISECONDS).build()
        val wm = WorkManager.getInstance(context)
        if (delayMillis <= 0) wm.enqueueUniqueWork("webhook-delivery-now", ExistingWorkPolicy.KEEP, req)
        else wm.enqueueUniqueWork("webhook-delivery-later", ExistingWorkPolicy.REPLACE, req)
    }

    /** Safety net: even if a one-off job was lost, pending deliveries and unparsed records get picked up. */
    fun ensurePeriodic(context: Context) {
        val wm = WorkManager.getInstance(context)
        wm.enqueueUniquePeriodicWork(
            "webhook-delivery-periodic", ExistingPeriodicWorkPolicy.KEEP,
            PeriodicWorkRequestBuilder<DeliveryWorker>(6, TimeUnit.HOURS).setConstraints(needsNetwork).build(),
        )
        wm.enqueueUniquePeriodicWork(
            "sms-process-periodic", ExistingPeriodicWorkPolicy.KEEP,
            PeriodicWorkRequestBuilder<ProcessSmsWorker>(6, TimeUnit.HOURS).build(),
        )
        wm.enqueueUniquePeriodicWork(
            "sms-catchup-periodic", ExistingPeriodicWorkPolicy.KEEP,
            PeriodicWorkRequestBuilder<CatchUpWorker>(6, TimeUnit.HOURS).build(),
        )
    }
}

class ProcessSmsWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val container = (applicationContext as PesaApplication).container
        val queued = container.ingestor.processPending()
        if (queued > 0) Scheduler.deliverNow(applicationContext)
        return Result.success()
    }
}

class DeliveryWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        (applicationContext as PesaApplication).container.delivery.runDue()
        return Result.success()
    }
}

class SyncWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val c = (applicationContext as PesaApplication).container
        if (!c.settings.syncEnabled || !c.sync.signedIn) return Result.success()
        return try { c.sync.sync(); Result.success() } catch (e: ke.pesa.intelligence.sync.SyncException) { Result.retry() }
    }
}

object SyncScheduler {
    fun apply(context: Context, enabled: Boolean) {
        val wm = WorkManager.getInstance(context)
        if (!enabled) { wm.cancelUniqueWork("backend-sync"); return }
        val c = Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()
        wm.enqueueUniquePeriodicWork("backend-sync", ExistingPeriodicWorkPolicy.UPDATE, PeriodicWorkRequestBuilder<SyncWorker>(6, TimeUnit.HOURS).setConstraints(c).build())
    }
}

class CatchUpWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        (applicationContext as PesaApplication).container.catchUp.run()
        return Result.success()
    }
}
