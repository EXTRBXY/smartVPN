package com.nothing.mobilecore.platform.subscriptions

import com.nothing.mobilecore.shared.domain.VpnError
import com.nothing.mobilecore.shared.domain.VpnException
import com.nothing.mobilecore.shared.application.SubscriptionListParser.MAX_BODY_BYTES
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test
import java.net.SocketTimeoutException
import java.net.UnknownHostException

class SubscriptionFetcherTest {
    private val url = requireNotNull(subscriptionUrl("https://example.test:1443/custom/feed?v=synthetic"))

    @Test
    fun acceptsCustomHttpsPathsPortsAndQueriesOnly() {
        assertEquals("/custom/feed", url.encodedPath)
        assertEquals(1443, url.port)
        assertEquals("v=synthetic", url.encodedQuery)
        assertEquals(
            subscriptionUrl(" https://EXAMPLE.test:443/x "),
            subscriptionUrl("https://example.test/x"),
        )
        for (input in listOf(
            "http://example.test", "https:/example.test", "https://:443/x",
            "https://user@example.test/x", "https://:pass@example.test/x", "https://example.test:",
            "https://example.test:0", "https://example.test:65536", "https://example.test:-1",
            "https://example.test\n/x", "https://example.test\\@other.test",
        )) assertNull(input, subscriptionUrl(input))
    }

    @Test
    fun acceptsPanelPortAndStripsPresentationOnlyWrapping() {
        val raw = "https://example.test:2096/custom/t%23k?key=%23value&x=a%2Bb"
        val expected = requireNotNull(subscriptionUrl(raw))
        assertEquals(2096, expected.port)
        assertEquals("/custom/t%23k", expected.encodedPath)
        assertEquals("key=%23value&x=a%2Bb", expected.encodedQuery)
        assertEquals(expected, subscriptionUrl("$raw#My panel label"))
        assertEquals(expected, subscriptionUrl("\uFEFF \u200B$raw\u200B \uFEFF"))
        assertEquals(expected, subscriptionUrl("\u200B\uFEFF$raw#group name\u2060"))
        assertNull(subscriptionUrl("https://example.test:2096/custom/t\u200Bk?key=value"))
        assertNull(subscriptionUrl("https://example.test:2096/custom/t\nk#name"))
        assertNull(subscriptionUrl("http://example.test:2096/custom#name"))
        assertNull(subscriptionUrl("https://user@example.test:2096/custom#name"))
        assertNull(subscriptionUrl("https://example.test:65536/custom#name"))
    }

    @Test
    fun preservesRawAndAlreadyEscapedPanelPathsInTheRequest() = runBlocking {
        val requestedPaths = mutableListOf<String>()
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            requestedPaths += request.url.encodedPath
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1).message("OK")
                .code(200).body("synthetic".toResponseBody()).build()
        }.build()
        val fetcher = HttpsSubscriptionFetcher(client)
        val paths = listOf("/fake[demo-test['name=abc/key", "/fake%5Bdemo-test%5B'name=abc/key")
        for (path in paths) {
            val parsed = requireNotNull(subscriptionUrl("https://example.test:2096$path?key=%23value"))
            assertEquals(2096, parsed.port)
            assertEquals("key=%23value", parsed.encodedQuery)
            fetcher.fetch(parsed)
        }
        assertEquals(paths, requestedPaths)
    }

    @Test
    fun getsBodyAndAllowedHeadersWithoutSendingHardwareId() = runBlocking {
        val body = "synthetic".encodeToByteArray()
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            assertEquals(url, request.url)
            assertEquals("GET", request.method)
            assertEquals("text/plain, application/octet-stream", request.header("Accept"))
            assertNull(request.header("X-HWID"))
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1).message("OK")
                .code(200).body(body.toResponseBody())
                .header("pRoFiLe-TiTlE", "Synthetic")
                .header("profile-web-page-url", "https://not-visited.test")
                .build()
        }.build()
        val result = HttpsSubscriptionFetcher(client).fetch(url)
        assertArrayEquals(body, result.body)
        assertEquals("Synthetic", result.headers["Profile-Title"])
        assertFalse(result.headers.containsKey("profile-web-page-url"))
    }

    @Test
    fun rejectsRedirectsPartialAndFailedStatus() = runBlocking {
        for (status in listOf(206, 302, 401, 503)) {
            assertEquals(VpnError.SubscriptionHttp, error(HttpsSubscriptionFetcher(client(status))))
        }
    }

    @Test
    fun boundsActualStreamLengthEvenWithoutContentLength() = runBlocking {
        val body = object : ResponseBody() {
            private val bytes = Buffer().write(ByteArray(MAX_BODY_BYTES + 1))
            override fun contentLength() = -1L
            override fun contentType() = null
            override fun source() = bytes
        }
        assertEquals(VpnError.SubscriptionLimit, error(HttpsSubscriptionFetcher(client(200, body))))
    }

    @Test
    fun mapsTimeoutAndIoFailuresToFixedCodes() = runBlocking {
        val timeout = OkHttpClient.Builder().addInterceptor { throw SocketTimeoutException("secret-test-info") }.build()
        val network = OkHttpClient.Builder().addInterceptor { throw UnknownHostException("secret-test-info") }.build()
        assertEquals(VpnError.SubscriptionTimeout, error(HttpsSubscriptionFetcher(timeout)))
        assertEquals(VpnError.SubscriptionNetwork, error(HttpsSubscriptionFetcher(network)))
    }

    private fun client(status: Int, body: ResponseBody = "".toResponseBody()) =
        OkHttpClient.Builder().addInterceptor { chain ->
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
                .code(status).message("synthetic").body(body).build()
        }.build()

    private suspend fun error(fetcher: HttpsSubscriptionFetcher): VpnError {
        val failure = runCatching { fetcher.fetch(url) }.exceptionOrNull() as VpnException
        assertEquals(failure.error.code, failure.message)
        assertNull(failure.cause)
        return failure.error
    }
}
