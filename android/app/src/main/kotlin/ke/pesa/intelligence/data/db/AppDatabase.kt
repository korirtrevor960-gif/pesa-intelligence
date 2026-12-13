package ke.pesa.intelligence.data.db

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration

@Database(
    entities = [
        SmsRecordEntity::class, TransactionEntity::class, CategoryRuleEntity::class, BudgetEntity::class,
        GoalEntity::class, ContributionEntity::class, RecurringConfirmationEntity::class, AccountEntity::class,
        SnapshotEntity::class, WebhookEntity::class, OutboxEntity::class, DeliveryLogEntity::class, SyncRecordEntity::class,
    ],
    version = 1,
    exportSchema = true,
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun smsRecords(): SmsRecordDao
    abstract fun transactions(): TransactionDao
    abstract fun categoryRules(): CategoryRuleDao
    abstract fun budgets(): BudgetDao
    abstract fun goals(): GoalDao
    abstract fun recurring(): RecurringDao
    abstract fun accounts(): AccountDao
    abstract fun snapshots(): SnapshotDao
    abstract fun webhooks(): WebhookDao
    abstract fun outbox(): OutboxDao
    abstract fun deliveryLog(): DeliveryLogDao
    abstract fun sync(): SyncDao

    companion object {
        /**
         * Add one Migration per schema bump and NEVER use destructive fallback: user financial
         * data must survive app updates.
         */
        val MIGRATIONS: Array<Migration> = emptyArray()

        fun build(context: Context): AppDatabase =
            Room.databaseBuilder(context, AppDatabase::class.java, "pesa.db")
                .addMigrations(*MIGRATIONS)
                .build()
    }
}
