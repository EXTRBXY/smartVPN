package com.nothing.mobilecore.shared.infrastructure

import com.nothing.mobilecore.shared.domain.MultiplexOptions
import com.nothing.mobilecore.shared.domain.ProfilePolicy
import com.nothing.mobilecore.shared.domain.ProxyProtocol
import com.nothing.mobilecore.shared.domain.TlsExtras
import com.nothing.mobilecore.shared.domain.TransportExtras
import com.nothing.mobilecore.shared.domain.VlessEncryption
import com.nothing.mobilecore.shared.domain.VlessSecurity
import com.nothing.mobilecore.shared.domain.VlessTransport
import com.nothing.mobilecore.shared.domain.XhttpDownload
import com.nothing.mobilecore.shared.domain.XhttpExtra
import com.nothing.mobilecore.shared.domain.XhttpPolicy
import com.nothing.mobilecore.shared.domain.XhttpXmux
import com.nothing.mobilecore.shared.domain.VpnError
import com.nothing.mobilecore.shared.domain.isEffective
import com.nothing.mobilecore.shared.domain.ensure
import com.nothing.mobilecore.shared.domain.vpnFail
import com.nothing.mobilecore.shared.application.SingBoxConfigCompilerPort
import com.nothing.mobilecore.shared.domain.DnsMode
import com.nothing.mobilecore.shared.domain.isIpHost
import com.nothing.mobilecore.shared.domain.normalizeBypassDomains
import com.nothing.mobilecore.shared.domain.VlessProfile
import com.nothing.mobilecore.shared.domain.TunnelPolicy
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject

class SingBoxConfigCompiler : SingBoxConfigCompilerPort {

    /** Без prettyPrint — меньше утечки структуры при дампе файла. */
    private val format = Json { prettyPrint = false }

    override fun compile(profile: VlessProfile, policy: TunnelPolicy): Result<String> = runCatching {
        ProfilePolicy.requireValid(profile)
        val json = buildJsonObject {
            put("log", buildJsonObject { put("level", JsonPrimitive(policy.singBoxLogLevel.wire)) })
            buildDns(policy)?.let { put("dns", it) }
            put("inbounds", buildJsonArray { add(buildTunInbound(policy)) })
            put("outbounds", buildOutbounds(profile))
            put("route", buildRoute(policy))
        }
        format.encodeToString(JsonElement.serializer(), json)
    }

    private fun buildTunInbound(policy: TunnelPolicy): JsonObject =
        buildJsonObject {
            put("type", JsonPrimitive("tun"))
            put("tag", JsonPrimitive("tun-in"))
            put("address", buildJsonArray { add(JsonPrimitive(policy.tunIpv4Cidr)) })
            put("mtu", JsonPrimitive(policy.mtu))
            // Android + libbox: маршруты и DNS приходят в TunOptions для VpnService.Builder (как в SFA).
            put("auto_route", JsonPrimitive(true))
            put("strict_route", JsonPrimitive(true))
            put("stack", JsonPrimitive(policy.tunStack.wire))
        }

    private fun buildOutbounds(profile: VlessProfile): JsonArray = buildJsonArray {
        add(buildProxyOutbound(profile))
        add(buildJsonObject {
            // Expose the proxy as a group so libbox can URL-test the real outbound dialer.
            put("type", JsonPrimitive("selector"))
            put("tag", JsonPrimitive("proxy"))
            put("outbounds", buildJsonArray { add(JsonPrimitive("proxy-node")) })
            put("default", JsonPrimitive("proxy-node"))
        })
        add(buildJsonObject {
            put("type", JsonPrimitive("direct"))
            put("tag", JsonPrimitive("direct"))
        })
        // Устаревший special outbound «block» (удалён в sing-box 1.13) не добавляем: блокировка,
        // если понадобится, делается правилом route с "action": "reject".
    }

