package ke.pesa.intelligence.core.analytics

import ke.pesa.intelligence.core.common.Money
import ke.pesa.intelligence.core.model.Categories
import ke.pesa.intelligence.core.model.Direction.IN
import ke.pesa.intelligence.core.model.Direction.OUT
import ke.pesa.intelligence.core.model.StoredTransaction
import ke.pesa.intelligence.core.model.TxSource
import ke.pesa.intelligence.core.model.TxType
import java.time.LocalDate
import java.time.YearMonth
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

private fun kes(n: Long) = Money(n * 100)
private fun StoredTransaction.cat(c: String) = copy(categoryId = c)
private fun StoredTransaction.merchant(m: String) = copy(merchantName = m)
private fun StoredTransaction.phone(p: String, name: String? = null) = copy(counterpartyPhone = p, counterpartyName = name)

class AnalyticsTest {
    private val month = listOf(
        tx(TxType.MONEY_RECEIVED, IN, 10000, "2026-12-01T06:00:00Z"),
        tx(TxType.BUY_GOODS, OUT, 500, "2026-12-02T06:00:00Z", fee = 0).merchant("NAIVAS").cat("food"),
        tx(TxType.SEND_MONEY_REGISTERED, OUT, 1500, "2026-12-03T06:00:00Z", fee = 23).phone("0722000222", "MARY").cat("family"),
        tx(TxType.AGENT_WITHDRAWAL, OUT, 2000, "2026-12-04T06:00:00Z", fee = 33),
        tx(TxType.AGENT_DEPOSIT, IN, 700, "2026-12-05T06:00:00Z"),
        tx(TxType.FULIZA_BORROW, IN, 200, "2026-12-06T06:00:00Z"),
        tx(TxType.FULIZA_REPAYMENT, OUT, 200, "2026-12-07T06:00:00Z"),
    )

    @Test fun totalsSeparateIncomeSpendingAndOwnMoneyMovements() {
        val t = Analytics.totals(month)
        assertEquals(kes(10000), t.received)          // deposit and Fuliza borrow are not income
        assertEquals(kes(2000), t.expenditure)        // withdrawal and Fuliza repayment are not spending
        assertEquals(kes(1500), t.sent)
        assertEquals(kes(56), t.fees)
        assertEquals(kes(2000), t.cashWithdrawn)
        assertEquals(kes(10000 - 2000 - 56), t.netCashFlow)
        assertEquals(7, t.transactionCount)
    }

    @Test fun reversedTransactionDoesNotCountAsSpendingOrIncome() {
        val original = tx(TxType.SEND_MONEY_REGISTERED, OUT, 1500, "2026-12-02T08:00:00Z", fee = 23, ref = "AAAAAAAAAA", id = "o")
        val reversal = tx(TxType.REVERSAL, IN, 1500, "2026-12-02T09:00:00Z", orig = "AAAAAAAAAA", id = "r")
        val t = Analytics.totals(listOf(original, reversal))
        assertEquals(Money.ZERO, t.expenditure)
        assertEquals(Money.ZERO, t.received)
        assertEquals(Money.ZERO, t.sent)
        assertEquals(kes(23), t.fees) // the fee was really charged
    }

    @Test fun manualCashCountsInSpendingButIsFlaggedBySource() {
        val cash = tx(TxType.OTHER, OUT, 300, "2026-12-02T06:00:00Z", source = TxSource.MANUAL)
        val income = tx(TxType.OTHER, IN, 1000, "2026-12-02T06:00:00Z", source = TxSource.MANUAL)
        val t = Analytics.totals(listOf(cash, income))
        assertEquals(kes(300), t.expenditure)
        assertEquals(kes(1000), t.received)
    }

