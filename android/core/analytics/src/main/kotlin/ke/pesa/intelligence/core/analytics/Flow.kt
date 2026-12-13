package ke.pesa.intelligence.core.analytics

import ke.pesa.intelligence.core.model.Direction
import ke.pesa.intelligence.core.model.StoredTransaction
import ke.pesa.intelligence.core.model.TxSource
import ke.pesa.intelligence.core.model.TxType

/**
 * How a transaction counts in income/expenditure statistics. Moving your own money
 * (cash withdrawals, deposits, Fuliza, reversals) is neither income nor spending.
 */
enum class Flow { INCOME, EXPENSE, TRANSFER_IN, TRANSFER_OUT }

fun flowOf(tx: StoredTransaction): Flow {
    if (tx.source == TxSource.MANUAL) {
        return if (tx.direction == Direction.IN) Flow.INCOME else Flow.EXPENSE
    }
    return when (tx.type) {
        TxType.MONEY_RECEIVED, TxType.REFUND -> Flow.INCOME
        TxType.AGENT_DEPOSIT, TxType.FULIZA_BORROW, TxType.REVERSAL -> Flow.TRANSFER_IN
        TxType.BANK_TRANSFER -> if (tx.direction == Direction.IN) Flow.TRANSFER_IN else Flow.EXPENSE
        TxType.AGENT_WITHDRAWAL, TxType.ATM_WITHDRAWAL, TxType.FULIZA_REPAYMENT -> Flow.TRANSFER_OUT
        else -> if (tx.direction == Direction.IN) Flow.INCOME else Flow.EXPENSE
    }
}

private val PERSON_SEND_TYPES = setOf(
    TxType.MONEY_SENT, TxType.SEND_MONEY_REGISTERED, TxType.SEND_MONEY_UNREGISTERED,
)

fun isPersonToPersonSend(tx: StoredTransaction): Boolean =
    tx.source == TxSource.SMS && tx.type in PERSON_SEND_TYPES