    private fun buildProxyOutbound(profile: VlessProfile): JsonObject = buildJsonObject {
        put("tag", JsonPrimitive("proxy-node"))
        put("server", JsonPrimitive(profile.host))
        put("server_port", JsonPrimitive(profile.port))
        putDialer(profile)
        when (profile.protocol) {
            ProxyProtocol.VLESS -> {
                put("type", JsonPrimitive("vless"))
                ensure(profile.uuid.isNotBlank()) { VpnError.ProfileSecretUnavailable }
                put("uuid", JsonPrimitive(profile.uuid))
                if (profile.encryption.isNotBlank() && !profile.encryption.equals(VlessEncryption.NONE.wire, true)) {
                    put("encryption", JsonPrimitive(profile.encryption))
                }
                if (profile.type == VlessTransport.TCP && profile.multiplex?.enabled != true) {
                    profile.flow?.let { put("flow", JsonPrimitive(it)) }
                }
            }
            ProxyProtocol.VMESS -> {
                put("type", JsonPrimitive("vmess"))
                ensure(profile.uuid.isNotBlank()) { VpnError.ProfileSecretUnavailable }
                put("uuid", JsonPrimitive(profile.uuid))
                put("security", JsonPrimitive(profile.vmessSecurity))
                if (profile.alterId != 0) put("alter_id", JsonPrimitive(profile.alterId))
                if (profile.globalPadding) put("global_padding", JsonPrimitive(true))
                if (profile.authenticatedLength) put("authenticated_length", JsonPrimitive(true))
            }
            ProxyProtocol.TROJAN -> {
                put("type", JsonPrimitive("trojan"))
                put("password", JsonPrimitive(profile.password ?: vpnFail(VpnError.ProfileSecretUnavailable)))
            }
            ProxyProtocol.SHADOWSOCKS -> {
                put("type", JsonPrimitive("shadowsocks"))
                put("method", JsonPrimitive(profile.ssMethod ?: vpnFail(VpnError.ProfileSecretUnavailable)))
                put("password", JsonPrimitive(profile.password ?: vpnFail(VpnError.ProfileSecretUnavailable)))
                profile.plugin?.let { put("plugin", JsonPrimitive(it)) }
                profile.pluginOptions?.let { put("plugin_opts", JsonPrimitive(it)) }
                if (profile.udpOverTcp) put("udp_over_tcp", buildJsonObject { put("enabled", JsonPrimitive(true)) })
            }
        }
        if (profile.protocol != ProxyProtocol.SHADOWSOCKS) {
            profile.packetEncoding?.let { put("packet_encoding", JsonPrimitive(it)) }
            if (profile.network.isNotEmpty()) {
                put("network", buildJsonArray { profile.network.forEach { add(JsonPrimitive(it)) } })
            }
            buildTls(profile)?.let { put("tls", it) }
            buildTransport(profile)?.let { put("transport", it) }
        }
        profile.multiplex?.takeIf { it.isEffective() }?.let { put("multiplex", it.toJson()) }
    }

    private fun JsonObjectBuilder.putDialer(profile: VlessProfile) {
        if (profile.tcpFastOpen) put("tcp_fast_open", JsonPrimitive(true))
        profile.connectTimeout?.let { put("connect_timeout", JsonPrimitive(it)) }
    }

    private fun buildTls(profile: VlessProfile): JsonObject? {
        if (profile.security == VlessSecurity.NONE) return null
        val serverName = profile.sni?.ifBlank { null } ?: profile.host
        return buildJsonObject {
            put("enabled", JsonPrimitive(true))
            put("server_name", JsonPrimitive(serverName))
            if (profile.alpn.isNotEmpty()) {
                put("alpn", buildJsonArray { profile.alpn.forEach { add(JsonPrimitive(it)) } })
            }
            putUtls(profile.security, profile.fingerprint)
            putTlsExtras(profile.tlsExtras)
            if (profile.security == VlessSecurity.REALITY) {
                putReality(profile.realityPublicKey, profile.realityShortId, profile.tlsExtras.realityMlkem)
            }
        }
    }

    private fun JsonObjectBuilder.putUtls(security: VlessSecurity, fingerprint: String?) {
        val name = fingerprint?.takeIf { it.isNotBlank() }
        if (security != VlessSecurity.REALITY && name == null) return
        put("utls", buildJsonObject {
            put("enabled", JsonPrimitive(true))
            name?.let { put("fingerprint", JsonPrimitive(it)) }
        })
    }

