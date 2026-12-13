package ke.pesa.intelligence.core.model

import kotlin.test.Test
import kotlin.test.assertEquals

class TxTypeTest {
    /** Guards the 18 categories required by the spec and the webhook contract names. */
    @Test fun coversAllEighteenSpecCategories() {
        assertEquals(18, TxType.entries.size)
        assertEquals(
            listOf(
                "MONEY_RECEIVED", "MONEY_SENT", "SEND_MONEY_REGISTERED", "SEND_MONEY_UNREGISTERED",
                "LIPA_NA_MPESA", "BUY_GOODS", "PAYBILL", "ATM_WITHDRAWAL", "AGENT_WITHDRAWAL",
                "AGENT_DEPOSIT", "BANK_TRANSFER", "AIRTIME", "TRANSACTION_CHARGE", "FULIZA_BORROW",
                "FULIZA_REPAYMENT", "REVERSAL", "REFUND", "OTHER",
            ),
            TxType.entries.map { it.name },
        )
    }
}
