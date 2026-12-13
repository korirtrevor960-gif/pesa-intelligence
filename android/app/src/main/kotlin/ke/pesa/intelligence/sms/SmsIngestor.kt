package ke.pesa.intelligence.sms

import androidx.room.withTransaction
import ke.pesa.intelligence.core.analytics.Categorizer
import ke.pesa.intelligence.core.common.NairobiTime
import ke.pesa.intelligence.core.ledger.Ledger
import ke.pesa.intelligence.core.model.ParsedTransaction
import ke.pesa.intelligence.core.model.StoredTransaction
import ke.pesa.intelligence.core.parser.Dedup
import ke.pesa.intelligence.core.parser.DefaultMpesaParser
import ke.pesa.intelligence.core.parser.IncomingSms
import ke.pesa.intelligence.core.parser.MpesaParser
import ke.pesa.intelligence.core.parser.ParseResult
import ke.pesa.intelligence.core.webhook.Filters
import ke.pesa.intelligence.core.webhook.Idempotency
import ke.pesa.intelligence.core.webhook.PayloadBuilder
import ke.pesa.intelligence.core.webhook.UrlPolicy
import ke.pesa.intelligence.data.Settings
import ke.pesa.intelligence.data.db.AppDatabase
import ke.pesa.intelligence.data.db.OutboxEntity
import ke.pesa.intelligence.data.db.OutboxStatus
import ke.pesa.intelligence.data.db.SmsRecordEntity
import ke.pesa.intelligence.data.db.SmsStatus
import ke.pesa.intelligence.data.db.SnapshotEntity
import ke.pesa.intelligence.data.db.TransactionEntity
import ke.pesa.intelligence.data.db.toRule
import ke.pesa.intelligence.data.db.toStored
import ke.pesa.intelligence.forwarding.WebhookRepository
import java.time.Instant
import java.util.UUID

/**
 * SMS pipeline. Step 1 ([store]) saves the raw message immediately. Step 2 ([processPending])
 * parses, de-duplicates, categorises, saves the transaction and queues webhook deliveries,
 * all in one database transaction per message. Nothing is ever silently discarded except
 * messages that are provably not M-Pesa transactions.
 */
