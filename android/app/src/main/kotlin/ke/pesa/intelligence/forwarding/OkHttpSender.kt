package ke.pesa.intelligence.forwarding

import ke.pesa.intelligence.core.webhook.HttpResult
import ke.pesa.intelligence.core.webhook.HttpSender
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.net.SocketTimeoutException
import java.util.concurrent.TimeUnit

/**
 * Sends webhook POSTs. Redirects are never followed (a redirected POST could leak the body or
 * credentials to another host) and response bodies are never read or logged.
 */
class OkHttpSender : HttpSender {
    private val client = OkHttpClient.Builder()
        .followRedirects(false)
        .followSslRedirects(false)
        .retryOnConnectionFailure(false)
        .build()

    override fun post(url: String, headers: Map<String, String>, body: String, timeoutMillis: Long): HttpResult {
        return try {
            val request = Request.Builder().url(url).post(body.toRequestBody("application/json; charset=utf-8".toMediaType())).apply {
                headers.forEach { (k, v) -> if (!k.equals("Content-Type", true)) header(k, v) }
            }.build()
            val call = client.newBuilder().callTimeout(timeoutMillis, TimeUnit.MILLISECONDS).build().newCall(request)
            call.execute().use { HttpResult.Response(it.code) }
        } catch (e: SocketTimeoutException) {
            HttpResult.Failure(timeout = true, message = "Timed out")
        } catch (e: IOException) {
            // Message only; never include the URL (it may contain a token in the query string).
            HttpResult.Failure(timeout = e.message?.contains("timeout", true) == true, message = e.javaClass.simpleName)
        } catch (e: IllegalArgumentException) {
            HttpResult.Failure(timeout = false, message = "Invalid request")
        }
    }
}
