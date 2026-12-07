package com.nothing.mobilecore.shared.domain

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ProfileEditDecisionsTest {
    @Test
    fun hostSync_onlyWhenSniOrTransportHostMatchedPrevious() {
        assertEquals(HostSync(sni = true, transportHost = false), ProfileEditDecisions.hostSync("example.com", "example.com", "cdn.example"))
        assertEquals(HostSync(sni = false, transportHost = false), ProfileEditDecisions.hostSync("example.com", "  ", null))
        assertEquals(HostSync(sni = false, transportHost = false), ProfileEditDecisions.hostSync("", "example.com", "example.com"))
    }

    @Test
    fun tlsOff_noticesFilledTlsFields() {
        val empty = VlessProfile(id = "a", name = "n", uuid = "12345678-1234-4123-8123-123456789abc", host = "example.com", port = 443)
        assertFalse(ProfileEditDecisions.tlsOffDropsSettings(empty))
        assertTrue(ProfileEditDecisions.tlsOffDropsSettings(empty.copy(sni = "example.com")))
        assertTrue(ProfileEditDecisions.tlsOffDropsSettings(empty.copy(tlsExtras = TlsExtras(realityMlkem = true))))
    }

    @Test
    fun shadowsocks_resetsTransportOnlyWhenNeeded() {
        val ws = VlessProfile(
            id = "a",
            name = "n",
            uuid = "12345678-1234-4123-8123-123456789abc",
            host = "example.com",
            port = 443,
            type = VlessTransport.WS,
            security = VlessSecurity.TLS,
        )
        assertTrue(ProfileEditDecisions.shadowsocksDropsTransport(ws))
        val adapted = ProfileEditDecisions.forShadowsocks(ws)
        assertEquals(ProxyProtocol.SHADOWSOCKS, adapted.protocol)
        assertEquals(VlessTransport.TCP, adapted.type)
        assertEquals(VlessSecurity.NONE, adapted.security)
        assertFalse(ProfileEditDecisions.shadowsocksDropsTransport(adapted))
        assertEquals(ProfilePolicy.defaultShadowsocksMethod, adapted.ssMethod)
        assertEquals("chacha20-ietf", ProfileEditDecisions.forShadowsocks(adapted.copy(ssMethod = "chacha20-ietf")).ssMethod)
    }

    @Test
    fun download_clearsOnlyWhenNothingRemains() {
        val filled = XhttpDownload(
            server = "dl.example",
            sni = "dl.example",
            security = VlessSecurity.REALITY,
            realityPublicKey = "A".repeat(43),
            realityShortId = "ab",
        )
        val withoutServer = ProfileEditDecisions.clearedDownload(filled.copy(server = null))
        assertEquals("dl.example", withoutServer?.sni)
        assertEquals(VlessSecurity.REALITY, withoutServer?.security)
        assertEquals(filled.realityPublicKey, withoutServer?.realityPublicKey)
        assertNull(ProfileEditDecisions.clearedDownload(XhttpDownload()))
    }

    @Test
    fun serverCheck_rejectsBlankAndOutOfRange() {
        assertEquals(443, ProfileEditDecisions.serverCheckPort(" 443 "))
        assertNull(ProfileEditDecisions.serverCheckPort(""))
        assertNull(ProfileEditDecisions.serverCheckPort("abc"))
        assertNull(ProfileEditDecisions.serverCheckPort("0"))
    }

    @Test
    fun rawJson_locksOnlyXhttp() {
        assertTrue(ProfileEditDecisions.rawJsonLocksFields(true, VlessTransport.XHTTP))
        assertFalse(ProfileEditDecisions.rawJsonLocksFields(false, VlessTransport.XHTTP))
        assertFalse(ProfileEditDecisions.rawJsonLocksFields(true, VlessTransport.WS))
    }

    @Test
    fun customEncryption_isStoredOnlyWhenComplete() {
        val partial = "mlkem768x25519plus."
        val complete = "mlkem768x25519plus.native.0rtt.example"
        assertEquals("none", ProfileEditDecisions.appliedEncryption(true, partial, "none"))
        assertEquals("none", ProfileEditDecisions.appliedEncryption(true, "", "none"))
        assertEquals(complete, ProfileEditDecisions.appliedEncryption(true, complete, "none"))
        assertEquals("none", ProfileEditDecisions.appliedEncryption(false, complete, complete))
    }

    @Test
    fun findIssue_pointsAtMethodPaddingAndXmux() {
        val shadowsocks = VlessProfile(
            id = "a",
            name = "n",
            uuid = "",
            host = "example.com",
            port = 443,
            protocol = ProxyProtocol.SHADOWSOCKS,
            type = VlessTransport.TCP,
            security = VlessSecurity.NONE,
            password = "secret",
            ssMethod = "",
        )
        val method = ProfilePolicy.findIssue(shadowsocks)
        assertEquals(VpnError.ProfileOptionsInvalid, method?.error)
        assertEquals(ProfileCheck.SsMethod, method?.field)

        val padding = shadowsocks.copy(
            protocol = ProxyProtocol.VLESS,
            uuid = "12345678-1234-4123-8123-123456789abc",
            security = VlessSecurity.TLS,
            type = VlessTransport.XHTTP,
            password = null,
            ssMethod = null,
            xhttpExtra = XhttpExtra(xPaddingBytes = "0"),
        )
        assertEquals(ProfileCheck.XhttpPadding, ProfilePolicy.findIssue(padding)?.field)

        val xmux = padding.copy(
            xhttpExtra = XhttpExtra(xmux = XhttpXmux(maxConnections = "nope")),
        )
        assertEquals(ProfileCheck.XmuxConnections, ProfilePolicy.findIssue(xmux)?.field)

        val both = padding.copy(
            xhttpExtra = XhttpExtra(xmux = XhttpXmux(maxConcurrency = "2", maxConnections = "3")),
        )
        val conflict = ProfilePolicy.findIssue(both)
        assertEquals(ProfileCheck.XmuxConnections, conflict?.field)
        assertEquals(setOf(ProfileCheck.XmuxConcurrency, ProfileCheck.XmuxConnections), conflict?.fields)
    }

    @Test
    fun streamOne_ignoresEmptyDownloadAndBlocksFilled() {
        val base = VlessProfile(
            id = "a",
            name = "n",
            uuid = "12345678-1234-4123-8123-123456789abc",
            host = "example.com",
            port = 443,
            type = VlessTransport.XHTTP,
            xhttpMode = XhttpMode.STREAM_ONE,
            xhttpExtra = XhttpExtra(download = XhttpDownload()),
        )
        assertNull(ProfilePolicy.findIssue(base))
        val filled = base.copy(xhttpExtra = XhttpExtra(download = XhttpDownload(server = "dl.example")))
        val issue = ProfilePolicy.findIssue(filled)
        assertEquals(VpnError.XhttpInvalid, issue?.error)
        assertEquals(ProfileCheck.DownloadBlocked, issue?.field)
        assertTrue(issue?.fields?.contains(ProfileCheck.DownloadBlocked) == true)
    }

    @Test
    fun resyncForm_followsChangedSourceAndKeepsUnfinishedText() {
        val before = VlessProfile(
            id = "a",
            name = "n",
            uuid = "12345678-1234-4123-8123-123456789abc",
            host = "example.com",
            port = 443,
        )
        val texts = FormTexts("0443", "abc", "nope", "", "15", "partial", true)
        val same = ProfileEditDecisions.formSource(before)
        assertEquals(texts, ProfileEditDecisions.resyncForm(texts, same, same))

        val portChanged = before.copy(port = 8443)
        val afterPort = ProfileEditDecisions.resyncForm(texts, same, ProfileEditDecisions.formSource(portChanged))
        assertEquals("8443", afterPort.port)
        assertEquals("abc", afterPort.downloadPort)
        assertEquals("nope", afterPort.kcpMtu)
        assertEquals("partial", afterPort.encryption)
        assertTrue(afterPort.encryptionCustom)

        val opened = before.copy(
            xhttpExtra = XhttpExtra(xmux = XhttpXmux.coreDefaults(), download = XhttpDownload(serverPort = 8443)),
        )
        val afterOpen = ProfileEditDecisions.resyncForm(texts, same, ProfileEditDecisions.formSource(opened))
        assertEquals("8443", afterOpen.downloadPort)
        assertEquals("", afterOpen.keepAlive)

        val closed = ProfileEditDecisions.resyncForm(
            afterOpen.copy(keepAlive = "abc", downloadPort = "12"),
            ProfileEditDecisions.formSource(opened),
            same,
        )
        assertEquals("", closed.downloadPort)
        assertEquals("", closed.keepAlive)

        val custom = "mlkem768x25519plus.native.0rtt.example"
        val encrypted = ProfileEditDecisions.resyncForm(
            texts,
            same,
            ProfileEditDecisions.formSource(before.copy(encryption = custom)),
        )
        assertEquals(custom, encrypted.encryption)
        assertTrue(encrypted.encryptionCustom)
        val cleared = ProfileEditDecisions.resyncForm(
            encrypted,
            ProfileEditDecisions.formSource(before.copy(encryption = custom)),
            same,
        )
        assertEquals("", cleared.encryption)
        assertFalse(cleared.encryptionCustom)
    }

    @Test
    fun muxClearsFlow_onlyWhenBothSet() {
        assertFalse(ProfileEditDecisions.muxClearsFlow(false, "xtls-rprx-vision"))
        assertFalse(ProfileEditDecisions.muxClearsFlow(true, " "))
        assertTrue(ProfileEditDecisions.muxClearsFlow(true, "xtls-rprx-vision"))
    }
}
