package ke.pesa.intelligence.core.webhook

import ke.pesa.intelligence.core.common.Money
import ke.pesa.intelligence.core.model.Direction
import ke.pesa.intelligence.core.model.StoredTransaction
import ke.pesa.intelligence.core.model.TxSource
import ke.pesa.intelligence.core.model.TxType
import java.time.Duration
import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

private val NOW = Instant.parse("2026-12-13T13:00:00Z")

private fun sampleTx(type: TxType = TxType.SEND_MONEY_REGISTERED) = StoredTransaction(
    id = "tx-1", source = TxSource.SMS, seq = 1, reference = "SLB1B2C3D4", type = type, direction = Direction.OUT,
    amount = Money(150000), fee = Money(2300), occurredAt = Instant.parse("2026-12-13T12:58:00Z"),
    counterpartyName = "MARY WANJIKU", counterpartyPhone = "0722000222", reportedBalance = Money(170050), categoryId = "family",
)

private fun config() = WebhookConfig(id = "wh1", name = "Test", url = "https://example.com/hook")

class JsonTest {
    @Test fun writesEscapedValidJson() {
        val s = Json.write(jsonObject("a" to JStr("he said \"hi\"\n\\ \u0001"), "n" to JNum("1.50"), "b" to JBool(true), "z" to JNull, "arr" to JArr(listOf(JStr("x")))))
        assertTrue(Json.isValid(s), s)
        assertTrue(s.contains("\\\"hi\\\""))
        assertTrue(s.contains("\\u0001"))
    }

    @Test fun validatorAcceptsAndRejectsCorrectly() {
        listOf("{}", "[]", "{\"a\":[1,2.5e3,-0,true,null,\"x\"]}", " 7 ").forEach { assertTrue(Json.isValid(it), it) }
        listOf("", "{", "{\"a\":}", "{'a':1}", "[1,]", "{\"a\":1,}", "01", "\"abc", "{\"a\":1} x", "nul").forEach { assertFalse(Json.isValid(it), it) }
    }
}

class UrlPolicyTest {
    private fun ok(url: String, local: Boolean = false) = UrlPolicy.validate(url, local) == UrlPolicy.Result.Ok

    @Test fun httpsIsAccepted() = assertTrue(ok("https://example.com/hook?x=1"))

    @Test fun remoteHttpIsRejectedEvenWithTheLocalFlag() {
        assertFalse(ok("http://example.com/hook"))
        assertFalse(ok("http://example.com/hook", local = true))
    }

    @Test fun localHttpNeedsExplicitOptIn() {
        assertFalse(ok("http://192.168.1.10:8000/hook"))
        listOf("http://192.168.1.10:8000/hook", "http://localhost:8000", "http://10.0.2.2:8000/x", "http://172.16.0.5/x", "http://127.0.0.1/x").forEach { assertTrue(ok(it, true), it) }
        assertFalse(ok("http://172.32.0.5/x", true))
        assertFalse(ok("http://8.8.8.8/x", true))
    }

    @Test fun otherSchemesAndCredentialsInUrlAreRejected() {
        assertFalse(ok("ftp://example.com"))
        assertFalse(ok("javascript:alert(1)"))
        assertFalse(ok("https://user:pass@example.com/"))
        assertFalse(ok(""))
        assertFalse(ok("not a url"))
    }

    @Test fun redactDropsQueryStrings() {
        assertEquals("https://x.com/a", UrlPolicy.redact("https://x.com/a?token=SECRET#frag"))
    }
}

class PayloadTest {
    @Test fun standardPayloadIsValidJsonWithTheContractFields() {
        val body = PayloadBuilder.build(sampleTx(), config(), "dev-1", "evt-1", NOW)
        assertTrue(Json.isValid(body), body)
        listOf("\"schema_version\":\"1.0\"", "\"event\":\"transaction.created\"", "\"reference\":\"SLB1B2C3D4\"", "\"type\":\"SEND_MONEY_REGISTERED\"",
            "\"value\":\"1500.00\"", "\"value\":\"23.00\"", "\"occurred_at\":\"2026-12-13T15:58:00+03:00\"", "\"category\":\"Family and friends\"").forEach {
            assertTrue(body.contains(it), "missing $it in $body")
        }
    }

