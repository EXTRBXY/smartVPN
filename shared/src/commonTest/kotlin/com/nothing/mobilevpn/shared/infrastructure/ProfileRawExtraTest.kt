package com.nothing.mobilecore.shared.infrastructure

import com.nothing.mobilecore.shared.domain.VlessProfile
import com.nothing.mobilecore.shared.domain.VlessSecurity
import com.nothing.mobilecore.shared.domain.VlessTransport
import com.nothing.mobilecore.shared.domain.VpnException
import com.nothing.mobilecore.shared.domain.XhttpDownload
import com.nothing.mobilecore.shared.domain.XhttpExtra
import com.nothing.mobilecore.shared.domain.XhttpXmux
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse

class ProfileRawExtraTest {
    @Test
    fun showApply_roundTripsDownloadReality() {
        val key = "A".repeat(43)
        val profile = VlessProfile(
            id = "test",
            name = "n",
            uuid = "12345678-1234-4123-8123-123456789abc",
            host = "example.com",
            port = 443,
            type = VlessTransport.XHTTP,
            xhttpExtra = XhttpExtra(
                xPaddingBytes = "100-200",
                download = XhttpDownload(
                    server = "dl.example",
                    serverPort = 8443,
                    security = VlessSecurity.REALITY,
                    sni = "dl.example",
                    realityPublicKey = key,
                    realityShortId = "ab",
                    realityMlkem = true,
                    stream = XhttpExtra(xPaddingBytes = "10-20"),
                ),
            ),
        )
        val shown = ProfileRawExtra.show(profile)
        assertFalse(shown.contains("realityPublicKey"))
        assertFalse(shown.contains("serverPort"))
        val applied = ProfileRawExtra.apply(profile.copy(xhttpExtra = null), shown)
        assertEquals("100-200", applied.xhttpExtra?.xPaddingBytes)
        val download = applied.xhttpExtra?.download
        assertEquals("dl.example", download?.server)
        assertEquals(8443, download?.serverPort)
        assertEquals(VlessSecurity.REALITY, download?.security)
        assertEquals(key, download?.realityPublicKey)
        assertEquals("ab", download?.realityShortId)
        assertEquals(true, download?.realityMlkem)
        assertEquals("10-20", download?.stream?.xPaddingBytes)
    }

    @Test
    fun showApply_roundTripsXmuxAndObjectPadding() {
        val raw = """{"xPaddingBytes":{"from":100,"to":200},"xmux":{"maxConnections":"3","hMaxRequestTimes":"600-900","hKeepAlivePeriod":15}}"""
        val applied = ProfileRawExtra.apply(profile(), raw)
        assertEquals("100-200", applied.xhttpExtra?.xPaddingBytes)
        assertEquals(XhttpXmux(maxConnections = "3", hMaxRequestTimes = "600-900", hKeepAlivePeriod = 15), applied.xhttpExtra?.xmux)
        val again = ProfileRawExtra.apply(applied.copy(xhttpExtra = null), ProfileRawExtra.show(applied))
        assertEquals(applied.xhttpExtra?.xPaddingBytes, again.xhttpExtra?.xPaddingBytes)
        assertEquals(applied.xhttpExtra?.xmux, again.xhttpExtra?.xmux)
    }

    @Test
    fun apply_rejectsInvalidJson() {
        assertFailsWith<VpnException> { ProfileRawExtra.apply(profile(), "{") }
    }

    private fun profile() = VlessProfile(
        id = "test",
        name = "n",
        uuid = "12345678-1234-4123-8123-123456789abc",
        host = "example.com",
        port = 443,
        type = VlessTransport.XHTTP,
    )
}
