package ke.pesa.intelligence.core.ledger

import ke.pesa.intelligence.core.common.Money
import ke.pesa.intelligence.core.model.Direction
import ke.pesa.intelligence.core.model.StoredTransaction
import ke.pesa.intelligence.core.model.TxSource
import ke.pesa.intelligence.core.model.TxType
import java.time.Instant

enum class BalanceBasis {
    /** The newest SMS balance is also the newest record: nothing to reconstruct. */
    CONFIRMED_LATEST,

    /** Last SMS-reported balance plus the effect of later records. */
    RECONSTRUCTED_FROM_ANCHOR,

    /** No SMS balance at all: sum of recorded effects from the opening balance. */
    RECONSTRUCTED_FROM_OPENING,
}

/** The chain of reported balances disagrees with the recorded movements: records are missing. */
data class BalanceGap(val transactionId: String, val delta: Money)

data class BalanceSnapshot(
    val confirmed: Money?,
    val confirmedAsOf: Instant?,
    val estimated: Money,
    val basis: BalanceBasis,
    val gaps: List<BalanceGap>,
) {
    /** True only when the number can be shown as a plain balance without a warning. */
    val isTrustworthy: Boolean
        get() = gaps.isEmpty() && basis != BalanceBasis.RECONSTRUCTED_FROM_OPENING
}

data class Reconciliation(
    val statementBalance: Money,
    val ledgerBalance: Money,
    val difference: Money,
    val matches: Boolean,
    val explanation: String,
)

/**
 * Ledger-based M-Pesa wallet balance. Amounts are never simply summed: each type has a
 * wallet effect (amount plus fee), manual cash records never touch the wallet, and the
 * newest reported balance is used only as an anchor that is checked against the records.
 */
object Ledger {

    /** Effect of one transaction on the M-Pesa wallet. */
    fun walletEffect(tx: StoredTransaction): Money {
        if (tx.source != TxSource.SMS) return Money.ZERO
        val fee = tx.fee ?: Money.ZERO
        return when (tx.direction) {
            Direction.IN -> tx.amount - fee
            Direction.OUT -> -(tx.amount + fee)
            Direction.NEUTRAL -> -fee
        }
    }

    fun ordered(txs: List<StoredTransaction>): List<StoredTransaction> =
        txs.filter { it.source == TxSource.SMS }
            .sortedWith(compareBy<StoredTransaction> { it.occurredAt }.thenBy { it.seq })

    fun balance(
        txs: List<StoredTransaction>,
        opening: Money = Money.ZERO,
        asOf: Instant? = null,
    ): BalanceSnapshot {
        val sms = ordered(txs).filter { asOf == null || !it.occurredAt.isAfter(asOf) }
        val anchorIndex = sms.indexOfLast { it.reportedBalance != null }
        val gaps = detectGaps(sms)

        if (anchorIndex < 0) {
            val total = sms.fold(opening) { acc, tx -> acc + walletEffect(tx) }
            return BalanceSnapshot(null, null, total, BalanceBasis.RECONSTRUCTED_FROM_OPENING, gaps)
        }
        val anchor = sms[anchorIndex]
        val confirmed = anchor.reportedBalance!!
        val after = sms.drop(anchorIndex + 1)
        val estimated = after.fold(confirmed) { acc, tx -> acc + walletEffect(tx) }
        val basis = if (after.isEmpty()) BalanceBasis.CONFIRMED_LATEST else BalanceBasis.RECONSTRUCTED_FROM_ANCHOR
        return BalanceSnapshot(confirmed, anchor.occurredAt, estimated, basis, gaps)
    }

    /**
     * Walks the records in order, carrying a running balance. Wherever a message reports a
     * balance that differs from the running value, records are missing before that point.
     */
    fun detectGaps(ordered: List<StoredTransaction>): List<BalanceGap> {
        val gaps = mutableListOf<BalanceGap>()
        var running: Money? = null
        for (tx in ordered) {
            running = running?.plus(walletEffect(tx))
            val reported = tx.reportedBalance
            if (reported != null) {
                if (running != null && running != reported) gaps += BalanceGap(tx.id, reported - running)
                running = reported
            }
        }
        return gaps
    }

    /** Compares the ledger with a balance the user read from an official statement. */
    fun reconcile(
        txs: List<StoredTransaction>,
        statementBalance: Money,
        asOf: Instant,
        opening: Money = Money.ZERO,
    ): Reconciliation {
        val snapshot = balance(txs, opening, asOf)
        val diff = statementBalance - snapshot.estimated
        val text = when {
            diff.cents == 0L -> "Matches the statement."
            diff.cents > 0 ->
                "The statement is ${diff.format()} higher than your records. Money received may be missing from the app."
            else ->
                "The statement is ${(-diff).format()} lower than your records. Spending, fees or withdrawals may be missing from the app."
        }
        return Reconciliation(statementBalance, snapshot.estimated, diff, diff.cents == 0L, text)
    }

    /**
     * Fuliza amount still owed: the outstanding total of the latest borrow notice, reduced by
     * repayments made after it. Null if no Fuliza notice has been recorded. This is an estimate.
     */
    fun fulizaOutstanding(txs: List<StoredTransaction>): Money? {
        val sms = ordered(txs)
        val lastBorrowIdx = sms.indexOfLast { it.type == TxType.FULIZA_BORROW && it.fulizaOutstanding != null }
        if (lastBorrowIdx < 0) return null
        val repaid = sms.drop(lastBorrowIdx + 1)
            .filter { it.type == TxType.FULIZA_REPAYMENT }
            .fold(Money.ZERO) { acc, tx -> acc + tx.amount }
        val owed = sms[lastBorrowIdx].fulizaOutstanding!! - repaid
        return if (owed.isNegative) Money.ZERO else owed
    }
}

object ReversalLinker {
    /** reversal id to original id, for reversals whose original reference is in the records. */
    fun links(txs: List<StoredTransaction>): Map<String, String> {
        val byRef = txs.filter { it.reference != null }.associateBy { it.reference!! }
        return txs.filter { it.type == TxType.REVERSAL && it.originalReference != null }
            .mapNotNull { r -> byRef[r.originalReference]?.let { r.id to it.id } }
            .toMap()
    }

    /** Ids of originals and their reversals, which cancel out and must not count as spending or income. */
    fun neutralisedIds(txs: List<StoredTransaction>): Set<String> =
        links(txs).flatMap { (reversal, original) -> listOf(reversal, original) }.toSet()
}
