package com.nothing.mobilecore.shared.infrastructure

import com.nothing.mobilecore.shared.domain.VpnError
import com.nothing.mobilecore.shared.domain.ensure
import com.nothing.mobilecore.shared.domain.vpnFail
import okio.ByteString.Companion.decodeBase64

internal object LinkCodec {
    data class QueryBag(
        val values: Map<String, String>,
        val conflicts: List<String>,
    )

    data class Authority(
        val userInfo: String,
        val host: String,
        val port: Int,
        val query: String?,
        val fragment: String?,
    )

    fun decodeUrl(value: String): String {
        val out = StringBuilder()
        var index = 0
        while (index < value.length) {
            when {
                value[index] == '+' -> {
                    out.append(' ')
                    index++
                }
                value[index] == '%' && index + 2 < value.length -> {
                    val bytes = mutableListOf<Byte>()
                    while (index + 2 < value.length && value[index] == '%') {
                        val hex = value.substring(index + 1, index + 3).toIntOrNull(16) ?: break
                        bytes.add(hex.toByte())
                        index += 3
                    }
                    if (bytes.isNotEmpty()) out.append(bytes.toByteArray().decodeToString()) else {
                        out.append(value[index])
                        index++
                    }
                }
                else -> {
                    out.append(value[index])
                    index++
                }
            }
        }
        return out.toString()
    }

    fun encode(value: String): String = buildString {
        value.encodeToByteArray().forEach { byte ->
            val unsigned = byte.toInt() and 0xff
            val safe = unsigned in 'a'.code..'z'.code || unsigned in 'A'.code..'Z'.code ||
                unsigned in '0'.code..'9'.code || unsigned == '-'.code || unsigned == '_'.code ||
                unsigned == '.'.code || unsigned == '~'.code
            if (safe) append(unsigned.toChar()) else append('%').append(unsigned.toString(16).uppercase().padStart(2, '0'))
        }
    }

    /** Последнее непустое значение побеждает. Пустые пропускаются. Разные непустые дают конфликт по имени ключа. */
    fun parseQuery(query: String?): QueryBag {
        if (query.isNullOrBlank()) return QueryBag(emptyMap(), emptyList())
        val grouped = linkedMapOf<String, MutableList<String>>()
        for (part in query.trimStart('?').split('&')) {
            if (part.isEmpty()) continue
            val idx = part.indexOf('=')
            val key = decodeUrl(if (idx < 0) part else part.substring(0, idx))
            val raw = if (idx < 0) "" else decodeUrl(part.substring(idx + 1))
            grouped.getOrPut(key) { mutableListOf() }.add(raw)
        }
        val values = linkedMapOf<String, String>()
        val conflicts = mutableListOf<String>()
        for ((key, items) in grouped) {
            val present = items.map { it.trim() }.filter { it.isNotEmpty() }
            if (present.isEmpty()) continue
            if (present.distinct().size > 1) conflicts += key
            values[key] = present.last()
        }
        return QueryBag(values, conflicts)
    }

    fun authority(link: String, scheme: String): Authority {
        val trimmed = link.trim()
        val prefix = "$scheme://"
        ensure(trimmed.startsWith(prefix, ignoreCase = true)) { VpnError.LinkInvalid }
        val restWithFragment = trimmed.substring(prefix.length)
        val fragmentIdx = restWithFragment.indexOf('#')
        val beforeFrag = if (fragmentIdx >= 0) restWithFragment.substring(0, fragmentIdx) else restWithFragment
        val fragment = if (fragmentIdx >= 0) restWithFragment.substring(fragmentIdx + 1) else null
        val queryIdx = beforeFrag.indexOf('?')
        val authorityAndPath = if (queryIdx >= 0) beforeFrag.substring(0, queryIdx) else beforeFrag
        val query = if (queryIdx >= 0) beforeFrag.substring(queryIdx + 1) else null
        val at = authorityAndPath.lastIndexOf('@')
        ensure(at > 0) { VpnError.LinkInvalid }
        val userInfo = decodeUrl(authorityAndPath.substring(0, at))
        val hostPort = authorityAndPath.substring(at + 1)
        val (host, port) = splitHostPort(hostPort)
        return Authority(userInfo, host, port, query, fragment)
    }

    fun splitHostPort(hostPort: String): Pair<String, Int> {
        val host: String
        val portText: String
        if (hostPort.startsWith('[')) {
            val end = hostPort.indexOf(']')
            ensure(end > 0) { VpnError.LinkInvalidHostOrPort }
            host = hostPort.substring(1, end)
            val after = hostPort.substring(end + 1)
            portText = if (after.startsWith(':')) after.drop(1) else ""
        } else {
            val colon = hostPort.lastIndexOf(':')
            if (colon > 0) {
                host = hostPort.substring(0, colon)
                portText = hostPort.substring(colon + 1)
            } else {
                host = hostPort
                portText = ""
            }
        }
        val port = portText.toIntOrNull() ?: vpnFail(VpnError.LinkInvalidHostOrPort)
        ensure(host.isNotBlank() && port in 1..65535) { VpnError.LinkInvalidHostOrPort }
        return host to port
    }

    fun sanitizeName(name: String, fallback: String): String {
        val trimmed = name.trim()
        val chosen = trimmed.ifEmpty { fallback }
        return if (chosen.length > 64) chosen.substring(0, 64) else chosen
    }

    fun bracketHost(host: String): String =
        if (':' in host && !host.startsWith('[')) "[$host]" else host

    /** Одна попытка base64 или base64url. Пустая строка и мусор — null. */
    fun decodeBase64Utf8(value: String): String? {
        val cleaned = value.trim().replace("\n", "").replace("\r", "").replace('-', '+').replace('_', '/')
        if (cleaned.isEmpty()) return null
        val padded = when (cleaned.length % 4) {
            2 -> "$cleaned=="
            3 -> "$cleaned="
            0 -> cleaned
            else -> return null
        }
        return padded.decodeBase64()?.utf8()
    }
}
