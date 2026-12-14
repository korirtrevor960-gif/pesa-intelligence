package ke.pesa.intelligence.export

import android.content.Context
import android.content.Intent
import android.graphics.Paint
import android.graphics.pdf.PdfDocument
import androidx.core.content.FileProvider
import ke.pesa.intelligence.core.analytics.CsvExporter
import ke.pesa.intelligence.core.analytics.ReportText
import ke.pesa.intelligence.core.model.StoredTransaction
import java.io.File
import java.time.LocalDate

/** Writes files into the app cache and hands them to the Android share sheet. Nothing is uploaded by the app. */
object Exporter {
    fun csv(context: Context, txs: List<StoredTransaction>): Intent =
        share(context, write(context, "transactions.csv", CsvExporter.transactions(txs).toByteArray(Charsets.UTF_8)), "text/csv")

    fun pdf(context: Context, txs: List<StoredTransaction>, from: LocalDate, to: LocalDate, title: String): Intent {
        val lines = ReportText.summary(txs, from, to, title)
        val doc = PdfDocument()
        val paint = Paint().apply { textSize = 11f }
        val bold = Paint().apply { textSize = 14f; isFakeBoldText = true }
        val pageW = 595; val pageH = 842; val margin = 40; val lineH = 16
        var pageNo = 1
        var page = doc.startPage(PdfDocument.PageInfo.Builder(pageW, pageH, pageNo).create())
        var y = margin + 10
        lines.forEachIndexed { i, line ->
            if (y > pageH - margin) {
                doc.finishPage(page); pageNo++
                page = doc.startPage(PdfDocument.PageInfo.Builder(pageW, pageH, pageNo).create()); y = margin + 10
            }
            page.canvas.drawText(line.take(90), margin.toFloat(), y.toFloat(), if (i == 0) bold else paint)
            y += if (i == 0) lineH + 6 else lineH
        }
        doc.finishPage(page)
        val file = File(dir(context), "summary.pdf")
        file.outputStream().use { doc.writeTo(it) }
        doc.close()
        return share(context, file, "application/pdf")
    }

    private fun dir(context: Context) = File(context.cacheDir, "exports").apply { mkdirs() }
    private fun write(context: Context, name: String, bytes: ByteArray) = File(dir(context), name).also { it.writeBytes(bytes) }

    private fun share(context: Context, file: File, mime: String): Intent {
        val uri = FileProvider.getUriForFile(context, context.packageName + ".files", file)
        return Intent.createChooser(
            Intent(Intent.ACTION_SEND).apply {
                type = mime; putExtra(Intent.EXTRA_STREAM, uri); addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            },
            "Share",
        )
    }
}
