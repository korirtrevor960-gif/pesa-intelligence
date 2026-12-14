package ke.pesa.intelligence.data.db

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

object SmsStatus {
    const val RECEIVED = "RECEIVED"
    const val PARSED = "PARSED"
    const val UNPARSED = "UNPARSED"
    const val DUPLICATE = "DUPLICATE"
}

object OutboxStatus {
    const val PENDING = "PENDING"
    const val SENDING = "SENDING"
    const val DELIVERED = "DELIVERED"
    const val DEAD = "DEAD"
}

/** The raw M-Pesa message, stored before anything else happens to it. */
@Entity(tableName = "sms_records", indices = [Index("fingerprint", unique = true), Index("status")])
data class SmsRecordEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val receivedAt: Long,
    val sender: String,
    val body: String,
    val fingerprint: String,
    val status: String,
    val parserVersion: String? = null,
    val error: String? = null,
    val transactionId: String? = null,
)

@Entity(
    tableName = "transactions",
    indices = [Index("id", unique = true), Index("reference", unique = true), Index("fingerprint", unique = true), Index("occurredAt")],
)
data class TransactionEntity(
    @PrimaryKey(autoGenerate = true) val seq: Long = 0,
    val id: String,
    val source: String,
    val reference: String?,
    val type: String,
    val direction: String,
    val amountCents: Long,
    val feeCents: Long?,
    val occurredAt: Long,
    val timeEstimated: Boolean,
    val counterpartyName: String?,
    val counterpartyPhone: String?,
    val merchantName: String?,
    val accountRef: String?,
    val reportedBalanceCents: Long?,
    val fulizaOutstandingCents: Long?,
    val originalReference: String?,
    val categoryId: String?,
    val note: String?,
    val fingerprint: String,
    val smsRecordId: Long?,
    val confidence: String?,
    val ruleId: String?,
    val deleted: Boolean = false,
    val createdAt: Long,
    val updatedAt: Long,
    /** Version the backend last confirmed for this row; 0 when never synced. */
    @ColumnInfo(defaultValue = "0") val serverVersion: Int = 0,
)

@Entity(tableName = "category_rules")
data class CategoryRuleEntity(
    @PrimaryKey val id: String,
    val field: String,
    val pattern: String,
    val categoryId: String,
    val userApproved: Boolean,
    val createdAt: Long,
)

@Entity(tableName = "budgets")
data class BudgetEntity(
    @PrimaryKey val id: String,
    val categoryId: String?,
    val period: String,
    val limitCents: Long,
    val archived: Boolean = false,
    val createdAt: Long,
    val updatedAt: Long,
    @ColumnInfo(defaultValue = "0") val serverVersion: Int = 0,
)

@Entity(tableName = "savings_goals")
data class GoalEntity(
    @PrimaryKey val id: String,
    val name: String,
    val targetCents: Long,
    val startEpochDay: Long,
    val targetEpochDay: Long?,
    val archived: Boolean = false,
    val createdAt: Long,
    val updatedAt: Long,
    @ColumnInfo(defaultValue = "0") val serverVersion: Int = 0,
)

@Entity(tableName = "goal_contributions", indices = [Index("goalId")])
data class ContributionEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val goalId: String,
    val amountCents: Long,
    val at: Long,
    val note: String?,
)

/** User decision on a detected recurring payment. */
@Entity(tableName = "recurring_confirmations")
data class RecurringConfirmationEntity(
    @PrimaryKey val key: String,
    val confirmed: Boolean,
    val label: String,
)

@Entity(tableName = "accounts")
data class AccountEntity(
    @PrimaryKey val id: String,
    val name: String,
    val type: String,
    val openingBalanceCents: Long,
)

/** One balance snapshot per Nairobi calendar day (latest wins). */
@Entity(tableName = "financial_snapshots")
data class SnapshotEntity(
    @PrimaryKey val epochDay: Long,
    val asOf: Long,
    val confirmedCents: Long?,
    val estimatedCents: Long,
    val basis: String,
    val gapCount: Int,
)

@Entity(tableName = "webhooks")
data class WebhookEntity(
    @PrimaryKey val id: String,
    val name: String,
    val url: String,
    val enabled: Boolean,
    val authType: String,
    val authHeaderName: String?,
    val typesCsv: String,
    val categoriesCsv: String,
    val payloadFormat: String,
    val template: String?,
    val includeRaw: Boolean,
    val fullPhones: Boolean,
    val allowInsecureLocal: Boolean,
    val maxAttempts: Int,
    /** AES-GCM (Android Keystore) encrypted JSON: token, signing secret, custom headers. */
    val secretsEncrypted: String?,
    val createdAt: Long,
)

@Entity(
    tableName = "webhook_outbox",
    indices = [Index("idempotencyKey", unique = true), Index(value = ["webhookId", "transactionId"], unique = true), Index("status", "nextAttemptAt")],
)
data class OutboxEntity(
    @PrimaryKey val id: String,
    val webhookId: String,
    val transactionId: String,
    val idempotencyKey: String,
    val payload: String,
    val status: String,
    val attempts: Int,
    val nextAttemptAt: Long,
    val lastHttpStatus: Int?,
    val lastFailure: String?,
    val createdAt: Long,
    val updatedAt: Long,
)

/** Delivery history. Never contains secrets, headers or payloads. */
@Entity(tableName = "webhook_delivery_log", indices = [Index("webhookId", "at")])
data class DeliveryLogEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val outboxId: String,
    val webhookId: String,
    val at: Long,
    val attempt: Int,
    val httpStatus: Int?,
    val failureClass: String,
    val durationMs: Long,
    val note: String?,
)

@Entity(tableName = "sync_records")
data class SyncRecordEntity(
    @PrimaryKey val id: Long = 1,
    val lastPushAt: Long?,
    val lastPullAt: Long?,
    val pullCursor: String?,
    val lastError: String?,
    val pendingConflicts: Int,
)
