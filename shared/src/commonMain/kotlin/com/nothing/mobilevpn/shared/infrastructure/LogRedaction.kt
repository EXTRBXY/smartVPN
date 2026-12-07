package com.nothing.mobilecore.shared.infrastructure

object LogRedaction {
    private val uuidRegex = Regex("([0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12})", RegexOption.IGNORE_CASE)
    private val realityPbkRegex = Regex("pbk=[^&\\s]+", RegexOption.IGNORE_CASE)
    private val realitySidRegex = Regex("sid=[^&\\s]+", RegexOption.IGNORE_CASE)
    private val windowsPathRegex = Regex("[A-Za-z]:\\\\[^\\s\"]+")
    private val unixPathRegex = Regex("/[^\\s\"]+")
    private val shareUserInfoRegex = Regex("(vless|trojan|ss)://[^@\\s]+@")
    private val vmessLinkRegex = Regex("vmess://\\S+")
    private val ssLegacyRegex = Regex("ss://\\S+")
    private val encryptionRegex = Regex("encryption=\\S+")
    private val echRegex = Regex("ech=\\S+")
    private val sessionFileRegex = Regex("sing-box-session-[^\\s\"']+\\.json")

    fun redactForLog(text: String): String =
        text
            .replace(uuidRegex, "[uuid]")
            .replace(shareUserInfoRegex) { "${it.groupValues[1]}://[redacted]@" }
            .replace(vmessLinkRegex, "vmess://[redacted]")
            .replace(ssLegacyRegex, "ss://[redacted]")
            .replace(encryptionRegex, "encryption=[redacted]")
            .replace(echRegex, "ech=[redacted]")
            .replace(realityPbkRegex, "pbk=[redacted]")
            .replace(realitySidRegex, "sid=[redacted]")
            .replace(windowsPathRegex) { path ->
                if (sessionFileRegex.containsMatchIn(path.value)) "[path]" else path.value
            }
            .replace(unixPathRegex) { path ->
                if (sessionFileRegex.containsMatchIn(path.value)) "[path]" else path.value
            }
}