    private fun JsonObjectBuilder.putReality(publicKey: String?, shortId: String?, mlkem: Boolean) {
        val key = publicKey?.takeIf { it.isNotBlank() } ?: vpnFail(VpnError.ProfileRealityIncomplete)
        put("reality", buildJsonObject {
            put("enabled", JsonPrimitive(true))
            put("public_key", JsonPrimitive(key))
            shortId?.takeIf { it.isNotBlank() }?.let { put("short_id", JsonPrimitive(it)) }
            if (mlkem) put("support_x25519mlkem768", JsonPrimitive(true))
        })
    }

    private fun JsonObjectBuilder.putTlsExtras(extras: TlsExtras) {
        if (extras.insecure) put("insecure", JsonPrimitive(true))
        if (extras.disableSni) put("disable_sni", JsonPrimitive(true))
        extras.minVersion?.let { put("min_version", JsonPrimitive(it)) }
        extras.maxVersion?.let { put("max_version", JsonPrimitive(it)) }
        if (extras.cipherSuites.isNotEmpty()) put("cipher_suites", jsonStringArray(extras.cipherSuites))
        if (extras.curvePreferences.isNotEmpty()) put("curve_preferences", jsonStringArray(extras.curvePreferences))
        if (extras.certificate.isNotEmpty()) put("certificate", jsonStringArray(extras.certificate))
        extras.certificatePath?.let { put("certificate_path", JsonPrimitive(it)) }
        if (extras.certificatePins.isNotEmpty()) put("certificate_public_key_sha256", jsonStringArray(extras.certificatePins))
        if (extras.clientCertificate.isNotEmpty()) put("client_certificate", jsonStringArray(extras.clientCertificate))
        extras.clientCertificatePath?.let { put("client_certificate_path", JsonPrimitive(it)) }
        if (extras.clientKey.isNotEmpty()) put("client_key", jsonStringArray(extras.clientKey))
        extras.clientKeyPath?.let { put("client_key_path", JsonPrimitive(it)) }
        if (extras.fragment) put("fragment", JsonPrimitive(true))
        extras.fragmentFallbackDelay?.let { put("fragment_fallback_delay", JsonPrimitive(it)) }
        if (extras.recordFragment) put("record_fragment", JsonPrimitive(true))
        extras.spoof?.let { put("spoof", JsonPrimitive(it)) }
        extras.spoofMethod?.let { put("spoof_method", JsonPrimitive(it)) }
        extras.handshakeTimeout?.let { put("handshake_timeout", JsonPrimitive(it)) }
        // Строка ech из ссылки (echConfig) в JSON не пишется: с блоком ech ядро на uTLS
        // сбрасывает соединение (common/tls/utls_client.go, SetECHConfigList).
        if (!extras.echConfigPath.isNullOrBlank() || !extras.echQueryServerName.isNullOrBlank()) {
            put("ech", buildJsonObject {
                put("enabled", JsonPrimitive(true))
                extras.echConfigPath?.let { put("config_path", JsonPrimitive(it)) }
                extras.echQueryServerName?.let { put("query_server_name", JsonPrimitive(it)) }
            })
        }
    }

    private fun jsonStringArray(values: List<String>) = buildJsonArray { values.forEach { add(JsonPrimitive(it)) } }

