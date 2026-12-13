package ke.pesa.intelligence.core.analytics

import ke.pesa.intelligence.core.common.Money
import ke.pesa.intelligence.core.model.Direction
import ke.pesa.intelligence.core.model.StoredTransaction
import ke.pesa.intelligence.core.model.TxSource
import ke.pesa.intelligence.core.model.TxType
import java.time.Instant

private var counter = 0L

/** Test helper: amounts in whole shillings for readability. */
fun tx(
    type: TxType,
    dir: Direction,
    amount: Long,
    at: String,
    fee: Long? = null,
    balance: Long? = null,
    ref: String? = null,
    orig: String? = null,
    source: TxSource = TxSource.SMS,
    outstanding: Long? = null,
    id: String = "t${++counter}",
) = StoredTransaction(
    id = id, source = source, seq = counter, reference = ref, type = type, direction = dir,
    amount = Money(amount * 100), fee = fee?.let { Money(it * 100) }, occurredAt = Instant.parse(at),
    reportedBalance = balance?.let { Money(it * 100) }, originalReference = orig,
    fulizaOutstanding = outstanding?.let { Money(it * 100) },
)
