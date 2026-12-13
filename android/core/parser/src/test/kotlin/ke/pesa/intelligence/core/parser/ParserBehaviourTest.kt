package ke.pesa.intelligence.core.parser

import ke.pesa.intelligence.core.model.Confidence
import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ParserBehaviourTest {
    private val parser = DefaultMpesaParser()
    private val now = Instant.parse("2026-12-13T12:58:00Z")

    private fun sms(body: String, sender: String = "MPESA") = IncomingSms(sender, body, now)

    private val received =
        "SLA1B2C3D4 Confirmed.You have received Ksh1,500.00 from JOHN KAMAU 0712000111 on 13/12/26 at 3:58 PM New M-PESA balance is Ksh3,200.50."

    @Test fun versionIsPublished() {
        assertEquals(DefaultMpesaParser.VERSION, parser.version)
        assertTrue(parser.version.isNotBlank())
    }

    @Test fun parsingIsDeterministic() {
        assertEquals(parser.parse(sms(received)), parser.parse(sms(received)))
    }

    @Test fun receiveTimeIsNeverUsedAsTransactionTime() {
        val result = parser.parse(sms("SLA1B2C3D4 Confirmed. Ksh50.00 paid to SAMPLE KIOSK. on 99/99/26 at 1:00 PM."))
        val parsed = assertIs<ParseResult.Parsed>(result)
        assertNull(parsed.transaction.occurredAt)
        assertEquals(Confidence.LOW, parsed.confidence)
    }

    @Test fun missingFieldsStayNullRatherThanInvented() {
        val parsed = assertIs<ParseResult.Parsed>(parser.parse(sms(received)))
        assertNull(parsed.transaction.fee)
        assertNull(parsed.transaction.till)
        assertNull(parsed.transaction.paybill)
        assertNull(parsed.transaction.fulizaAmount)
    }

    @Test fun unrecognizedReasonDoesNotLeakMessageContents() {
        val result = parser.parse(sms("SLJ1B2C3D4 Confirmed. Something new about 0712000111 and Ksh10.00"))
        val reason = assertIs<ParseResult.Unrecognized>(result).reason
        assertFalse(reason.contains("0712000111"))
        assertFalse(reason.contains("SLJ1B2C3D4"))
    }

    @Test fun emptyAndGarbageInputIsNotMpesa() {
        assertEquals(ParseResult.NotMpesa, parser.parse(sms("")))
        assertEquals(ParseResult.NotMpesa, parser.parse(sms("   \n  ")))
        assertEquals(ParseResult.NotMpesa, parser.parse(sms("Confirmed")))
    }

    @Test fun veryLongInputDoesNotHang() {
        val long = "SLA1B2C3D4 Confirmed. " + "Ksh1 ".repeat(20_000)
        val started = System.nanoTime()
        parser.parse(sms(long))
        assertTrue((System.nanoTime() - started) / 1_000_000 < 2_000, "parser too slow on long input")
    }

    // ---- deduplication ----

    @Test fun sameTransactionGivesSameKeyRegardlessOfReceiveTime() {
        val a = assertIs<ParseResult.Parsed>(parser.parse(IncomingSms("MPESA", received, now)))
        val b = assertIs<ParseResult.Parsed>(parser.parse(IncomingSms("MPESA", received, now.plusSeconds(3600))))
        assertEquals(Dedup.keyFor(a.transaction), Dedup.keyFor(b.transaction))
        assertEquals("SLA1B2C3D4", Dedup.keyFor(a.transaction).reference)
    }

    @Test fun phoneFormatDoesNotChangeFingerprint() {
        val local = assertIs<ParseResult.Parsed>(parser.parse(sms(received)))
        val intl = assertIs<ParseResult.Parsed>(parser.parse(sms(received.replace("0712000111", "+254712000111"))))
        assertEquals(Dedup.keyFor(local.transaction).fingerprint, Dedup.keyFor(intl.transaction).fingerprint)
    }

    @Test fun differentTransactionsGetDifferentFingerprints() {
        val a = assertIs<ParseResult.Parsed>(parser.parse(sms(received)))
        val b = assertIs<ParseResult.Parsed>(parser.parse(sms(received.replace("1,500.00", "1,501.00"))))
        assertNotEquals(Dedup.keyFor(a.transaction).fingerprint, Dedup.keyFor(b.transaction).fingerprint)
    }

    @Test fun messageFingerprintIgnoresWhitespaceAndReceiveTimeButNotContent() {
        val a = Dedup.messageFingerprint(IncomingSms("MPESA", "hello   world", now))
        val b = Dedup.messageFingerprint(IncomingSms("mpesa ", " hello world\n", now.plusSeconds(60)))
        val c = Dedup.messageFingerprint(IncomingSms("MPESA", "hello there", now))
        assertEquals(a, b)
        assertNotEquals(a, c)
        assertEquals(64, a.length)
    }

    // ---- reversals ----

    @Test fun reversalLinksToOriginalReference() {
        val body = "SLG1B2C3D4 Confirmed. Reversal of transaction SLB1B2C3D4 has been successfully reversed on 13/12/26 at 5:00 PM and Ksh1,500.00 is credited to your M-PESA account. New M-PESA balance is Ksh3,200.50."
        val parsed = assertIs<ParseResult.Parsed>(parser.parse(sms(body)))
        assertEquals("SLB1B2C3D4", parsed.transaction.originalReference)
        assertNotEquals(parsed.transaction.reference, parsed.transaction.originalReference)
    }
}