    private fun buildTransport(profile: VlessProfile): JsonObject? {
        val extras = profile.transportExtras
        return when (profile.type) {
            VlessTransport.TCP -> null
            VlessTransport.WS -> wsTransport("ws", profile.wsPath, profile.wsHost, extras)
            VlessTransport.HTTPUPGRADE -> wsTransport("httpupgrade", profile.wsPath, profile.wsHost, extras)
            VlessTransport.HTTP -> buildJsonObject {
                put("type", JsonPrimitive("http"))
                val hosts = extras.httpHosts.ifEmpty { listOfNotNull(profile.wsHost) }
                if (hosts.isNotEmpty()) put("host", jsonStringArray(hosts))
                put("path", JsonPrimitive(profile.wsPath ?: "/"))
                extras.httpMethod?.let { put("method", JsonPrimitive(it)) }
                if (extras.httpHeaders.isNotEmpty()) {
                    put("headers", buildJsonObject { extras.httpHeaders.forEach { (name, value) -> put(name, JsonPrimitive(value)) } })
                }
                extras.idleTimeout?.let { put("idle_timeout", JsonPrimitive(it)) }
                extras.pingTimeout?.let { put("ping_timeout", JsonPrimitive(it)) }
            }
            VlessTransport.GRPC -> buildJsonObject {
                put("type", JsonPrimitive("grpc"))
                put("service_name", JsonPrimitive(profile.grpcServiceName ?: "default"))
                extras.idleTimeout?.let { put("idle_timeout", JsonPrimitive(it)) }
                extras.pingTimeout?.let { put("ping_timeout", JsonPrimitive(it)) }
                if (extras.grpcPermitWithoutStream) put("permit_without_stream", JsonPrimitive(true))
            }
            VlessTransport.QUIC -> buildJsonObject { put("type", JsonPrimitive("quic")) }
            VlessTransport.KCP -> buildJsonObject {
                put("type", JsonPrimitive("mkcp"))
                extras.kcpMtu?.let { put("mtu", JsonPrimitive(it)) }
                extras.kcpTti?.let { put("tti", JsonPrimitive(it)) }
                extras.kcpUplink?.let { put("uplink_capacity", JsonPrimitive(it)) }
                extras.kcpDownlink?.let { put("downlink_capacity", JsonPrimitive(it)) }
                if (extras.kcpCongestion) put("congestion", JsonPrimitive(true))
                extras.kcpReadBuffer?.let { put("read_buffer_size", JsonPrimitive(it)) }
                extras.kcpWriteBuffer?.let { put("write_buffer_size", JsonPrimitive(it)) }
                extras.kcpHeader?.let { put("header_type", JsonPrimitive(it)) }
                extras.kcpSeed?.let { put("seed", JsonPrimitive(it)) }
            }
            VlessTransport.XHTTP -> buildXhttpTransport(profile)
        }
    }

    private fun wsTransport(type: String, path: String?, host: String?, extras: TransportExtras): JsonObject = buildJsonObject {
        put("type", JsonPrimitive(type))
        put("path", JsonPrimitive(path ?: "/"))
        val headers = buildMap {
            host?.let { put("Host", it) }
            if (type == "ws") putAll(extras.httpHeaders)
        }
        if (headers.isNotEmpty()) put("headers", buildJsonObject { headers.forEach { (name, value) -> put(name, JsonPrimitive(value)) } })
        if (type == "ws") {
            extras.wsEarlyData?.let { put("max_early_data", JsonPrimitive(it)) }
            extras.wsEarlyDataHeader?.let { put("early_data_header_name", JsonPrimitive(it)) }
        }
    }

    private fun buildXhttpTransport(profile: VlessProfile): JsonObject {
        XhttpPolicy.requireValid(profile)
        val extra = profile.xhttpExtra
        return buildJsonObject {
            put("type", JsonPrimitive("xhttp"))
            put("mode", JsonPrimitive(profile.xhttpMode.wire))
            put("path", JsonPrimitive(profile.xhttpPath?.takeIf { it.isNotBlank() } ?: XhttpPolicy.DEFAULT_PATH))
            profile.xhttpHost?.takeIf { it.isNotBlank() }?.let { put("host", JsonPrimitive(it)) }
            put("x_padding_bytes", JsonPrimitive(extra?.xPaddingBytes ?: XhttpPolicy.DEFAULT_PADDING))
            extra?.let { putXhttpExtra(it) }
        }
    }

