package ke.pesa.intelligence.core.ledger

import ke.pesa.intelligence.core.common.Money
import ke.pesa.intelligence.core.model.Direction.IN
import ke.pesa.intelligence.core.model.Direction.OUT
import ke.pesa.intelligence.core.model.TxSource
import ke.pesa.intelligence.core.model.TxType
import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class LedgerTest {
    private fun kes(n: Long) = Money(n * 100)

    // Consistent chain: start 5000 -> +1500 = 6500 -> send 1500 + fee 23 = 4977 -> buy 500 = 4477
    private fun chain() = listOf(
        tx(TxType.MONEY_RECEIVED, IN, 1500, "2026-12-01T08:00:00Z", balance = 6500),
        tx(TxType.SEND_MONEY_REGISTERED, OUT, 1500, "2026-12-02T08:00:00Z", fee = 23, balance = 4977),
        tx(TxType.BUY_GOODS, OUT, 500, "2026-12-03T08:00:00Z", balance = 4477),
    )

    @Test fun walletEffectIncludesFeeAndIgnoresCash() {
        assertEquals(kes(-1523), Ledger.walletEffect(tx(TxType.SEND_MONEY_REGISTERED, OUT, 1500, "2026-12-01T00:00:00Z", fee = 23)))
        assertEquals(kes(1500), Ledger.walletEffect(tx(TxType.MONEY_RECEIVED, IN, 1500, "2026-12-01T00:00:00Z")))
        assertEquals(Money.ZERO, Ledger.walletEffect(tx(TxType.OTHER, OUT, 300, "2026-12-01T00:00:00Z", source = TxSource.MANUAL)))
    }

    @Test fun latestRecordWithBalanceIsConfirmed() {
        val s = Ledger.balance(chain())
        assertEquals(kes(4477), s.confirmed)
        assertEquals(kes(4477), s.estimated)
        assertEquals(BalanceBasis.CONFIRMED_LATEST, s.basis)
        assertTrue(s.gaps.isEmpty())
        assertTrue(s.isTrustworthy)
    }

    @Test fun recordsAfterTheAnchorAreReconstructedAndLabelledEstimated() {
        val txs = chain() + tx(TxType.PAYBILL, OUT, 200, "2026-12-04T08:00:00Z") // no balance in message
        val s = Ledger.balance(txs)
        assertEquals(kes(4477), s.confirmed)
        assertEquals(kes(4277), s.estimated)
        assertEquals(BalanceBasis.RECONSTRUCTED_FROM_ANCHOR, s.basis)
    }

    @Test fun withoutAnyReportedBalanceItIsReconstructedFromOpeningAndNotTrusted() {
        val txs = listOf(
            tx(TxType.MONEY_RECEIVED, IN, 1000, "2026-12-01T08:00:00Z"),
            tx(TxType.BUY_GOODS, OUT, 400, "2026-12-02T08:00:00Z"),
        )
        val s = Ledger.balance(txs, opening = kes(100))
        assertNull(s.confirmed)
        assertEquals(kes(700), s.estimated)
        assertEquals(BalanceBasis.RECONSTRUCTED_FROM_OPENING, s.basis)
        assertFalse(s.isTrustworthy)
    }

    @Test fun manualCashDoesNotChangeTheMpesaBalance() {
        val txs = chain() + tx(TxType.OTHER, OUT, 999, "2026-12-04T08:00:00Z", source = TxSource.MANUAL)
        assertEquals(kes(4477), Ledger.balance(txs).estimated)
    }

    @Test fun missingRecordIsDetectedAsAGapAndNeverHidden() {
        // The 1500 send (with fee) is missing: 6500 -> 4477 would need -2023 but only buy 500 is recorded.
        val txs = listOf(
            tx(TxType.MONEY_RECEIVED, IN, 1500, "2026-12-01T08:00:00Z", balance = 6500),
            tx(TxType.BUY_GOODS, OUT, 500, "2026-12-03T08:00:00Z", balance = 4477),
        )
        val s = Ledger.balance(txs)
        assertEquals(1, s.gaps.size)
        assertEquals(kes(-1523), s.gaps[0].delta)
        assertFalse(s.isTrustworthy)
    }

    @Test fun balanceAsOfIgnoresLaterRecords() {
        val s = Ledger.balance(chain(), asOf = Instant.parse("2026-12-02T12:00:00Z"))
        assertEquals(kes(4977), s.estimated)
    }

    @Test fun ordersByTimeThenInsertionNotByInputOrder() {
        val s = Ledger.balance(chain().reversed())
        assertEquals(kes(4477), s.estimated)
        assertTrue(s.gaps.isEmpty())
    }

    @Test fun reconcileMatchesAndExplainsDifferences() {
        val at = Instant.parse("2026-12-05T00:00:00Z")
        assertTrue(Ledger.reconcile(chain(), kes(4477), at).matches)
        val higher = Ledger.reconcile(chain(), kes(5000), at)
        assertFalse(higher.matches)
        assertEquals(kes(523), higher.difference)
        assertTrue(higher.explanation.contains("higher"))
        val lower = Ledger.reconcile(chain(), kes(4000), at)
        assertEquals(kes(-477), lower.difference)
        assertTrue(lower.explanation.contains("lower"))
    }

    @Test fun fulizaOutstandingIsReducedByLaterRepayments() {
        val txs = listOf(
            tx(TxType.FULIZA_BORROW, IN, 200, "2026-12-01T08:00:00Z", outstanding = 202),
            tx(TxType.FULIZA_REPAYMENT, OUT, 100, "2026-12-05T08:00:00Z"),
        )
        assertEquals(kes(102), Ledger.fulizaOutstanding(txs))
        assertEquals(Money.ZERO, Ledger.fulizaOutstanding(txs + tx(TxType.FULIZA_REPAYMENT, OUT, 500, "2026-12-06T08:00:00Z")))
        assertNull(Ledger.fulizaOutstanding(chain()))
    }

    @Test fun reversalsLinkToOriginalsByReference() {
        val original = tx(TxType.SEND_MONEY_REGISTERED, OUT, 1500, "2026-12-02T08:00:00Z", ref = "SLB1B2C3D4", id = "orig")
        val reversal = tx(TxType.REVERSAL, IN, 1500, "2026-12-02T09:00:00Z", ref = "SLG1B2C3D4", orig = "SLB1B2C3D4", id = "rev")
        val orphan = tx(TxType.REVERSAL, IN, 10, "2026-12-02T09:00:00Z", ref = "SLG1B2C3D5", orig = "NOSUCHREF1", id = "orphan")
        assertEquals(mapOf("rev" to "orig"), ReversalLinker.links(listOf(original, reversal, orphan)))
        assertEquals(setOf("orig", "rev"), ReversalLinker.neutralisedIds(listOf(original, reversal, orphan)))
    }

    @Test fun reversalCreditRestoresTheWalletBalance() {
        val txs = listOf(
            tx(TxType.MONEY_RECEIVED, IN, 3000, "2026-12-01T08:00:00Z", balance = 3000),
            tx(TxType.SEND_MONEY_REGISTERED, OUT, 1500, "2026-12-02T08:00:00Z", fee = 23, balance = 1477, ref = "AAAAAAAAAA"),
            tx(TxType.REVERSAL, IN, 1500, "2026-12-02T09:00:00Z", balance = 2977, orig = "AAAAAAAAAA"),
        )
        val s = Ledger.balance(txs)
        assertEquals(kes(2977), s.estimated)
        assertTrue(s.gaps.isEmpty())
    }
}
