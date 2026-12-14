package ke.pesa.intelligence.data.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface SmsRecordDao {
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insert(record: SmsRecordEntity): Long

    @Query("SELECT * FROM sms_records WHERE status = 'RECEIVED' ORDER BY id")
    suspend fun pending(): List<SmsRecordEntity>

    @Query("UPDATE sms_records SET status = :status, parserVersion = :parserVersion, error = :error, transactionId = :transactionId WHERE id = :id")
    suspend fun setStatus(id: Long, status: String, parserVersion: String?, error: String?, transactionId: String?)

    @Query("DELETE FROM sms_records WHERE id = :id")
    suspend fun delete(id: Long)

    @Query("SELECT * FROM sms_records ORDER BY receivedAt DESC LIMIT :limit")
    fun observeRecent(limit: Int): Flow<List<SmsRecordEntity>>

    @Query("SELECT * FROM sms_records WHERE status = 'UNPARSED' ORDER BY receivedAt DESC")
    fun observeUnparsed(): Flow<List<SmsRecordEntity>>

    @Query("SELECT status, COUNT(*) AS count FROM sms_records GROUP BY status")
    fun observeCounts(): Flow<List<StatusCount>>

    @Query("SELECT * FROM sms_records")
    suspend fun all(): List<SmsRecordEntity>

    @Query("SELECT * FROM sms_records WHERE status = 'UNPARSED' OR status = 'PARSED'")
    suspend fun reparsable(): List<SmsRecordEntity>

    @Query("UPDATE sms_records SET status = 'RECEIVED' WHERE id = :id")
    suspend fun markForReprocess(id: Long)

    @Query("DELETE FROM sms_records")
    suspend fun deleteAll()
}

data class StatusCount(val status: String, val count: Int)

@Dao
interface TransactionDao {
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insert(tx: TransactionEntity): Long

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(tx: TransactionEntity): Long

    @Query("SELECT * FROM transactions WHERE deleted = 0 ORDER BY occurredAt DESC, seq DESC")
    fun observeAll(): Flow<List<TransactionEntity>>

    @Query("SELECT * FROM transactions")
    suspend fun allIncludingDeleted(): List<TransactionEntity>

    @Query("SELECT * FROM transactions WHERE id = :id")
    suspend fun byId(id: String): TransactionEntity?

    @Query("SELECT * FROM transactions WHERE reference = :ref LIMIT 1")
    suspend fun byReference(ref: String): TransactionEntity?

    @Query("SELECT * FROM transactions WHERE updatedAt > :since ORDER BY updatedAt LIMIT :limit")
    suspend fun changedSince(since: Long, limit: Int): List<TransactionEntity>

    @Query("SELECT * FROM transactions WHERE fingerprint = :fp LIMIT 1")
    suspend fun byFingerprint(fp: String): TransactionEntity?

    @Query("UPDATE transactions SET serverVersion = :version WHERE id = :id")
    suspend fun setServerVersion(id: String, version: Int)

    @Query("UPDATE transactions SET categoryId = :categoryId, note = :note, deleted = :deleted, serverVersion = :version, updatedAt = :updatedAt WHERE id = :id")
    suspend fun applyServer(id: String, categoryId: String?, note: String?, deleted: Boolean, version: Int, updatedAt: Long)

    @Query("UPDATE transactions SET categoryId = :categoryId, updatedAt = :now WHERE id = :id")
    suspend fun setCategory(id: String, categoryId: String?, now: Long)

    @Query("UPDATE transactions SET note = :note, updatedAt = :now WHERE id = :id")
    suspend fun setNote(id: String, note: String?, now: Long)

    @Query("UPDATE transactions SET deleted = 1, updatedAt = :now WHERE id = :id AND source = 'MANUAL'")
    suspend fun softDeleteManual(id: String, now: Long): Int

    @Query("SELECT COUNT(*) FROM transactions WHERE deleted = 0")
    fun observeCount(): Flow<Int>

    @Query("DELETE FROM transactions")
    suspend fun deleteAll()
}