    @Test fun datesUseNairobiTimeNotUtc() {
        // 21:30 UTC on 12 Dec is 00:30 on 13 Dec in Nairobi.
        val late = tx(TxType.BUY_GOODS, OUT, 100, "2026-12-12T21:30:00Z")
        assertEquals(LocalDate.of(2026, 12, 13), Analytics.localDate(late))
        assertEquals(kes(100), Analytics.totalsBetween(listOf(late), LocalDate.of(2026, 12, 13), LocalDate.of(2026, 12, 13)).expenditure)
        assertEquals(Money.ZERO, Analytics.totalsBetween(listOf(late), LocalDate.of(2026, 12, 12), LocalDate.of(2026, 12, 12)).expenditure)
    }

    @Test fun bucketsGroupByDayWeekMonthYear() {
        val txs = listOf(
            tx(TxType.BUY_GOODS, OUT, 100, "2026-12-01T06:00:00Z"), // Tue
            tx(TxType.BUY_GOODS, OUT, 200, "2026-12-02T06:00:00Z"), // Wed same week
            tx(TxType.BUY_GOODS, OUT, 400, "2026-12-09T06:00:00Z"), // next week
            tx(TxType.BUY_GOODS, OUT, 800, "2027-01-05T06:00:00Z"),
        )
        assertEquals(4, Analytics.buckets(txs, Period.DAY).size)
        val weeks = Analytics.buckets(txs, Period.WEEK)
        assertEquals(LocalDate.of(2026, 11, 30), weeks[0].start) // Monday
        assertEquals(kes(300), weeks[0].totals.expenditure)
        assertEquals(3, weeks.size)
        assertEquals(listOf(kes(700), kes(800)), Analytics.buckets(txs, Period.MONTH).map { it.totals.expenditure })
        assertEquals(2, Analytics.buckets(txs, Period.YEAR).size)
    }

    @Test fun averagesAreComputedOverTheWholeRange() {
        val txs = listOf(tx(TxType.BUY_GOODS, OUT, 300, "2026-12-01T06:00:00Z"), tx(TxType.BUY_GOODS, OUT, 100, "2026-12-02T06:00:00Z"))
        assertEquals(kes(100), Analytics.averageDailyExpenditure(txs, LocalDate.of(2026, 12, 1), LocalDate.of(2026, 12, 4)))
        assertEquals(kes(200), Analytics.averageTransactionValue(txs, LocalDate.of(2026, 12, 1), LocalDate.of(2026, 12, 4)))
        assertEquals(Money.ZERO, Analytics.averageTransactionValue(emptyList(), LocalDate.of(2026, 12, 1), LocalDate.of(2026, 12, 4)))
    }

    @Test fun categoryBreakdownSortsAndComputesPercent() {
        val b = Breakdown.byCategory(month)
        assertEquals("family", b[0].categoryId)
        assertEquals(75, b[0].percent)
        assertEquals("food", b[1].categoryId)
        assertEquals(25, b[1].percent)
    }

    @Test fun uncategorisedSpendingFallsIntoOther() {
        val b = Breakdown.byCategory(listOf(tx(TxType.PAYBILL, OUT, 100, "2026-12-01T06:00:00Z")))
        assertEquals(Categories.OTHER.id, b[0].categoryId)
    }

    @Test fun topRecipientsAndMerchants() {
        val txs = month + tx(TxType.SEND_MONEY_REGISTERED, OUT, 500, "2026-12-08T06:00:00Z").phone("0722000222", "MARY")
        val r = Breakdown.topRecipients(txs)
        assertEquals(1, r.size)
        assertEquals(kes(2000), r[0].total)
        assertEquals(2, r[0].count)
        assertEquals("NAIVAS", Breakdown.topMerchants(txs)[0].label)
    }

    @Test fun monthComparisonShowsPerCategoryChange() {
        val txs = listOf(
            tx(TxType.BUY_GOODS, OUT, 1000, "2026-11-10T06:00:00Z").cat("transport"),
            tx(TxType.BUY_GOODS, OUT, 2000, "2026-12-10T06:00:00Z").cat("transport"),
        )
        val c = Breakdown.compareMonths(txs, YearMonth.of(2026, 12), YearMonth.of(2026, 11))
        assertEquals(kes(1000), c[0].delta)
    }
}

