package ke.pesa.intelligence.core.parser

import ke.pesa.intelligence.core.model.Direction
import ke.pesa.intelligence.core.model.TxType

/**
 * One format-specific parsing rule. Templates use placeholders that are expanded before
 * compiling, so every rule shares the same definition of "amount", "phone" and so on.
 *
 * Recognised named groups: ref, amount, name, phone, merchant, till, acct, origref,
 * outstanding, date, time. Any group a rule does not define simply stays null.
 */
internal class Rule(
    val id: String,
    val type: TxType,
    val direction: Direction,
    template: String,
) {
    val regex: Regex = Regex(
        template
            .replace("{REF}", REF)
            .replace("{AMT}", AMT)
            .replace("{NAME}", NAME)
            .replace("{PHONE}", PHONE)
            .replace("{WHEN}", WHEN),
        setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL),
    )

    private companion object {
        // Message start: 10-character uppercase reference, then "Confirmed".
        const val REF = """^\s*(?<ref>(?-i:[A-Z0-9]{10}))\s+Confirmed\.?\s*"""
        const val AMT = """Ksh\.?\s?(?<amount>[\d,]+(?:\.\d{1,2})?)"""
        const val NAME = """(?<name>[A-Za-z0-9 .'&\-]+?)"""
        const val PHONE = """(?<phone>(?:\+?254|0)\d{9})"""
        const val WHEN = """on\s+(?<date>\d{1,2}/\d{1,2}/\d{2,4})\s+at\s+(?<time>\d{1,2}:\d{2}\s?[AP]M)"""
    }
}

/**
 * Ordered rules: the first match wins, so more specific formats come first.
 * Every rule must be covered by at least one fixture in fixtures/sms.
 */
internal val RULES: List<Rule> = listOf(
    Rule(
        "reversal.v1", TxType.REVERSAL, Direction.IN,
        """{REF}Reversal of transaction (?<origref>(?-i:[A-Z0-9]{10})) has been successfully reversed\s+{WHEN}\s+and\s+{AMT}\s+is\s+credited""",
    ),
    Rule(
        "fuliza.repay.v1", TxType.FULIZA_REPAYMENT, Direction.OUT,
        """{REF}{AMT}\s+from your M-PESA has been used to (?:partially\s+|fully\s+)?pay your outstanding Fuliza""",
    ),
    Rule(
        "fuliza.borrow.v1", TxType.FULIZA_BORROW, Direction.IN,
        """{REF}Fuliza M-PESA amount is\s+{AMT}\..*?outstanding amount is\s+Ksh\.?\s?(?<outstanding>[\d,]+(?:\.\d{1,2})?)""",
    ),
    Rule(
        "bank.in.v1", TxType.BANK_TRANSFER, Direction.IN,
        """{REF}You have received\s+{AMT}\s+from\s+(?<name>[^\n]*?\bBank\b[^\n]*?)\s+{WHEN}""",
    ),
    Rule(
        "received.v1", TxType.MONEY_RECEIVED, Direction.IN,
        """{REF}You have received\s+{AMT}\s+from\s+{NAME}\s+{PHONE}\s+{WHEN}""",
    ),
    Rule(
        "received.noPhone.v1", TxType.MONEY_RECEIVED, Direction.IN,
        """{REF}You have received\s+{AMT}\s+from\s+{NAME}\s+{WHEN}""",
    ),
    Rule(
        "airtime.v1", TxType.AIRTIME, Direction.OUT,
        """{REF}You bought\s+{AMT}\s+of airtime\s+(?:for\s+{PHONE}\s+)?{WHEN}""",
    ),
    Rule(
        "withdraw.atm.v1", TxType.ATM_WITHDRAWAL, Direction.OUT,
        """{REF}{WHEN}\s+Withdraw\s+{AMT}\s+from\s+(?<acct>\d+)\s*-\s*(?<name>[^\n]*?ATM[^\n]*?)\s+New\s+M-PESA""",
    ),
    Rule(
        "withdraw.agent.v1", TxType.AGENT_WITHDRAWAL, Direction.OUT,
        """{REF}{WHEN}\s+Withdraw\s+{AMT}\s+from\s+(?<acct>\d+)\s*-\s*(?<name>[^\n]*?)\s+New\s+M-PESA""",
    ),
    // UNVERIFIED FORMAT: written from memory, no real sample seen yet. Needs a real message.
    Rule(
        "deposit.agent.v1", TxType.AGENT_DEPOSIT, Direction.IN,
        """{REF}{WHEN}\s+{AMT}\s+deposited\s+(?:to your M-PESA account\s+)?(?:by|at)\s+(?<name>[^\n]*?)\s+New\s+M-PESA""",
    ),
    Rule(
        "bank.out.v1", TxType.BANK_TRANSFER, Direction.OUT,
        """{REF}{AMT}\s+sent to\s+(?<merchant>[^\n]*?\bBank\b[^\n]*?)\s+for account\s+(?<acct>\S+)\s+{WHEN}""",
    ),
    Rule(
        "paybill.v1", TxType.PAYBILL, Direction.OUT,
        """{REF}{AMT}\s+sent to\s+(?<merchant>.+?)\s+for account\s+(?<acct>\S+)\s+{WHEN}""",
    ),
    Rule(
        "buygoods.v1", TxType.BUY_GOODS, Direction.OUT,
        """{REF}{AMT}\s+paid to\s+(?<merchant>.+?)\.?\s+{WHEN}""",
    ),
    Rule(
        "send.unregistered.v1", TxType.SEND_MONEY_UNREGISTERED, Direction.OUT,
        """{REF}{AMT}\s+sent to\s+{PHONE}\s+{WHEN}""",
    ),
    Rule(
        "send.registered.v1", TxType.SEND_MONEY_REGISTERED, Direction.OUT,
        """{REF}{AMT}\s+sent to\s+{NAME}\s+{PHONE}\s+{WHEN}""",
    ),
)
