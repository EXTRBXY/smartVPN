package com.nothing.mobilecore.platform.subscriptions

import com.nothing.mobilecore.shared.domain.VpnError
import com.nothing.mobilecore.shared.domain.VpnException
import com.nothing.mobilecore.shared.domain.vpnFail
import com.nothing.mobilecore.shared.application.SubscriptionListParser.MAX_BODY_BYTES
import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okio.Buffer
import java.io.IOException
import java.io.InterruptedIOException
import java.net.URI
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

private const val HTTPS_PREFIX = "https://"
private val malformedEscape = Regex("%(?![0-9a-fA-F]{2})")

internal fun trimSubscriptionInput(input: String): String =
    input.trim { it.isWhitespace() || it in '\u200B'..'\u200D' || it == '\u2060' || it == '\uFEFF' }

internal fun subscriptionUrl(input: String): HttpUrl? {
    val cleaned = trimSubscriptionInput(input)
    if (cleaned.any(Char::isISOControl)) return null
    val text = cleaned.substringBefore('#').takeIf { it.length in 1..8192 } ?: return null
    if (!text.startsWith(HTTPS_PREFIX, ignoreCase = true) ||
        text.any { it.isWhitespace() || it.category == CharCategory.FORMAT || it == '\\' } ||
        malformedEscape.containsMatchIn(text)
    ) return null

    // URI строго проверяет хост и порт. Путь 3x-ui может содержать незакодированные скобки.
    val authority = text.substring(HTTPS_PREFIX.length).substringBefore('/').substringBefore('?')
    val uri = runCatching { URI(HTTPS_PREFIX + authority).parseServerAuthority() }.getOrNull() ?: return null
    if (uri.host.isNullOrBlank() || uri.rawUserInfo != null || authority.endsWith(':') ||
        (uri.port != -1 && uri.port !in 1..65535)
    ) return null
    return text.toHttpUrlOrNull()
}

internal data class SubscriptionResponse(val body: ByteArray, val headers: Map<String, String>)

internal fun interface SubscriptionFetcher {
    suspend fun fetch(url: HttpUrl): SubscriptionResponse
}

internal class HttpsSubscriptionFetcher(
    private val calls: Call.Factory = OkHttpClient.Builder()
        .followRedirects(false)
        .followSslRedirects(false)
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .callTimeout(30, TimeUnit.SECONDS)
        .build(),
) : SubscriptionFetcher {

    override suspend fun fetch(url: HttpUrl): SubscriptionResponse = suspendCancellableCoroutine { continuation ->
        val request = Request.Builder().url(url)
            .header("Accept", "text/plain, application/octet-stream")
            .header("User-Agent", "NothingMobileVPN")
            .get()
            .build()
        val call = calls.newCall(request)
        continuation.invokeOnCancellation { call.cancel() }
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                continuation.resumeWithException(networkError(e))
            }

            override fun onResponse(call: Call, response: Response) {
                val result = runCatching { response.use(::readResponse) }
                result.fold(
                    onSuccess = { continuation.resume(it) },
                    onFailure = {
                        continuation.resumeWithException(
                            if (it is VpnException) it else networkError(it),
                        )
                    },
                )
            }
        })
    }

    private fun readResponse(response: Response): SubscriptionResponse {
        if (response.code != 200) vpnFail(VpnError.SubscriptionHttp)
        val body = response.body
        val contentType = body.contentType()?.subtype.orEmpty()
        if ("html" in contentType || "json" in contentType || "yaml" in contentType) {
            vpnFail(VpnError.SubscriptionContent)
        }
        if (body.contentLength() > MAX_BODY_BYTES) vpnFail(VpnError.SubscriptionLimit)

        val source = body.source()
        val buffer = Buffer()
        while (buffer.size <= MAX_BODY_BYTES) {
            val toRead = minOf(8192L, MAX_BODY_BYTES + 1L - buffer.size)
            if (source.read(buffer, toRead) == -1L) break
        }
        if (buffer.size > MAX_BODY_BYTES) vpnFail(VpnError.SubscriptionLimit)
        val headers = listOf("Profile-Title", "Profile-Update-Interval", "Subscription-Userinfo")
            .mapNotNull { name -> response.header(name)?.let { name to it } }.toMap()
        return SubscriptionResponse(buffer.readByteArray(), headers)
    }

    private fun networkError(error: Throwable) = VpnException(
        if (error is InterruptedIOException) VpnError.SubscriptionTimeout else VpnError.SubscriptionNetwork,
    )
}