class SmsIngestor(
    private val db: AppDatabase,
    private val parser: MpesaParser,
    private val webhooks: WebhookRepository,
    private val settings: Settings,
) {
    /** Returns the new record id, or -1 if ignored (wrong sender) or already stored. */
    suspend fun store(sender: String, body: String, receivedAt: Instant): Long {
        if (!DefaultMpesaParser.isMpesaSender(sender)) return -1
        val sms = IncomingSms(sender, body, receivedAt)
        val record = SmsRecordEntity(
            receivedAt = receivedAt.toEpochMilli(), sender = sender.trim(), body = body,
            fingerprint = Dedup.messageFingerprint(sms), status = SmsStatus.RECEIVED,
        )
        return db.smsRecords().insert(record)
    }

    /** Processes every stored-but-unprocessed record. Returns the number of webhook deliveries queued. */
    suspend fun processPending(): Int {
        var queued = 0
        for (record in db.smsRecords().pending()) {
            queued += db.withTransaction { processOne(record) }
        }
        if (queued >= 0) saveSnapshot()
        return queued
    }

    private suspend fun processOne(record: SmsRecordEntity): Int {
        val sms = IncomingSms(record.sender, record.body, Instant.ofEpochMilli(record.receivedAt))
        val smsDao = db.smsRecords()
        when (val result = parser.parse(sms)) {
            ParseResult.NotMpesa -> {
                smsDao.delete(record.id) // not a transaction: do not keep it
                return 0
            }
            is ParseResult.Unrecognized -> {
                smsDao.setStatus(record.id, SmsStatus.UNPARSED, parser.version, result.reason, null)
                return 0
            }
            is ParseResult.Parsed -> {
                val entity = toEntity(record, result)
                val rowId = db.transactions().insert(entity)
                if (rowId == -1L) {
                    smsDao.setStatus(record.id, SmsStatus.DUPLICATE, parser.version, null, null)
                    return 0
                }
                smsDao.setStatus(record.id, SmsStatus.PARSED, parser.version, null, entity.id)
                return enqueueDeliveries(entity.copy(seq = rowId), record.body)
            }
        }
    }

    private suspend fun toEntity(record: SmsRecordEntity, r: ParseResult.Parsed): TransactionEntity {
        val tx: ParsedTransaction = r.transaction
        val now = System.currentTimeMillis()
        val key = Dedup.keyFor(tx)
        val estimated = tx.occurredAt == null
        val occurredAt = (tx.occurredAt ?: Instant.ofEpochMilli(record.receivedAt)).toEpochMilli()
        val base = TransactionEntity(
            id = UUID.randomUUID().toString(), source = "SMS", reference = tx.reference, type = tx.type.name,
            direction = tx.direction.name, amountCents = tx.amount.cents, feeCents = tx.fee?.cents, occurredAt = occurredAt,
            timeEstimated = estimated, counterpartyName = tx.counterpartyName, counterpartyPhone = tx.counterpartyPhone,
            merchantName = tx.merchantName, accountRef = tx.accountRef, reportedBalanceCents = tx.reportedBalance?.cents,
            fulizaOutstandingCents = tx.fulizaOutstanding?.cents, originalReference = tx.originalReference,
            categoryId = null, note = null, fingerprint = key.fingerprint, smsRecordId = record.id,
            confidence = r.confidence.name, ruleId = r.ruleId, createdAt = now, updatedAt = now,
        )
        val rules = db.categoryRules().all().map { it.toRule() }
        val category = Categorizer(rules).categorize(base.toStored())
        return base.copy(categoryId = category)
    }

    private suspend fun enqueueDeliveries(entity: TransactionEntity, rawBody: String): Int {
        val stored = entity.toStored()
        val now = Instant.now()
        var queued = 0
        for (config in webhooks.configs()) {
            if (!Filters.shouldForward(stored, config)) continue
            val urlOk = UrlPolicy.validate(config.url, config.allowInsecureLocalHttp) == UrlPolicy.Result.Ok
            val payload = try {
                PayloadBuilder.build(stored, config, settings.deviceId, UUID.randomUUID().toString(), now, rawBody)
            } catch (e: IllegalArgumentException) {
                null
            }
            val ok = urlOk && payload != null
            val row = OutboxEntity(
                id = UUID.randomUUID().toString(), webhookId = config.id, transactionId = entity.id,
                idempotencyKey = Idempotency.key(config.id, entity.id), payload = payload ?: "",
                status = if (ok) OutboxStatus.PENDING else OutboxStatus.DEAD, attempts = 0,
                nextAttemptAt = now.toEpochMilli(), lastHttpStatus = null,
                lastFailure = if (ok) null else "INVALID_CONFIG", createdAt = now.toEpochMilli(), updatedAt = now.toEpochMilli(),
            )
            if (db.outbox().insert(row) != -1L && ok) queued++
        }
        return queued
    }

    /** One balance snapshot per day, so the balance history survives even if old records are edited. */
    suspend fun saveSnapshot() {
        val txs = db.transactions().allIncludingDeleted().filter { !it.deleted }.map { it.toStored() }
        if (txs.isEmpty()) return
        val opening = db.accounts().get("mpesa")?.openingBalanceCents ?: 0L
        val snap = Ledger.balance(txs, ke.pesa.intelligence.core.common.Money(opening))
        val now = Instant.now()
        db.snapshots().upsert(
            SnapshotEntity(
                epochDay = NairobiTime.toLocal(now).toLocalDate().toEpochDay(), asOf = now.toEpochMilli(),
                confirmedCents = snap.confirmed?.cents, estimatedCents = snap.estimated.cents,
                basis = snap.basis.name, gapCount = snap.gaps.size,
            ),
        )
    }
}