@Dao
interface CategoryRuleDao {
    @Query("SELECT * FROM category_rules ORDER BY createdAt")
    fun observeAll(): Flow<List<CategoryRuleEntity>>

    @Query("SELECT * FROM category_rules ORDER BY createdAt")
    suspend fun all(): List<CategoryRuleEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(rule: CategoryRuleEntity)

    @Query("DELETE FROM category_rules WHERE id = :id")
    suspend fun delete(id: String)

    @Query("DELETE FROM category_rules")
    suspend fun deleteAll()
}

@Dao
interface BudgetDao {
    @Query("SELECT * FROM budgets WHERE archived = 0 ORDER BY createdAt")
    fun observeActive(): Flow<List<BudgetEntity>>

    @Query("SELECT * FROM budgets")
    suspend fun all(): List<BudgetEntity>

    @Query("UPDATE budgets SET serverVersion = :version WHERE id = :id")
    suspend fun setServerVersion(id: String, version: Int)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(budget: BudgetEntity)

    @Query("UPDATE budgets SET archived = 1, updatedAt = :now WHERE id = :id")
    suspend fun archive(id: String, now: Long)

    @Query("DELETE FROM budgets")
    suspend fun deleteAll()
}

@Dao
interface GoalDao {
    @Query("SELECT * FROM savings_goals WHERE archived = 0 ORDER BY createdAt")
    fun observeActive(): Flow<List<GoalEntity>>

    @Query("SELECT * FROM savings_goals")
    suspend fun all(): List<GoalEntity>

    @Query("UPDATE savings_goals SET serverVersion = :version WHERE id = :id")
    suspend fun setServerVersion(id: String, version: Int)

    @Query("DELETE FROM goal_contributions WHERE goalId = :goalId")
    suspend fun deleteContributionsFor(goalId: String)

    @Query("SELECT * FROM goal_contributions ORDER BY at")
    fun observeContributions(): Flow<List<ContributionEntity>>

    @Query("SELECT * FROM goal_contributions")
    suspend fun allContributions(): List<ContributionEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(goal: GoalEntity)

    @Insert
    suspend fun addContribution(c: ContributionEntity): Long

    @Query("UPDATE savings_goals SET archived = 1, updatedAt = :now WHERE id = :id")
    suspend fun archive(id: String, now: Long)

    @Query("DELETE FROM savings_goals")
    suspend fun deleteAllGoals()

    @Query("DELETE FROM goal_contributions")
    suspend fun deleteAllContributions()
}

@Dao
interface RecurringDao {
    @Query("SELECT * FROM recurring_confirmations")
    fun observeAll(): Flow<List<RecurringConfirmationEntity>>

    @Query("SELECT * FROM recurring_confirmations")
    suspend fun all(): List<RecurringConfirmationEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(c: RecurringConfirmationEntity)

    @Query("DELETE FROM recurring_confirmations")
    suspend fun deleteAll()
}

@Dao
interface AccountDao {
    @Query("SELECT * FROM accounts WHERE id = :id")
    fun observe(id: String): Flow<AccountEntity?>

    @Query("SELECT * FROM accounts WHERE id = :id")
    suspend fun get(id: String): AccountEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(a: AccountEntity)
}

@Dao
interface SnapshotDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(s: SnapshotEntity)

    @Query("SELECT * FROM financial_snapshots ORDER BY epochDay DESC LIMIT :limit")
    fun observeRecent(limit: Int): Flow<List<SnapshotEntity>>

    @Query("DELETE FROM financial_snapshots")
    suspend fun deleteAll()
}

@Dao
interface WebhookDao {
    @Query("SELECT * FROM webhooks ORDER BY createdAt")
    fun observeAll(): Flow<List<WebhookEntity>>

    @Query("SELECT * FROM webhooks ORDER BY createdAt")
    suspend fun all(): List<WebhookEntity>

    @Query("SELECT * FROM webhooks WHERE id = :id")
    suspend fun byId(id: String): WebhookEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(w: WebhookEntity)

    @Query("DELETE FROM webhooks WHERE id = :id")
    suspend fun delete(id: String)