class CategorizerTest {
    private fun merchantTx(name: String, phone: String? = null, pName: String? = null) =
        tx(TxType.BUY_GOODS, OUT, 100, "2026-12-01T06:00:00Z").copy(merchantName = name, counterpartyPhone = phone, counterpartyName = pName)

    @Test fun builtInKeywordsSuggestCategories() {
        val c = Categorizer()
        assertEquals("food", c.categorize(merchantTx("NAIVAS SUPERMARKET")))
        assertEquals("transport", c.categorize(merchantTx("UBER KENYA")))
        assertEquals("utilities", c.categorize(merchantTx("KENYA POWER")))
        assertEquals("other", c.categorize(merchantTx("UNKNOWN TRADERS LTD")))
    }

    @Test fun airtimeAndBankFollowTheirType() {
        val c = Categorizer()
        assertEquals("airtime", c.categorize(tx(TxType.AIRTIME, OUT, 100, "2026-12-01T06:00:00Z")))
        assertEquals("banking", c.categorize(tx(TxType.BANK_TRANSFER, OUT, 100, "2026-12-01T06:00:00Z")))
    }

    @Test fun personToPersonSendsAreNotGuessed() {
        val send = tx(TxType.SEND_MONEY_REGISTERED, OUT, 100, "2026-12-01T06:00:00Z").copy(counterpartyName = "MARY WANJIKU", counterpartyPhone = "0722000222")
        assertEquals("other", Categorizer().categorize(send))
    }

    @Test fun userCorrectionBecomesALocalRuleThatWinsOverBuiltIns() {
        val t = merchantTx("NAIVAS SUPERMARKET")
        val rule = assertNotNull(Categorizer.learn(t, "business", "r1"))
        assertTrue(rule.userApproved)
        assertEquals("business", Categorizer(listOf(rule)).categorize(merchantTx("NAIVAS SUPERMARKET")))
        assertEquals("business", Categorizer(listOf(rule)).categorize(merchantTx("Naivas Supermarket Westlands")))
    }

    @Test fun personRuleKeysOnThePhoneNumber() {
        val send = tx(TxType.SEND_MONEY_REGISTERED, OUT, 100, "2026-12-01T06:00:00Z").copy(counterpartyName = "MARY", counterpartyPhone = "0722000222")
        val rule = assertNotNull(Categorizer.learn(send, "family", "r2"))
        assertEquals(MatchField.COUNTERPARTY_PHONE, rule.field)
        assertEquals("family", Categorizer(listOf(rule)).categorize(send))
    }

    @Test fun nothingToKeyOnMeansNoRule() {
        assertNull(Categorizer.learn(tx(TxType.OTHER, OUT, 1, "2026-12-01T06:00:00Z"), "food", "r3"))
    }

    @Test fun unapprovedRulesAreIgnoredAndNewestUserRuleWins() {
        val t = merchantTx("SHOP")
        val old = CategoryRule("a", MatchField.MERCHANT, "shop", "food", true)
        val new = CategoryRule("b", MatchField.MERCHANT, "shop", "business", true)
        val suggestion = CategoryRule("c", MatchField.MERCHANT, "shop", "health", false)
        assertEquals("business", Categorizer(listOf(old, new, suggestion)).categorize(t))
    }
}

class BudgetAndGoalTest {
    private val today = LocalDate.of(2026, 12, 15)
    private fun spend(amount: Long, day: String, cat: String = "food") =
        tx(TxType.BUY_GOODS, OUT, amount, "2026-12-${day}T06:00:00Z").cat(cat)

    @Test fun monthlyCategoryBudgetTracksOnlyThatCategoryAndMonth() {
        val b = Budget("b1", "food", BudgetPeriod.MONTH, kes(1000))
        val txs = listOf(spend(300, "02"), spend(200, "03", "transport"), tx(TxType.BUY_GOODS, OUT, 999, "2026-11-20T06:00:00Z").cat("food"))
        val p = Budgets.progress(b, txs, today)
        assertEquals(kes(300), p.spent)
        assertEquals(kes(700), p.remaining)
        assertEquals(30, p.percentUsed)
        assertEquals(BudgetStatus.OK, p.status)
    }

