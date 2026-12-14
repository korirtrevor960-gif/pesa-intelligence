package ke.pesa.intelligence.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import ke.pesa.intelligence.AppContainer
import ke.pesa.intelligence.core.analytics.Analytics
import ke.pesa.intelligence.core.analytics.Breakdown
import ke.pesa.intelligence.core.analytics.Budget
import ke.pesa.intelligence.core.analytics.BudgetPeriod
import ke.pesa.intelligence.core.analytics.BudgetProgress
import ke.pesa.intelligence.core.analytics.Budgets
import ke.pesa.intelligence.core.analytics.BucketSummary
import ke.pesa.intelligence.core.analytics.Categorizer
import ke.pesa.intelligence.core.analytics.CategoryChange
import ke.pesa.intelligence.core.analytics.CategoryShare
import ke.pesa.intelligence.core.analytics.Contribution
import ke.pesa.intelligence.core.analytics.GoalProgress
import ke.pesa.intelligence.core.analytics.Goals
import ke.pesa.intelligence.core.analytics.Insight
import ke.pesa.intelligence.core.analytics.Insights
import ke.pesa.intelligence.core.analytics.Period
import ke.pesa.intelligence.core.analytics.RankedParty
import ke.pesa.intelligence.core.analytics.Recurring
import ke.pesa.intelligence.core.analytics.RecurringCandidate
import ke.pesa.intelligence.core.analytics.SavingsGoal
import ke.pesa.intelligence.core.analytics.Totals
import ke.pesa.intelligence.core.common.Money
import ke.pesa.intelligence.core.common.NairobiTime
import ke.pesa.intelligence.core.ledger.BalanceSnapshot
import ke.pesa.intelligence.core.ledger.Ledger
import ke.pesa.intelligence.core.ledger.ReversalLinker
import ke.pesa.intelligence.core.model.Direction
import ke.pesa.intelligence.core.model.StoredTransaction
import ke.pesa.intelligence.core.model.TxType
import ke.pesa.intelligence.core.webhook.WebhookConfig
import ke.pesa.intelligence.data.db.AccountEntity
import ke.pesa.intelligence.data.db.BudgetEntity
import ke.pesa.intelligence.data.db.ContributionEntity
import ke.pesa.intelligence.data.db.GoalEntity
import ke.pesa.intelligence.data.db.RecurringConfirmationEntity
import ke.pesa.intelligence.data.db.SmsRecordEntity
import ke.pesa.intelligence.data.db.StatusCount
import ke.pesa.intelligence.data.db.TransactionEntity
import ke.pesa.intelligence.data.db.WebhookEntity
import ke.pesa.intelligence.data.db.toEntity
import ke.pesa.intelligence.data.db.toRule
import ke.pesa.intelligence.data.db.toStored
import ke.pesa.intelligence.forwarding.EndpointTestResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.util.UUID

/** Everything the screens show, computed off the main thread whenever the data changes. */
data class Derived(
    val today: LocalDate = LocalDate.now(NairobiTime.ZONE),
    val balance: BalanceSnapshot? = null,
    val fulizaOutstanding: Money? = null,
    val month: Totals = Totals.EMPTY,
    val previousMonth: Totals = Totals.EMPTY,
    val monthCategories: List<CategoryShare> = emptyList(),
    val last14Days: List<BucketSummary> = emptyList(),
    val last6Months: List<BucketSummary> = emptyList(),
    val insights: List<Insight> = emptyList(),
    val topMerchants: List<RankedParty> = emptyList(),
    val topRecipients: List<RankedParty> = emptyList(),
    val mostFrequent: List<RankedParty> = emptyList(),
    val categoryChanges: List<CategoryChange> = emptyList(),
    val recurring: List<RecurringCandidate> = emptyList(),
    val budgetProgress: List<BudgetProgress> = emptyList(),
    val budgetHistory: Map<String, List<BudgetProgress>> = emptyMap(),
    val goals: List<Pair<SavingsGoal, GoalProgress>> = emptyList(),
    val neutralised: Set<String> = emptySet(),
    val ready: Boolean = false,
)