    @Test fun phoneNumbersAreMaskedByDefaultAndFullOnlyOnOptIn() {
        assertTrue(PayloadBuilder.build(sampleTx(), config(), "d", "e", NOW).contains("0722***222"))
        assertFalse(PayloadBuilder.build(sampleTx(), config(), "d", "e", NOW).contains("0722000222"))
        assertTrue(PayloadBuilder.build(sampleTx(), config().copy(sendFullPhoneNumbers = true), "d", "e", NOW).contains("0722000222"))
    }

    @Test fun rawMessageIsNeverSentUnlessOptedIn() {
        val raw = "SLB1B2C3D4 Confirmed. SECRET-RAW-TEXT"
        assertFalse(PayloadBuilder.build(sampleTx(), config(), "d", "e", NOW, raw).contains("SECRET-RAW-TEXT"))
        val optedIn = PayloadBuilder.build(sampleTx(), config().copy(includeRawMessage = true), "d", "e", NOW, raw)
        assertTrue(optedIn.contains("SECRET-RAW-TEXT"))
        assertTrue(Json.isValid(optedIn))
    }

    @Test fun nullFieldsStayNullAndSpecialCharactersAreEscaped() {
        val tx = sampleTx().copy(fee = null, counterpartyPhone = null, counterpartyName = "A \"QUOTE\" \\ NAME", reference = null)
        val body = PayloadBuilder.build(tx, config(), "d", "e", NOW)
        assertTrue(Json.isValid(body), body)
        assertTrue(body.contains("\"fee\":null"))
        assertTrue(body.contains("\"reference\":null"))
    }

    @Test fun templatePayloadIsFilledAndJsonEscaped() {
        val cfg = config().copy(payloadFormat = PayloadFormat.TEMPLATE, template = "{\"text\":\"{{type}} KES {{amount}} to {{counterparty_name}}\",\"ref\":\"{{reference}}\"}")
        val body = PayloadBuilder.build(sampleTx().copy(counterpartyName = "A \"B\""), cfg, "d", "e", NOW)
        assertTrue(Json.isValid(body), body)
        assertTrue(body.contains("SEND_MONEY_REGISTERED KES 1500.00 to A \\\"B\\\""))
    }

    @Test fun templateCannotLeakRawMessageWithoutOptIn() {
        val cfg = config().copy(payloadFormat = PayloadFormat.TEMPLATE, template = "{\"raw\":\"{{raw_message}}\"}")
        assertEquals("{\"raw\":\"\"}", PayloadBuilder.build(sampleTx(), cfg, "d", "e", NOW, "SECRET"))
    }

    @Test fun templateValidation() {
        assertNull(PayloadBuilder.validateTemplate("{\"a\":\"{{amount}}\"}"))
        assertEquals("Unknown field {{nope}}", PayloadBuilder.validateTemplate("{\"a\":\"{{nope}}\"}"))
        assertTrue(PayloadBuilder.validateTemplate("{\"a\":{{amount}}")!!.contains("not valid JSON"))
        assertFailsWith<IllegalArgumentException> { PayloadBuilder.applyTemplate("{{nope}}", emptyMap()) }
    }
}

class SigningAndFilterTest {
    @Test fun signatureMatchesIndependentHmacSha256() {
        // Expected value computed with Python hmac: key=topsecret, msg="1700000000.{\"a\":1}"
        assertEquals("6a939b0c71853d606167625a15168ee9188c6a511c773ef4f42d307f3849e50f", Signer.sign("topsecret", 1700000000, "{\"a\":1}"))
    }

    @Test fun signatureChangesWithBodySecretAndTime() {
        val base = Signer.sign("s", 1, "b")
        assertNotEquals(base, Signer.sign("s", 1, "b2"))
        assertNotEquals(base, Signer.sign("s2", 1, "b"))
        assertNotEquals(base, Signer.sign("s", 2, "b"))
    }