    @Test fun warningAt80PercentAndExceededOver100() {
        val b = Budget("b1", null, BudgetPeriod.MONTH, kes(1000))
        assertEquals(BudgetStatus.WARNING, Budgets.progress(b, listOf(spend(800, "02")), today).status)
        assertEquals(BudgetStatus.OK, Budgets.progress(b, listOf(spend(799, "02")), today).status)
        assertEquals(BudgetStatus.WARNING, Budgets.progress(b, listOf(spend(1000, "02")), today).status)
        val over = Budgets.progress(b, listOf(spend(1200, "02")), today)
        assertEquals(BudgetStatus.EXCEEDED, over.status)
        assertEquals(kes(-200), over.remaining)
    }

    @Test fun weeklyWindowRunsMondayToSunday() {
        val (s, e) = Budgets.window(BudgetPeriod.WEEK, LocalDate.of(2026, 12, 13)) // Sunday
        assertEquals(LocalDate.of(2026, 12, 7), s)
        assertEquals(LocalDate.of(2026, 12, 13), e)
    }

    @Test fun historyListsPastWindows() {
        val b = Budget("b1", null, BudgetPeriod.MONTH, kes(1000))
        val h = Budgets.history(b, listOf(spend(100, "02"), tx(TxType.BUY_GOODS, OUT, 400, "2026-11-10T06:00:00Z")), today, 2)
        assertEquals(3, h.size)
        assertEquals(kes(400), h[1].spent)
        assertEquals(kes(100), h[2].spent)
    }

    @Test fun savingsAreOnlyExplicitContributions() {
        val goal = SavingsGoal("g", "Laptop", kes(10000), LocalDate.of(2026, 10, 1), LocalDate.of(2027, 3, 1), emptyList())
        val p = Goals.progress(goal, today)
        assertEquals(Money.ZERO, p.saved)
        assertEquals(0, p.percent)
        assertEquals(GoalStatus.BEHIND, p.status)
        assertNotNull(p.requiredPerMonth)
    }

    @Test fun goalReachedAndOnTrackAndOverdue() {
        val c = { n: Long -> Contribution(kes(n), java.time.Instant.parse("2026-12-01T00:00:00Z")) }
        val reached = SavingsGoal("g", "X", kes(1000), LocalDate.of(2026, 10, 1), null, listOf(c(1000)))
        assertEquals(GoalStatus.REACHED, Goals.progress(reached, today).status)
        val track = SavingsGoal("g", "X", kes(1000), LocalDate.of(2026, 12, 1), LocalDate.of(2027, 1, 1), listOf(c(900)))
        assertEquals(GoalStatus.ON_TRACK, Goals.progress(track, today).status)
        val overdue = SavingsGoal("g", "X", kes(1000), LocalDate.of(2026, 1, 1), LocalDate.of(2026, 6, 1), listOf(c(10)))
        assertEquals(GoalStatus.OVERDUE, Goals.progress(overdue, today).status)
        val open = SavingsGoal("g", "X", kes(1000), LocalDate.of(2026, 1, 1), null, listOf(c(10)))
        assertEquals(GoalStatus.NO_TARGET_DATE, Goals.progress(open, today).status)
        assertEquals(1, Goals.progress(open, today).percent)
    }
}

class RecurringInsightExportTest {
    private fun monthly(merchant: String, amount: Long, vararg days: String) =
        days.map { tx(TxType.PAYBILL, OUT, amount, "${it}T06:00:00Z").copy(merchantName = merchant, categoryId = "entertainment") }

    @Test fun detectsMonthlySubscription() {
        val txs = monthly("STREAMCO", 1100, "2026-08-05", "2026-09-05", "2026-10-06", "2026-11-05")
        val r = Recurring.detect(txs)
        assertEquals(1, r.size)
        assertTrue(r[0].likelySubscription)
        assertEquals(kes(1100), r[0].typicalAmount)
        assertEquals(LocalDate.of(2026, 12, 5), r[0].nextExpected.minusDays(r[0].nextExpected.dayOfMonth.toLong() - 5))
        assertEquals(4, r[0].occurrences)
    }