    private fun JsonObjectBuilder.putXhttpExtra(extra: XhttpExtra) {
        extra.headers?.takeIf { it.isNotEmpty() }?.let { headers ->
            put("headers", buildJsonObject { headers.forEach { (name, value) -> put(name, JsonPrimitive(value)) } })
        }
        extra.xPaddingObfsMode?.let { put("x_padding_obfs_mode", JsonPrimitive(it)) }
        extra.xPaddingKey?.let { put("x_padding_key", JsonPrimitive(it)) }
        extra.xPaddingHeader?.let { put("x_padding_header", JsonPrimitive(it)) }
        extra.xPaddingPlacement?.let { put("x_padding_placement", JsonPrimitive(it)) }
        extra.xPaddingMethod?.let { put("x_padding_method", JsonPrimitive(it)) }
        extra.uplinkHTTPMethod?.let { put("uplink_http_method", JsonPrimitive(it)) }
        extra.sessionPlacement?.let { put("session_placement", JsonPrimitive(it)) }
        extra.sessionKey?.let { put("session_key", JsonPrimitive(it)) }
        extra.seqPlacement?.let { put("seq_placement", JsonPrimitive(it)) }
        extra.seqKey?.let { put("seq_key", JsonPrimitive(it)) }
        extra.uplinkDataPlacement?.let { put("uplink_data_placement", JsonPrimitive(it)) }
        extra.uplinkDataKey?.let { put("uplink_data_key", JsonPrimitive(it)) }
        extra.uplinkChunkSize?.let { put("uplink_chunk_size", JsonPrimitive(it)) }
        extra.noGRPCHeader?.let { put("no_grpc_header", JsonPrimitive(it)) }
        extra.scMaxEachPostBytes?.let { put("sc_max_each_post_bytes", JsonPrimitive(it)) }
        extra.scMinPostsIntervalMs?.let { put("sc_min_posts_interval_ms", JsonPrimitive(it)) }
        extra.sessionIdTable?.let { put("session_id_table", JsonPrimitive(it)) }
        extra.sessionIdLength?.let { put("session_id_length", JsonPrimitive(it)) }
        extra.congestionController?.let { put("congestion_controller", JsonPrimitive(it)) }
        extra.cwnd?.let { put("cwnd", JsonPrimitive(it)) }
        extra.xmux?.takeIf { it != XhttpXmux() }?.let { put("xmux", it.toSingBoxJson()) }
        extra.download?.let { put("download", it.toJson()) }
    }

    private fun XhttpDownload.toJson(): JsonObject = buildJsonObject {
        server?.let { put("server", JsonPrimitive(it)) }
        serverPort?.let { put("server_port", JsonPrimitive(it)) }
        detour?.let { put("detour", JsonPrimitive(it)) }
        if (security != VlessSecurity.NONE) {
            put("tls", buildJsonObject {
                put("enabled", JsonPrimitive(true))
                put("server_name", JsonPrimitive(sni ?: server ?: ""))
                if (alpn.isNotEmpty()) put("alpn", jsonStringArray(alpn))
                if (insecure) put("insecure", JsonPrimitive(true))
                putUtls(security, fingerprint)
                if (security == VlessSecurity.REALITY) putReality(realityPublicKey, realityShortId, realityMlkem)
            })
        }
        put("x_padding_bytes", JsonPrimitive(stream?.xPaddingBytes ?: XhttpPolicy.DEFAULT_PADDING))
        stream?.let { putXhttpExtra(it.copy(download = null)) }
    }

    private fun MultiplexOptions.toJson(): JsonObject = buildJsonObject {
        put("enabled", JsonPrimitive(enabled))
        protocol?.let { put("protocol", JsonPrimitive(it)) }
        maxConnections?.let { put("max_connections", JsonPrimitive(it)) }
        minStreams?.let { put("min_streams", JsonPrimitive(it)) }
        maxStreams?.let { put("max_streams", JsonPrimitive(it)) }
        if (padding) put("padding", JsonPrimitive(true))
        if (brutalEnabled || brutalUpMbps != null || brutalDownMbps != null) {
            put("brutal", buildJsonObject {
                put("enabled", JsonPrimitive(brutalEnabled))
                brutalUpMbps?.let { put("up_mbps", JsonPrimitive(it)) }
                brutalDownMbps?.let { put("down_mbps", JsonPrimitive(it)) }
            })
        }
    }

    private fun XhttpXmux.toSingBoxJson(): JsonObject = buildJsonObject {
        maxConcurrency?.let { put("max_concurrency", JsonPrimitive(it)) }
        maxConnections?.let { put("max_connections", JsonPrimitive(it)) }
        cMaxReuseTimes?.let { put("c_max_reuse_times", JsonPrimitive(it)) }
        hMaxRequestTimes?.let { put("h_max_request_times", JsonPrimitive(it)) }
        hMaxReusableSecs?.let { put("h_max_reusable_secs", JsonPrimitive(it)) }
        hKeepAlivePeriod?.let { put("h_keep_alive_period", JsonPrimitive(it)) }
    }