    @Test fun idempotencyKeyIsStablePerEndpointAndTransaction() {
        assertEquals(Idempotency.key("w", "t"), Idempotency.key("w", "t"))
        assertNotEquals(Idempotency.key("w", "t"), Idempotency.key("w2", "t"))
        assertNotEquals(Idempotency.key("w", "t"), Idempotency.key("w", "t2"))
        assertTrue(Regex("[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}").matches(Idempotency.key("w", "t")))
    }

    @Test fun typeAndCategoryFiltersAndDisabledEndpoints() {
        val tx = sampleTx()
        assertTrue(Filters.shouldForward(tx, config()))
        assertTrue(Filters.shouldForward(tx, config().copy(types = setOf(TxType.SEND_MONEY_REGISTERED))))
        assertFalse(Filters.shouldForward(tx, config().copy(types = setOf(TxType.MONEY_RECEIVED))))
        assertTrue(Filters.shouldForward(tx, config().copy(categories = setOf("family"))))
        assertFalse(Filters.shouldForward(tx, config().copy(categories = setOf("food"))))
        assertFalse(Filters.shouldForward(tx, config().copy(enabled = false)))
    }

    @Test fun toStringNeverContainsSecrets() {
        val c = config().copy(url = "https://x.com/h?token=URLSECRET", authToken = "TOKENSECRET", signingSecret = "SIGNSECRET", customHeaders = mapOf("X-K" to "HEADERSECRET"))
        val s = c.toString()
        listOf("URLSECRET", "TOKENSECRET", "SIGNSECRET", "HEADERSECRET").forEach { assertFalse(s.contains(it), s) }
    }
}

class DeliveryTest {
    private class Recorder(private val results: MutableList<HttpResult>) : HttpSender {
        val calls = mutableListOf<Triple<String, Map<String, String>, String>>()
        override fun post(url: String, headers: Map<String, String>, body: String, timeoutMillis: Long): HttpResult {
            calls += Triple(url, headers, body)
            return results.removeAt(0)
        }
    }

    private fun item(attempts: Int = 0) = OutboxItem("o1", "wh1", "tx-1", Idempotency.key("wh1", "tx-1"), "{\"a\":1}", attempts)
    private fun send(r: HttpResult, attempts: Int = 0, cfg: WebhookConfig = config()) =
        DeliveryProcessor.attempt(item(attempts), cfg, Recorder(mutableListOf(r)), NOW)

    @Test fun success2xxIsDelivered() {
        val o = assertIs<DeliveryOutcome.Delivered>(send(HttpResult.Response(204)))
        assertEquals(1, o.attemptNumber)
    }

    @Test fun serverErrorsTimeoutsAndNetworkFailuresAreRetriedWithBackoff() {
        val r500 = assertIs<DeliveryOutcome.Retry>(send(HttpResult.Response(503)))
        assertEquals(FailureClass.SERVER_ERROR, r500.failure)
        assertEquals(NOW.plus(Duration.ofSeconds(30)), r500.nextAttemptAt)
        assertEquals(FailureClass.TIMEOUT, assertIs<DeliveryOutcome.Retry>(send(HttpResult.Failure(true, "timeout"))).failure)
        assertEquals(FailureClass.NETWORK, assertIs<DeliveryOutcome.Retry>(send(HttpResult.Failure(false, "no route"))).failure)
        assertEquals(FailureClass.RATE_LIMITED, assertIs<DeliveryOutcome.Retry>(send(HttpResult.Response(429))).failure)
        assertEquals(FailureClass.TIMEOUT, assertIs<DeliveryOutcome.Retry>(send(HttpResult.Response(408))).failure)
    }

    @Test fun backoffDoublesAndIsCapped() {
        val p = RetryPolicy(jitter = 0.0)
        assertEquals(Duration.ofSeconds(30), p.delayAfter(1))
        assertEquals(Duration.ofSeconds(60), p.delayAfter(2))
        assertEquals(Duration.ofSeconds(120), p.delayAfter(3))
        assertEquals(Duration.ofHours(6), p.delayAfter(30))
        assertEquals(Duration.ofHours(6), p.delayAfter(1000))
    }

