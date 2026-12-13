package ke.pesa.intelligence.data.db

import ke.pesa.intelligence.core.analytics.CategoryRule
import ke.pesa.intelligence.core.analytics.MatchField
import ke.pesa.intelligence.core.common.Money
import ke.pesa.intelligence.core.model.Direction
import ke.pesa.intelligence.core.model.StoredTransaction
import ke.pesa.intelligence.core.model.TxSource
import ke.pesa.intelligence.core.model.TxType
import java.time.Instant

fun TransactionEntity.toStored(): StoredTransaction = StoredTransaction(
    id = id,
    source = TxSource.valueOf(source),
    seq = seq,
    reference = reference,
    type = TxType.valueOf(type),
    direction = Direction.valueOf(direction),
    amount = Money(amountCents),
    fee = feeCents?.let { Money(it) },
    occurredAt = Instant.ofEpochMilli(occurredAt),
    timeEstimated = timeEstimated,
    counterpartyName = counterpartyName,
    counterpartyPhone = counterpartyPhone,
    merchantName = merchantName,
    accountRef = accountRef,
    reportedBalance = reportedBalanceCents?.let { Money(it) },
    fulizaOutstanding = fulizaOutstandingCents?.let { Money(it) },
    originalReference = originalReference,
    categoryId = categoryId,
    note = note,
)

fun CategoryRuleEntity.toRule(): CategoryRule =
    CategoryRule(id, MatchField.valueOf(field), pattern, categoryId, userApproved)

fun CategoryRule.toEntity(now: Long): CategoryRuleEntity =
    CategoryRuleEntity(id, field.name, pattern, categoryId, userApproved, now)