    private fun buildDns(policy: TunnelPolicy): JsonObject? =
        when (policy.dnsMode) {
            DnsMode.DOH -> buildJsonObject {
                put("final", JsonPrimitive("doh"))
                put("reverse_mapping", JsonPrimitive(true))
                val directSuffixes = localDnsSuffixes(policy)
                if (directSuffixes.isNotEmpty() || policy.systemDnsPackageNames.isNotEmpty()) {
                    put("rules", buildJsonArray {
                        if (directSuffixes.isNotEmpty()) {
                            add(buildJsonObject {
                                put("domain_suffix", jsonStringArray(directSuffixes))
                                put("action", JsonPrimitive("route"))
                                put("server", JsonPrimitive("local"))
                            })
                        }
                        if (policy.systemDnsPackageNames.isNotEmpty()) {
                            add(buildJsonObject {
                                put("package_name", buildJsonArray {
                                    policy.systemDnsPackageNames.forEach { add(JsonPrimitive(it)) }
                                })
                                put("action", JsonPrimitive("route"))
                                put("server", JsonPrimitive("local"))
                            })
                        }
                    })
                }
                put("servers", buildJsonArray {
                    add(buildLocalDnsServer())
                    add(buildJsonObject {
                        put("type", JsonPrimitive("https"))
                        put("tag", JsonPrimitive("doh"))
                        val dohHost = policy.dohServer.trim()
                        put("server", JsonPrimitive(dohHost))
                        put("server_port", JsonPrimitive(443))
                        put("path", JsonPrimitive(policy.dohPath))
                        policy.dohSni?.let { sni ->
                            put("tls", buildJsonObject {
                                put("enabled", JsonPrimitive(true))
                                put("server_name", JsonPrimitive(sni))
                            })
                        }
                        if (!isIpHost(dohHost)) {
                            put("domain_resolver", JsonPrimitive("local"))
                        }
                    })
                })
            }
            DnsMode.SYSTEM -> buildJsonObject {
                put("final", JsonPrimitive("local"))
                put("reverse_mapping", JsonPrimitive(true))
                put("servers", buildJsonArray { add(buildLocalDnsServer()) })
            }
        }

    /**
     * Суффиксы на локальный DNS: сначала [TunnelPolicy.localDnsDomains], затем домены обхода
     * без повторов. Системный DNS это правило не получает — там резолвер и так local.
     */
    private fun localDnsSuffixes(policy: TunnelPolicy): List<String> {
        val local = policy.localDnsDomains.map { it.trim().trimStart('.') }.filter { it.isNotEmpty() }
        return (local + normalizeBypassDomains(policy.bypassDomains)).distinct()
    }

    private fun buildLocalDnsServer(): JsonObject = buildJsonObject {
        put("type", JsonPrimitive("local"))
        put("tag", JsonPrimitive("local"))
        put("prefer_go", JsonPrimitive(false))
    }

    private fun buildRoute(policy: TunnelPolicy): JsonObject {
        // option/rule.go DomainSuffix; action sniff — option/rule_action.go RouteActionSniff
        // (sniffer и timeout не пишем: ядро берёт снифферы по умолчанию, включая QUIC).
        // Исходящий direct уже есть. action bypass не используем: он не уводит сниффнутый домен в direct.
        val bypass = normalizeBypassDomains(policy.bypassDomains)
        val rules = buildJsonArray {
            if (bypass.isNotEmpty()) {
                add(buildJsonObject { put("action", JsonPrimitive("sniff")) })
            }
            add(
                buildJsonObject {
                    put("port", buildJsonArray { add(JsonPrimitive(53)) })
                    put("action", JsonPrimitive("hijack-dns"))
                },
            )
            if (bypass.isNotEmpty()) {
                add(
                    buildJsonObject {
                        put("domain_suffix", jsonStringArray(bypass))
                        put("action", JsonPrimitive("route"))
                        put("outbound", JsonPrimitive("direct"))
                    },
                )
            }
        }
        return buildJsonObject {
            put("final", JsonPrimitive("proxy"))
            put("auto_detect_interface", JsonPrimitive(true))
            put("rules", rules)
        }
    }
}