data class WebhookRow(val entity: WebhookEntity, val config: WebhookConfig)

class AppViewModel(private val c: AppContainer) : ViewModel() {
    private val db = c.db
    private fun <T> Flow<T>.share(initial: T): StateFlow<T> = stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), initial)

    val entities: StateFlow<List<TransactionEntity>> = db.transactions().observeAll().share(emptyList())
    val transactions: StateFlow<List<StoredTransaction>> =
        db.transactions().observeAll().map { list -> list.map { it.toStored() } }.flowOn(Dispatchers.Default).share(emptyList())

    private val budgetEntities = db.budgets().observeActive()
    private val goalEntities = db.goals().observeActive()
    private val contributions = db.goals().observeContributions()
    val rules = db.categoryRules().observeAll().share(emptyList())
    val confirmations = db.recurring().observeAll().share(emptyList())
    val account: StateFlow<AccountEntity?> = db.accounts().observe(ACCOUNT_ID).share(null)
    val smsCounts: StateFlow<List<StatusCount>> = db.smsRecords().observeCounts().share(emptyList())
    val unparsed: StateFlow<List<SmsRecordEntity>> = db.smsRecords().observeUnparsed().share(emptyList())
    val outboxCounts: StateFlow<List<StatusCount>> = db.outbox().observeCounts().share(emptyList())
    val webhooks: StateFlow<List<WebhookRow>> = c.webhooks.observeAll()
        .map { list -> list.map { WebhookRow(it, c.webhooks.toConfig(it)) } }.flowOn(Dispatchers.Default).share(emptyList())

    val budgetList: StateFlow<List<BudgetEntity>> = budgetEntities.share(emptyList())

    val derived: StateFlow<Derived> = combine(
        transactions, budgetEntities, goalEntities, contributions, account,
    ) { txs, budgets, goals, contribs, acct ->
        compute(txs, budgets, goals, contribs, acct)
    }.combine(confirmations) { d, confirms ->
        val dismissed = confirms.filter { !it.confirmed }.map { it.key }.toSet()
        d.copy(recurring = d.recurring.filter { it.key !in dismissed })
    }.flowOn(Dispatchers.Default).share(Derived())

    private fun compute(
        txs: List<StoredTransaction>,
        budgets: List<BudgetEntity>,
        goals: List<GoalEntity>,
        contribs: List<ContributionEntity>,
        acct: AccountEntity?,
    ): Derived {
        val today = LocalDate.now(NairobiTime.ZONE)
        val ym = YearMonth.from(today)
        val prev = ym.minusMonths(1)
        val opening = Money(acct?.openingBalanceCents ?: 0)
        val budgetModels = budgets.map { Budget(it.id, it.categoryId, BudgetPeriod.valueOf(it.period), Money(it.limitCents)) }
        val goalModels = goals.map { g ->
            SavingsGoal(
                id = g.id, name = g.name, target = Money(g.targetCents),
                startDate = LocalDate.ofEpochDay(g.startEpochDay),
                targetDate = g.targetEpochDay?.let { LocalDate.ofEpochDay(it) },
                contributions = contribs.filter { it.goalId == g.id }.map { Contribution(Money(it.amountCents), Instant.ofEpochMilli(it.at), it.note) },
            )
        }
        val smsOnly = txs
        val buckets14 = Analytics.buckets(txs, Period.DAY).filter { it.start > today.minusDays(14) && !it.start.isAfter(today) }
        val byDay = buckets14.associateBy { it.start }
        val last14 = (13 downTo 0).map { n ->
            val d = today.minusDays(n.toLong())
            byDay[d] ?: BucketSummary(d, Totals.EMPTY)
        }
        val byMonth = Analytics.buckets(txs, Period.MONTH).associateBy { it.start }
        val last6 = (5 downTo 0).map { n ->
            val d = ym.minusMonths(n.toLong()).atDay(1)
            byMonth[d] ?: BucketSummary(d, Totals.EMPTY)
        }
        return Derived(
            today = today,
            balance = if (smsOnly.isEmpty() && acct == null) null else Ledger.balance(txs, opening),
            fulizaOutstanding = Ledger.fulizaOutstanding(txs),
            month = Analytics.month(txs, ym),
            previousMonth = Analytics.month(txs, prev),
            monthCategories = Breakdown.byCategory(txs, ym.atDay(1), ym.atEndOfMonth()),
            last14Days = last14,
            last6Months = last6,
            insights = Insights.generate(txs, budgetModels, today),
            topMerchants = Breakdown.topMerchants(txs, 5, ym.atDay(1), ym.atEndOfMonth()),
            topRecipients = Breakdown.topRecipients(txs, 5, ym.atDay(1), ym.atEndOfMonth()),
            mostFrequent = Breakdown.mostFrequent(txs, 5),
            categoryChanges = Breakdown.compareMonths(txs, ym, prev),
            recurring = Recurring.detect(txs),
            budgetProgress = budgetModels.map { Budgets.progress(it, txs, today) },
            budgetHistory = budgetModels.associate { it.id to Budgets.history(it, txs, today) },
            goals = goalModels.map { it to Goals.progress(it, today) },
            neutralised = ReversalLinker.neutralisedIds(txs),
            ready = true,
        )
    }

    // ---------------- transactions ----------------
    suspend fun smsFor(id: Long?): SmsRecordEntity? =
        if (id == null) null else withContext(Dispatchers.IO) { db.smsRecords().all().firstOrNull { it.id == id } }

    fun setCategory(tx: StoredTransaction, categoryId: String?, remember: Boolean) = viewModelScope.launch {
        val now = System.currentTimeMillis()
        db.transactions().setCategory(tx.id, categoryId, now)
        if (remember && categoryId != null) {
            Categorizer.learn(tx, categoryId, UUID.randomUUID().toString())?.let { rule ->
                val dup = db.categoryRules().all().any { it.field == rule.field.name && it.pattern.equals(rule.pattern, true) }
                if (!dup) db.categoryRules().upsert(rule.toEntity(now))
            }
        }
    }

    fun setNote(id: String, note: String) = viewModelScope.launch {
        db.transactions().setNote(id, note.trim().ifEmpty { null }, System.currentTimeMillis())
    }

    fun deleteRule(id: String) = viewModelScope.launch { db.categoryRules().delete(id) }

    /** A manual cash entry. Never invents a balance: it has no reported balance. */
    fun addManual(direction: Direction, amount: Money, categoryId: String?, note: String, occurredAt: Instant) = viewModelScope.launch {
        val now = System.currentTimeMillis()
        val id = "manual-" + UUID.randomUUID().toString()
        db.transactions().insert(
            TransactionEntity(
                id = id, source = "MANUAL", reference = null, type = TxType.OTHER.name, direction = direction.name,
                amountCents = amount.cents, feeCents = null, occurredAt = occurredAt.toEpochMilli(), timeEstimated = false,
                counterpartyName = null, counterpartyPhone = null, merchantName = null, accountRef = null,
                reportedBalanceCents = null, fulizaOutstandingCents = null, originalReference = null,
                categoryId = categoryId, note = note.trim().ifEmpty { null }, fingerprint = "manual:$id",
                smsRecordId = null, confidence = null, ruleId = null, createdAt = now, updatedAt = now,
            ),
        )
    }

    fun deleteManual(id: String) = viewModelScope.launch { db.transactions().softDeleteManual(id, System.currentTimeMillis()) }

    // ---------------- budgets and goals ----------------
    fun saveBudget(id: String?, categoryId: String?, period: BudgetPeriod, limit: Money) = viewModelScope.launch {
        val now = System.currentTimeMillis()
        val existing = id?.let { key -> db.budgets().all().firstOrNull { it.id == key } }
        db.budgets().upsert(
            BudgetEntity(
                id = existing?.id ?: UUID.randomUUID().toString(), categoryId = categoryId, period = period.name,
                limitCents = limit.cents, archived = false, createdAt = existing?.createdAt ?: now, updatedAt = now,
                serverVersion = existing?.serverVersion ?: 0,
            ),
        )
    }

    fun archiveBudget(id: String) = viewModelScope.launch { db.budgets().archive(id, System.currentTimeMillis()) }

    fun saveGoal(name: String, target: Money, targetDate: LocalDate?) = viewModelScope.launch {
        val now = System.currentTimeMillis()
        db.goals().upsert(
            GoalEntity(
                id = UUID.randomUUID().toString(), name = name.trim(), targetCents = target.cents,
                startEpochDay = LocalDate.now(NairobiTime.ZONE).toEpochDay(), targetEpochDay = targetDate?.toEpochDay(),
                archived = false, createdAt = now, updatedAt = now,
            ),
        )
    }

    fun contribute(goalId: String, amount: Money, note: String) = viewModelScope.launch {
        db.goals().addContribution(ContributionEntity(goalId = goalId, amountCents = amount.cents, at = System.currentTimeMillis(), note = note.trim().ifEmpty { null }))
    }

    fun archiveGoal(id: String) = viewModelScope.launch { db.goals().archive(id, System.currentTimeMillis()) }

    fun decideRecurring(candidate: RecurringCandidate, confirmed: Boolean) = viewModelScope.launch {
        db.recurring().upsert(RecurringConfirmationEntity(candidate.key, confirmed, candidate.label))
    }

    // ---------------- balance tools ----------------
    fun setOpeningBalance(amount: Money) = viewModelScope.launch {
        val current = db.accounts().get(ACCOUNT_ID)
        db.accounts().upsert(AccountEntity(ACCOUNT_ID, current?.name ?: "M-Pesa", current?.type ?: "MPESA", amount.cents))
    }

    fun reconcile(statement: Money): String {
        val txs = transactions.value
        val opening = Money(account.value?.openingBalanceCents ?: 0)
        return Ledger.reconcile(txs, statement, Instant.now(), opening).explanation
    }

    // ---------------- webhooks and SMS ----------------
    fun saveWebhook(config: WebhookConfig) = viewModelScope.launch { c.webhooks.save(config) }
    fun deleteWebhook(id: String) = viewModelScope.launch { c.webhooks.delete(id) }
    suspend fun testWebhook(config: WebhookConfig): EndpointTestResult = withContext(Dispatchers.IO) { c.delivery.testEndpoint(config) }
    fun retryDead(webhookId: String) = viewModelScope.launch { c.delivery.retryAllDead(webhookId) }
    fun deliveryLog(webhookId: String) = db.deliveryLog().observeFor(webhookId, 30)
    fun outboxFor(webhookId: String) = db.outbox().observeFor(webhookId, 30)
    fun retryOne(outboxId: String) = viewModelScope.launch { c.delivery.retry(outboxId) }

    suspend fun importHistory(): Int = withContext(Dispatchers.IO) {
        val added = c.historyImporter.import()
        c.ingestor.processPending()
        added
    }

    fun reprocess(recordId: Long) = viewModelScope.launch {
        db.smsRecords().markForReprocess(recordId)
        c.ingestor.processPending()
    }

    fun deleteAllData() = viewModelScope.launch {
        withContext(Dispatchers.IO) {
            db.clearAllTables()
            c.settings.clearAll()
        }
    }

    class Factory(private val container: AppContainer) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T = AppViewModel(container) as T
    }

    companion object {
        const val ACCOUNT_ID = "mpesa"
    }
}
