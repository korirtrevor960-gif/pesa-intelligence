package ke.pesa.intelligence.core.model

import ke.pesa.intelligence.core.common.Money
import java.time.Instant

/**
 * Transaction categories recognised by the parser. Names are part of the webhook
 * contract (schema 1.0): do not rename; add new values instead.
 */
enum class TxType {
    MONEY_RECEIVED,
    MONEY_SENT,
    SEND_MONEY_REGISTERED,
    SEND_MONEY_UNREGISTERED,
    LIPA_NA_MPESA,
    BUY_GOODS,
    PAYBILL,
    ATM_WITHDRAWAL,
    AGENT_WITHDRAWAL,
    AGENT_DEPOSIT,
    BANK_TRANSFER,
    AIRTIME,
    TRANSACTION_CHARGE,
    FULIZA_BORROW,
    FULIZA_REPAYMENT,
    REVERSAL,
    REFUND,
    OTHER,
}

enum class Direction { IN, OUT, NEUTRAL }

/** How completely a message was understood. LOW results are flagged for user review. */
enum class Confidence { HIGH, MEDIUM, LOW }

/**
 * Structured result of parsing one M-Pesa message. Every field not present in the
 * message is null: missing values are never invented or defaulted.
 */
data class ParsedTransaction(
    val reference: String?,
    val type: TxType,
    val direction: Direction,
    val amount: Money,
    val currency: String = "KES",
    val occurredAt: Instant?,
    val counterpartyName: String? = null,
    val counterpartyPhone: String? = null,
    val merchantName: String? = null,
    val till: String? = null,
    val paybill: String? = null,
    val accountRef: String? = null,
    val fee: Money? = null,
    val fulizaAmount: Money? = null,
    val fulizaOutstanding: Money? = null,
    val reportedBalance: Money? = null,
    /** For reversals/refunds: reference of the original transaction, if the message names it. */
    val originalReference: String? = null,
)
