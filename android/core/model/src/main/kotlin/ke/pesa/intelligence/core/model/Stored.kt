package ke.pesa.intelligence.core.model

import ke.pesa.intelligence.core.common.Money
import java.time.Instant

enum class TxSource { SMS, MANUAL }

/**
 * A transaction as stored in the local database. Unlike [ParsedTransaction], the time is
 * always present: if the SMS carried no valid time, [timeEstimated] is true and [occurredAt]
 * is the SMS receive time, so the UI can say so.
 */
data class StoredTransaction(
    val id: String,
    val source: TxSource,
    /** Insertion order; tie-breaker for transactions with the same timestamp. */
    val seq: Long,
    val reference: String?,
    val type: TxType,
    val direction: Direction,
    val amount: Money,
    val fee: Money?,
    val occurredAt: Instant,
    val timeEstimated: Boolean = false,
    val counterpartyName: String? = null,
    val counterpartyPhone: String? = null,
    val merchantName: String? = null,
    val accountRef: String? = null,
    val reportedBalance: Money? = null,
    val fulizaOutstanding: Money? = null,
    val originalReference: String? = null,
    val categoryId: String? = null,
    val note: String? = null,
)

data class Category(val id: String, val name: String)

object Categories {
    val FOOD = Category("food", "Food and groceries")
    val TRANSPORT = Category("transport", "Transport")
    val SHOPPING = Category("shopping", "Shopping")
    val EDUCATION = Category("education", "Education")
    val RENT = Category("rent", "Rent and housing")
    val UTILITIES = Category("utilities", "Utilities")
    val ENTERTAINMENT = Category("entertainment", "Entertainment")
    val HEALTH = Category("health", "Healthcare")
    val AIRTIME = Category("airtime", "Airtime and data")
    val BUSINESS = Category("business", "Business expenses")
    val FAMILY = Category("family", "Family and friends")
    val SAVINGS = Category("savings", "Savings")
    val BANKING = Category("banking", "Banking")
    val OTHER = Category("other", "Other")

    val ALL: List<Category> = listOf(
        FOOD, TRANSPORT, SHOPPING, EDUCATION, RENT, UTILITIES, ENTERTAINMENT,
        HEALTH, AIRTIME, BUSINESS, FAMILY, SAVINGS, BANKING, OTHER,
    )

    fun nameOf(id: String?): String = ALL.firstOrNull { it.id == id }?.name ?: OTHER.name
}
