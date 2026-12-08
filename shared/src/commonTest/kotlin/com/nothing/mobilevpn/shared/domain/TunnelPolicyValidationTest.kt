package com.nothing.mobilecore.shared.domain

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class TunnelPolicyValidationTest {
    @Test
    fun validate_acceptsDefaultPolicy() {
        val result = TunnelPolicy().validate()
        assertTrue(result.isSuccess)
    }

    @Test
    fun validate_rejectsEmptyPerAppAllowedList() {
        val result = TunnelPolicy(routingMode = RoutingMode.PER_APP_ALLOWED, includedPackageNames = emptyList()).validate()
        assertFalse(result.isSuccess)
    }

    @Test
    fun validate_rejectsInvalidDoHPath() {
        val result = TunnelPolicy(dnsMode = DnsMode.DOH, dohPath = "dns-query").validate()
        assertFalse(result.isSuccess)
    }

    @Test
    fun validate_acceptsValidDoHCustomPolicy() {
        val result = TunnelPolicy(
            dnsMode = DnsMode.DOH,
            dohServer = "dns.google",
            dohPath = "/dns-query",
            dohSni = "dns.google",
        ).validate()
        assertTrue(result.isSuccess)
    }

    @Test
    fun validate_rejectsInvalidDoHHost() {
        val result = TunnelPolicy(
            dnsMode = DnsMode.DOH,
            dohServer = "https://dns.google",
            dohPath = "/dns-query",
        ).validate()
        assertFalse(result.isSuccess)
    }

    @Test
    fun validate_rejectsIpDoHWithoutSni() {
        val result = TunnelPolicy(
            dnsMode = DnsMode.DOH,
            dohServer = "1.1.1.1",
            dohPath = "/dns-query",
            dohSni = null,
        ).validate()
        assertFalse(result.isSuccess)
    }

    @Test
    fun validate_acceptsIpDoHWithSni() {
        val result = TunnelPolicy(
            dnsMode = DnsMode.DOH,
            dohServer = "1.1.1.1",
            dohPath = "/dns-query",
            dohSni = "cloudflare-dns.com",
        ).validate()
        assertTrue(result.isSuccess)
    }

    @Test
    fun validate_rejectsOutOfRangeIpv4Cidr() {
        assertFalse(TunnelPolicy(tunIpv4Cidr = "999.18.0.1/30").validate().isSuccess)
        assertFalse(TunnelPolicy(tunIpv4Cidr = "198.18.0.1/33").validate().isSuccess)
    }

    @Test
    fun validate_rejectsInvalidNumericDohHost() {
        val result = TunnelPolicy(
            dnsMode = DnsMode.DOH,
            dohServer = "999.1.1.1",
            dohSni = "example.com",
        ).validate()
        assertFalse(result.isSuccess)
    }

    @Test
    fun legacyExcludedList_isMovedToExcludedPackages() {
        val legacy = TunnelPolicy(routingMode = RoutingMode.PER_APP_EXCLUDED, includedPackageNames = listOf("a.b"))
        val split = legacy.splitLegacyPackageList()
        assertTrue(split.includedPackageNames.isEmpty())
        assertTrue(split.excludedPackageNames == listOf("a.b"))
    }

    @Test
    fun legacyAllowedList_staysIncluded() {
        val legacy = TunnelPolicy(routingMode = RoutingMode.PER_APP_ALLOWED, includedPackageNames = listOf("a.b"))
        assertTrue(legacy.splitLegacyPackageList() == legacy)
    }

    @Test
    fun activePackages_followMode() {
        val policy = TunnelPolicy(includedPackageNames = listOf("in"), excludedPackageNames = listOf("out"))
        assertTrue(policy.activePackageNames.isEmpty())
        assertTrue(policy.copy(routingMode = RoutingMode.PER_APP_ALLOWED).activePackageNames == listOf("in"))
        assertTrue(policy.copy(routingMode = RoutingMode.PER_APP_EXCLUDED).activePackageNames == listOf("out"))
    }

    @Test
    fun validate_excludedModeAllowsEmptyListButAllowedModeDoesNot() {
        assertTrue(TunnelPolicy(routingMode = RoutingMode.PER_APP_EXCLUDED).validate().isSuccess)
        assertFalse(TunnelPolicy(routingMode = RoutingMode.PER_APP_ALLOWED, excludedPackageNames = listOf("x")).validate().isSuccess)
    }

    @Test
    fun normalizeBypassDomains_trimsPrefixAndKeepsFirstOccurrence() {
        assertEquals(
            listOf("Example.com", "example.com", "b.com"),
            normalizeBypassDomains(
                listOf("  *.Example.com ", ".example.com", "", "   ", "*.", ".", "example.com", "b.com", "*.b.com"),
            ),
        )
    }

    @Test
    fun validate_allowsEmptyBypassListAndNormalizedWildcard() {
        assertTrue(TunnelPolicy(bypassDomains = emptyList()).validate().isSuccess)
        assertTrue(TunnelPolicy(bypassDomains = listOf("*.Example.com", " .example.com ")).validate().isSuccess)
        assertTrue(TunnelPolicy(bypassDomains = List(128) { "d$it.example" }).validate().isSuccess)
        assertTrue(TunnelPolicy(bypassDomains = listOf("a".repeat(253))).validate().isSuccess)
    }

    @Test
    fun validate_rejectsBlankGarbageIpAndTooManyBypassDomains() {
        assertEquals(VpnError.InvalidBypassDomain, errorOf(listOf("")))
        assertEquals(VpnError.InvalidBypassDomain, errorOf(listOf("   ")))
        assertEquals(VpnError.InvalidBypassDomain, errorOf(listOf(".")))
        assertEquals(VpnError.InvalidBypassDomain, errorOf(listOf("*.")))
        assertEquals(VpnError.InvalidBypassDomain, errorOf(listOf("*.*.example.com")))
        assertEquals(VpnError.InvalidBypassDomain, errorOf(listOf("bad domain")))
        assertEquals(VpnError.InvalidBypassDomain, errorOf(listOf("ex_ample.com")))
        assertEquals(VpnError.InvalidBypassDomain, errorOf(listOf("1.2.3.4")))
        assertEquals(VpnError.InvalidBypassDomain, errorOf(listOf("*.8.8.8.8")))
        assertEquals(VpnError.InvalidBypassDomain, errorOf(listOf("a".repeat(254))))
        assertEquals(VpnError.TooManyBypassDomains, errorOf(List(129) { "d$it.example" }))
    }

    private fun errorOf(domains: List<String>): VpnError? =
        TunnelPolicy(bypassDomains = domains).validate().exceptionOrNull()?.toVpnError()
}
