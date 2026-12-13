package ke.pesa.intelligence.core.parser

import ke.pesa.intelligence.core.common.NairobiTime
import ke.pesa.intelligence.core.model.ParsedTransaction
import ke.pesa.intelligence.core.model.TxType
import java.time.OffsetDateTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ParserFixtureTest {
    private val parser = DefaultMpesaParser()
    private val fixtures = FixtureLoader.loadAll()

    @Test fun fixtureFilesAreLoaded() {
        assertTrue(fixtures.size >= 25, "expected at least 25 fixtures, found ${fixtures.size}")
        assertEquals(fixtures.size, fixtures.map { it.id }.toSet().size, "fixture ids must be unique")
    }

    /** Every fixture is checked; all failures are reported together. */
    @Test fun everyFixtureParsesAsExpected() {
        val failures = fixtures.mapNotNull { fixture ->
            val problem = check(fixture)
            if (problem == null) null else "${fixture.id}: $problem"
        }
        assertTrue(failures.isEmpty(), "Fixture failures:\n" + failures.joinToString("\n"))
    }

    /** Spec: every supported transaction category has a parsing rule and a fixture. */
    @Test fun everyRuleIsCoveredByAFixture() {
        val coveredRules = fixtures
            .mapNotNull { it.expect["rule"] }
            .toSet()
        val missing = RULES.map { it.id }.filterNot { it in coveredRules }
        assertTrue(missing.isEmpty(), "Rules without a fixture: $missing")
    }

    @Test fun categoriesWithoutRulesAreKnownGaps() {
        val covered = RULES.map { it.type }.toSet()
        val gaps = TxType.entries.filterNot { it in covered }.toSet()
        // Documented gaps: no real sample seen yet. If one gets a rule, update this list.
        assertEquals(
            setOf(TxType.MONEY_SENT, TxType.LIPA_NA_MPESA, TxType.TRANSACTION_CHARGE, TxType.REFUND, TxType.OTHER),
            gaps,
        )
    }

    private fun check(f: SmsFixture): String? {
        val result = parser.parse(f.sms)
        val expectedResult = f.expect["result"] ?: return "missing expect.result"
        return when (result) {
            ParseResult.NotMpesa ->
                if (expectedResult == "NOT_MPESA") null else "got NOT_MPESA, expected $expectedResult"
            is ParseResult.Unrecognized ->
                if (expectedResult == "UNRECOGNIZED") null else "got UNRECOGNIZED (${result.reason}), expected $expectedResult"
            is ParseResult.Parsed ->
                if (expectedResult != "PARSED") "got PARSED, expected $expectedResult"
                else compare(f.expect, result)
        }
    }

    private fun compare(expect: Map<String, String>, r: ParseResult.Parsed): String? {
        val tx: ParsedTransaction = r.transaction
        val actual = mapOf(
            "rule" to r.ruleId,
            "confidence" to r.confidence.name,
            "reference" to tx.reference,
            "type" to tx.type.name,
            "direction" to tx.direction.name,
            "amount" to tx.amount.toPlainString(),
            "occurredAt" to tx.occurredAt?.let { NairobiTime.isoOffset(it) },
            "counterpartyName" to tx.counterpartyName,
            "counterpartyPhone" to tx.counterpartyPhone,
            "merchantName" to tx.merchantName,
            "till" to tx.till,
            "paybill" to tx.paybill,
            "accountRef" to tx.accountRef,
            "fee" to tx.fee?.toPlainString(),
            "fulizaAmount" to tx.fulizaAmount?.toPlainString(),
            "fulizaOutstanding" to tx.fulizaOutstanding?.toPlainString(),
            "balance" to tx.reportedBalance?.toPlainString(),
            "originalReference" to tx.originalReference,
        )
        val diffs = actual.mapNotNull { (key, value) ->
            val want = expect[key]
            val same = if (key == "occurredAt" && want != null && value != null) {
                OffsetDateTime.parse(want).toInstant() == OffsetDateTime.parse(value).toInstant()
            } else {
                want == value
            }
            if (same) null else "$key expected <$want> but was <$value>"
        }
        return diffs.takeIf { it.isNotEmpty() }?.joinToString("; ")
    }
}
