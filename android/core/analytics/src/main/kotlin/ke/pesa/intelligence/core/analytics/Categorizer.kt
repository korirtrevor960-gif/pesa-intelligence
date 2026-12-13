package ke.pesa.intelligence.core.analytics

import ke.pesa.intelligence.core.model.Categories
import ke.pesa.intelligence.core.model.StoredTransaction
import ke.pesa.intelligence.core.model.TxType

enum class MatchField { MERCHANT, COUNTERPARTY_NAME, COUNTERPARTY_PHONE, ACCOUNT_REF, ANY_TEXT }

/** [pattern] is matched case-insensitively as a substring. */
data class CategoryRule(
    val id: String,
    val field: MatchField,
    val pattern: String,
    val categoryId: String,
    val userApproved: Boolean,
)

/**
 * Suggests a category. Order: user-approved rules (newest first), then payment-type defaults,
 * then built-in keyword rules, then Other. A person-to-person send is not guessed: it stays
 * Other until the user approves a category, which then becomes a local rule.
 */
class Categorizer(userRules: List<CategoryRule> = emptyList()) {
    private val userRules = userRules.filter { it.userApproved }.asReversed()

    fun categorize(tx: StoredTransaction): String {
        userRules.firstOrNull { matches(it, tx) }?.let { return it.categoryId }
        typeDefault(tx.type)?.let { return it }
        BUILT_IN.firstOrNull { matches(it, tx) }?.let { return it.categoryId }
        return Categories.OTHER.id
    }

    private fun typeDefault(type: TxType): String? = when (type) {
        TxType.AIRTIME -> Categories.AIRTIME.id
        TxType.BANK_TRANSFER -> Categories.BANKING.id
        else -> null
    }

    companion object {
        /** Creates the rule to remember when a user corrects a category. Null if nothing stable to key on. */
        fun learn(tx: StoredTransaction, categoryId: String, ruleId: String): CategoryRule? {
            val (field, value) = when {
                !tx.merchantName.isNullOrBlank() -> MatchField.MERCHANT to tx.merchantName!!
                !tx.counterpartyPhone.isNullOrBlank() -> MatchField.COUNTERPARTY_PHONE to tx.counterpartyPhone!!
                !tx.counterpartyName.isNullOrBlank() -> MatchField.COUNTERPARTY_NAME to tx.counterpartyName!!
                else -> return null
            }
            return CategoryRule(ruleId, field, value.trim(), categoryId, userApproved = true)
        }

        private fun matches(rule: CategoryRule, tx: StoredTransaction): Boolean {
            val needle = rule.pattern.lowercase()
            if (needle.isBlank()) return false
            fun has(s: String?) = s?.lowercase()?.contains(needle) == true
            return when (rule.field) {
                MatchField.MERCHANT -> has(tx.merchantName)
                MatchField.COUNTERPARTY_NAME -> has(tx.counterpartyName)
                MatchField.COUNTERPARTY_PHONE -> has(tx.counterpartyPhone)
                MatchField.ACCOUNT_REF -> has(tx.accountRef)
                MatchField.ANY_TEXT -> has(tx.merchantName) || has(tx.counterpartyName) || has(tx.accountRef) || has(tx.note)
            }
        }

        private fun kw(category: String, vararg words: String) =
            words.map { CategoryRule("builtin-$category-$it", MatchField.ANY_TEXT, it, category, false) }

        private val BUILT_IN: List<CategoryRule> =
            kw("food", "supermarket", "naivas", "quickmart", "carrefour", "chicken", "pizza", "restaurant", "cafe", "butchery", "kfc", "java ") +
                kw("transport", "uber", "bolt", "little cab", "matatu", "fuel", "petrol", "shell", "total energies", "rubis", "sacco fare") +
                kw("utilities", "kenya power", "kplc", "water", "nairobi water", "zuku", "safaricom home", "wifi") +
                kw("entertainment", "netflix", "showmax", "dstv", "gotv", "spotify", "cinema", "betting", "sportpesa", "betika") +
                kw("health", "pharmacy", "hospital", "clinic", "chemist", "sha ", "nhif") +
                kw("education", "school", "university", "college", "fees", "helb") +
                kw("rent", "rent", "landlord", "estate") +
                kw("shopping", "jumia", "kilimall", "mall", "boutique", "shop")
    }
}
