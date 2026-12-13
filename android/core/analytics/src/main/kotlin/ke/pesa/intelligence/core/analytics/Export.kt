package ke.pesa.intelligence.core.analytics

import ke.pesa.intelligence.core.common.NairobiTime
import ke.pesa.intelligence.core.model.Categories
import ke.pesa.intelligence.core.model.StoredTransaction
import java.time.LocalDate

object CsvExporter {
    private val HEADER = listOf(
        "Date (Africa/Nairobi)", "Reference", "Type", "Direction", "Amount (KES)", "Fee (KES)",
        "Counterparty", "Phone", "Merchant", "Account ref", "Category", "Reported balance (KES)",
        "Source", "Time estimated", "Note",
    )

    fun transactions(txs: List<StoredTransaction>): String {
        val rows = txs.sortedWith(compareBy<StoredTransaction> { it.occurredAt }.thenBy { it.seq }).map { t ->
            listOf(
                NairobiTime.isoOffset(t.occurredAt), t.reference.orEmpty(), t.type.name, t.direction.name,
                t.amount.toPlainString(), t.fee?.toPlainString().orEmpty(),
                t.counterpartyName.orEmpty(), t.counterpartyPhone.orEmpty(), t.merchantName.orEmpty(),
                t.accountRef.orEmpty(), Categories.nameOf(t.categoryId), t.reportedBalance?.toPlainString().orEmpty(),
                t.source.name, if (t.timeEstimated) "yes" else "no", t.note.orEmpty(),
            )
        }
        return (listOf(HEADER) + rows).joinToString("\r\n", postfix = "\r\n") { row -> row.joinToString(",") { escape(it) } }
    }

    /** Quotes fields and neutralises spreadsheet formula injection (=, +, -, @ at the start). */
    fun escape(field: String): String {
        var f = field
        if (f.isNotEmpty() && f[0] in "=+-@\t\r") f = "'$f"
        val needsQuotes = f.any { it == ',' || it == '"' || it == '\n' || it == '\r' }
        return if (needsQuotes) "\"" + f.replace("\"", "\"\"") + "\"" else f
    }
}

/** Plain-text lines for statements and summaries; the Android layer lays them out as PDF. */
object ReportText {
    fun summary(txs: List<StoredTransaction>, from: LocalDate, to: LocalDate, title: String): List<String> {
        val t = Analytics.totalsBetween(txs, from, to)
        val lines = mutableListOf(
            title, "Period: $from to $to (Africa/Nairobi)", "",
            "Money received: ${t.received.format()}",
            "Money sent to people: ${t.sent.format()}",
            "Total expenditure: ${t.expenditure.format()}",
            "Transaction fees: ${t.fees.format()}",
            "Net cash flow: ${t.netCashFlow.format()}",
            "Cash withdrawn: ${t.cashWithdrawn.format()}",
            "Transactions: ${t.transactionCount}", "", "Spending by category:",
        )
        Breakdown.byCategory(txs, from, to).forEach {
            lines += "  ${Categories.nameOf(it.categoryId)}: ${it.total.format()} (${it.percent}%)"
        }
        return lines
    }
}