    @Test fun jitterStaysWithinBounds() {
        val p = RetryPolicy(jitter = 0.2)
        val low = p.delayAfter(3, random = 0.0).toMillis()
        val high = p.delayAfter(3, random = 1.0).toMillis()
        assertTrue(low >= 120_000 * 0.8 - 1 && high <= 120_000 * 1.2 + 1, "$low $high")
    }

    @Test fun clientErrorsAndRedirectsAreDeadWithoutRetry() {
        assertEquals(FailureClass.CLIENT_ERROR, assertIs<DeliveryOutcome.Dead>(send(HttpResult.Response(400))).failure)
        assertEquals(FailureClass.CLIENT_ERROR, assertIs<DeliveryOutcome.Dead>(send(HttpResult.Response(401))).failure)
        assertEquals(FailureClass.CLIENT_ERROR, assertIs<DeliveryOutcome.Dead>(send(HttpResult.Response(404))).failure)
        assertEquals(FailureClass.REDIRECT, assertIs<DeliveryOutcome.Dead>(send(HttpResult.Response(302))).failure)
    }

    @Test fun givesUpAfterMaxAttemptsButKeepsTheRecordAsDead() {
        val cfg = config().copy(maxAttempts = 3)
        assertIs<DeliveryOutcome.Retry>(send(HttpResult.Response(500), attempts = 1, cfg = cfg))
        val dead = assertIs<DeliveryOutcome.Dead>(send(HttpResult.Response(500), attempts = 2, cfg = cfg))
        assertEquals(3, dead.attemptNumber)
        assertTrue(dead.reason.contains("3 attempts"))
    }

    @Test fun insecureUrlIsNeverContacted() {
        val rec = Recorder(mutableListOf())
        val o = DeliveryProcessor.attempt(item(), config().copy(url = "http://example.com/h"), rec, NOW)
        assertEquals(FailureClass.INVALID_CONFIG, assertIs<DeliveryOutcome.Dead>(o).failure)
        assertTrue(rec.calls.isEmpty())
    }

    @Test fun requestCarriesIdempotencyKeyAuthAndSignature() {
        val cfg = config().copy(authType = AuthType.BEARER, authToken = "TOK", signingSecret = "sec", customHeaders = mapOf("X-Env" to "prod"))
        val rec = Recorder(mutableListOf(HttpResult.Response(200)))
        DeliveryProcessor.attempt(item(), cfg, rec, NOW)
        val (url, h, body) = rec.calls.single()
        assertEquals("https://example.com/hook", url)
        assertEquals(item().idempotencyKey, h["Idempotency-Key"])
        assertEquals("Bearer TOK", h["Authorization"])
        assertEquals("prod", h["X-Env"])
        assertEquals(NOW.epochSecond.toString(), h["X-Pesa-Timestamp"])
        assertEquals("sha256=" + Signer.sign("sec", NOW.epochSecond, body), h["X-Pesa-Signature"])
    }

    @Test fun customHeaderAuthUsesTheConfiguredName() {
        val cfg = config().copy(authType = AuthType.CUSTOM_HEADER, authHeaderName = "X-Api-Key", authToken = "K")
        assertEquals("K", DeliveryProcessor.headers(item(), cfg, NOW)["X-Api-Key"])
    }

    @Test fun headerInjectionAndReservedHeadersAreDropped() {
        val cfg = config().copy(customHeaders = mapOf("X-Good" to "ok", "X-Bad\r\nInjected" to "v", "X-Val" to "a\r\nEvil: 1", "Idempotency-Key" to "forged", "Host" to "evil.com"))
        val h = DeliveryProcessor.headers(item(), cfg, NOW)
        assertEquals("ok", h["X-Good"])
        assertFalse(h.keys.any { it.contains("Bad") || it.contains("Injected") })
        assertFalse(h.containsKey("X-Val"))
        assertEquals(item().idempotencyKey, h["Idempotency-Key"])
        assertFalse(h.containsKey("Host"))
    }

    @Test fun unsignedWhenNoSecret() {
        assertFalse(DeliveryProcessor.headers(item(), config(), NOW).containsKey("X-Pesa-Signature"))
    }
}