    @Test fun irregularOrTooFewPaymentsAreNotRecurring() {
        assertTrue(Recurring.detect(monthly("A", 100, "2026-08-05", "2026-09-05")).isEmpty())
        assertTrue(Recurring.detect(monthly("A", 100, "2026-08-01", "2026-08-03", "2026-10-20", "2026-11-02")).isEmpty())
    }

    @Test fun varyingAmountsAreNotRecurring() {
        val txs = listOf(100L to "08", 900L to "09", 300L to "10", 1500L to "11").map { (a, m) ->
            tx(TxType.PAYBILL, OUT, a, "2026-$m-05T06:00:00Z").copy(merchantName = "VAR")
        }
        assertTrue(Recurring.detect(txs).isEmpty())
    }

    @Test fun insightsExplainSpendingInPlainLanguage() {
        val txs = listOf(
            tx(TxType.BUY_GOODS, OUT, 1000, "2026-11-10T06:00:00Z").copy(categoryId = "transport"),
            tx(TxType.BUY_GOODS, OUT, 3000, "2026-12-10T06:00:00Z").copy(categoryId = "transport"),
            tx(TxType.BUY_GOODS, OUT, 1200, "2026-12-11T06:00:00Z").copy(categoryId = "shopping"),
        )
        val budget = Budget("b", "shopping", BudgetPeriod.MONTH, kes(1000))
        val texts = Insights.generate(txs, listOf(budget), LocalDate.of(2026, 12, 15)).map { it.text }
        assertTrue(texts.any { it.contains("exceeded your monthly shopping budget") }, texts.toString())
        assertTrue(texts.any { it.contains("largest expense category this month is transport") }, texts.toString())
        assertTrue(texts.any { it.contains("transport expenses increased compared with last month") }, texts.toString())
    }

    @Test fun noDataMeansNoInsights() {
        assertTrue(Insights.generate(emptyList(), emptyList(), LocalDate.of(2026, 12, 15)).isEmpty())
    }

    @Test fun csvEscapesQuotesCommasAndFormulas() {
        assertEquals("plain", CsvExporter.escape("plain"))
        assertEquals("\"a,b\"", CsvExporter.escape("a,b"))
        assertEquals("\"say \"\"hi\"\"\"", CsvExporter.escape("say \"hi\""))
        assertEquals("'=SUM(A1)", CsvExporter.escape("=SUM(A1)"))
        assertEquals("'@cmd", CsvExporter.escape("@cmd"))
        assertEquals("'-5", CsvExporter.escape("-5"))
    }

    @Test fun csvHasHeaderOneRowPerTransactionAndNairobiTimes() {
        val csv = CsvExporter.transactions(listOf(tx(TxType.BUY_GOODS, OUT, 500, "2026-12-13T12:58:00Z", fee = 0, balance = 100)))
        val lines = csv.trim().split("\r\n")
        assertEquals(2, lines.size)
        assertTrue(lines[0].startsWith("Date (Africa/Nairobi),Reference"))
        assertTrue(lines[1].startsWith("2026-12-13T15:58:00+03:00,"))
        assertTrue(lines[1].contains(",500.00,0.00,"))
    }

    @Test fun reportTextListsTotalsAndCategories() {
        val txs = listOf(tx(TxType.MONEY_RECEIVED, IN, 1000, "2026-12-02T06:00:00Z"), tx(TxType.BUY_GOODS, OUT, 400, "2026-12-03T06:00:00Z").copy(categoryId = "food"))
        val lines = ReportText.summary(txs, LocalDate.of(2026, 12, 1), LocalDate.of(2026, 12, 31), "December")
        assertTrue(lines.contains("Money received: KES 1,000.00"))
        assertTrue(lines.contains("Total expenditure: KES 400.00"))
        assertTrue(lines.any { it.contains("Food and groceries: KES 400.00 (100%)") })
    }
}