    @Query("DELETE FROM webhooks")
    suspend fun deleteAll()
}

@Dao
interface OutboxDao {
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insert(item: OutboxEntity): Long

    @Query("SELECT * FROM webhook_outbox WHERE status = 'PENDING' AND nextAttemptAt <= :now AND webhookId IN (:enabledIds) ORDER BY nextAttemptAt LIMIT :limit")
    suspend fun due(now: Long, limit: Int, enabledIds: List<String>): List<OutboxEntity>

    /** Returns 1 if this caller won the item, 0 if another worker already took it. */
    @Query("UPDATE webhook_outbox SET status = 'SENDING', updatedAt = :now WHERE id = :id AND status = 'PENDING'")
    suspend fun claim(id: String, now: Long): Int

    @Query("UPDATE webhook_outbox SET status = 'PENDING', updatedAt = :now WHERE status = 'SENDING' AND updatedAt < :staleBefore")
    suspend fun releaseStale(staleBefore: Long, now: Long): Int

    @Query("UPDATE webhook_outbox SET status = :status, attempts = :attempts, nextAttemptAt = :next, lastHttpStatus = :http, lastFailure = :failure, updatedAt = :now WHERE id = :id")
    suspend fun update(id: String, status: String, attempts: Int, next: Long, http: Int?, failure: String?, now: Long)

    @Query("UPDATE webhook_outbox SET status = 'PENDING', attempts = 0, nextAttemptAt = :now, lastFailure = NULL, updatedAt = :now WHERE id = :id AND status IN ('DEAD', 'PENDING')")
    suspend fun retryNow(id: String, now: Long): Int

    @Query("UPDATE webhook_outbox SET status = 'PENDING', attempts = 0, nextAttemptAt = :now, lastFailure = NULL, updatedAt = :now WHERE webhookId = :webhookId AND status = 'DEAD'")
    suspend fun retryAllDead(webhookId: String, now: Long): Int

    @Query("SELECT MIN(nextAttemptAt) FROM webhook_outbox WHERE status = 'PENDING' AND webhookId IN (:enabledIds)")
    suspend fun nextPendingAt(enabledIds: List<String>): Long?

    @Query("SELECT * FROM webhook_outbox WHERE webhookId = :webhookId ORDER BY createdAt DESC LIMIT :limit")
    fun observeFor(webhookId: String, limit: Int): Flow<List<OutboxEntity>>

    @Query("SELECT status, COUNT(*) AS count FROM webhook_outbox GROUP BY status")
    fun observeCounts(): Flow<List<StatusCount>>

    @Query("DELETE FROM webhook_outbox WHERE webhookId = :webhookId")
    suspend fun deleteFor(webhookId: String)

    @Query("DELETE FROM webhook_outbox")
    suspend fun deleteAll()
}

@Dao
interface DeliveryLogDao {
    @Insert
    suspend fun insert(log: DeliveryLogEntity): Long

    @Query("SELECT * FROM webhook_delivery_log WHERE webhookId = :webhookId ORDER BY at DESC LIMIT :limit")
    fun observeFor(webhookId: String, limit: Int): Flow<List<DeliveryLogEntity>>

    @Query("SELECT MAX(at) FROM webhook_delivery_log WHERE webhookId = :webhookId AND failureClass = 'NONE'")
    fun observeLastSuccess(webhookId: String): Flow<Long?>

    @Query("SELECT MAX(at) FROM webhook_delivery_log WHERE webhookId = :webhookId AND failureClass != 'NONE'")
    fun observeLastFailure(webhookId: String): Flow<Long?>

    @Query("DELETE FROM webhook_delivery_log WHERE webhookId = :webhookId")
    suspend fun deleteFor(webhookId: String)

    @Query("DELETE FROM webhook_delivery_log")
    suspend fun deleteAll()
}

@Dao
interface SyncDao {
    @Query("SELECT * FROM sync_records WHERE id = 1")
    fun observe(): Flow<SyncRecordEntity?>

    @Query("SELECT * FROM sync_records WHERE id = 1")
    suspend fun get(): SyncRecordEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(r: SyncRecordEntity)
}
