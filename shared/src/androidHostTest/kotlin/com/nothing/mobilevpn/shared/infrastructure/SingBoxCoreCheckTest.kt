package com.nothing.mobilecore.shared.infrastructure

import com.nothing.mobilecore.shared.domain.DnsMode
import com.nothing.mobilecore.shared.domain.MultiplexOptions
import com.nothing.mobilecore.shared.domain.TransportExtras
import com.nothing.mobilecore.shared.domain.TunnelPolicy
import com.nothing.mobilecore.shared.domain.VlessProfile
import com.nothing.mobilecore.shared.domain.VlessSecurity
import com.nothing.mobilecore.shared.domain.VlessTransport
import com.nothing.mobilecore.shared.domain.XhttpDownload
import com.nothing.mobilecore.shared.domain.XhttpExtra
import com.nothing.mobilecore.shared.domain.XhttpMode
import com.nothing.mobilecore.shared.domain.XhttpXmux
import java.io.File
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.fail
import org.junit.Assume

/**
 * Прогон `go run -tags with_utls,with_quic,with_gvisor ./cmd/sing-box check` по собранным фикстурам.
 * Нет `go` или дерева форка — тест пропускается. В CI форка нет, поэтому там проверка не запускается.
 * Если оба есть и `sing-box check` не принимает конфиг, тест падает.
 */
class SingBoxCoreCheckTest {
    @Test
    fun compiledFixtures_passSingBoxCheck() {
        val root = singBoxRoot()
        if (root == null || !goAvailable()) {
            Assume.assumeTrue("нет каталога _deps/sing-box или команды go", false)
            return
        }
        val policy = TunnelPolicy(tunIpv4Cidr = "198.18.0.1/30", mtu = 1500, dnsMode = DnsMode.SYSTEM)
        val compiler = SingBoxConfigCompiler()
        val base = VlessProfile(
            id = "abc",
            name = "n",
            uuid = "12345678-1234-4123-8123-123456789abc",
            host = "example.com",
            port = 443,
            type = VlessTransport.TCP,
            security = VlessSecurity.TLS,
            sni = "example.com",
        )
        val profiles = listOf(
            base,
            base.copy(
                type = VlessTransport.XHTTP,
                xhttpMode = XhttpMode.STREAM_ONE,
                xhttpPath = "/xhttp",
                xhttpHost = "cdn.example",
            ),
            base.copy(
                security = VlessSecurity.REALITY,
                fingerprint = null,
                realityPublicKey = "A".repeat(43),
                sni = "example.com",
            ),
            base.copy(
                type = VlessTransport.XHTTP,
                xhttpMode = XhttpMode.AUTO,
                xhttpPath = "/xhttp",
                xhttpExtra = XhttpExtra(
                    xPaddingBytes = "100-1000",
                    sessionIdTable = "hex",
                    sessionIdLength = "8-16",
                    xmux = XhttpXmux(
                        maxConcurrency = "0",
                        maxConnections = "3",
                        cMaxReuseTimes = "2",
                        hMaxRequestTimes = "600-900",
                        hMaxReusableSecs = "1800-3000",
                        hKeepAlivePeriod = 15,
                    ),
                    download = XhttpDownload(
                        server = "dl.example",
                        serverPort = 443,
                        security = VlessSecurity.REALITY,
                        sni = "dl.example",
                        realityPublicKey = "A".repeat(43),
                        realityShortId = "ab",
                    ),
                ),
            ),
            base.copy(multiplex = MultiplexOptions(enabled = true, protocol = "h2mux")),
            base.copy(
                type = VlessTransport.WS,
                wsPath = "/ws",
                transportExtras = TransportExtras(wsEarlyData = 256, wsEarlyDataHeader = "Early-Data"),
            ),
        )
        profiles.forEach { profile ->
            val json = compiler.compile(profile, policy).getOrThrow()
            val file = File.createTempFile("sing-box-check-", ".json")
            file.writeText(json)
            file.deleteOnExit()
            val process = ProcessBuilder(
                "go", "run", "-tags", "with_utls,with_quic,with_gvisor",
                "./cmd/sing-box", "check", "-c", file.absolutePath,
            ).directory(root).redirectErrorStream(true).start()
            val output = StringBuilder()
            val reader = thread(isDaemon = true) { output.append(process.inputStream.bufferedReader().readText()) }
            val finished = process.waitFor(8, TimeUnit.MINUTES)
            if (!finished) {
                process.destroyForcibly()
                reader.join(5_000)
                fail("sing-box check timed out")
            }
            reader.join(5_000)
            val safe = output.lineSequence().filter { !it.contains(profile.uuid) }.joinToString("\n").take(2000)
            assertEquals(0, process.exitValue(), safe)
        }
    }

    private fun singBoxRoot(): File? {
        val candidates = listOfNotNull(
            System.getenv("SING_BOX_DIR")?.let(::File),
            File(System.getProperty("user.dir"), "../_deps/sing-box"),
            File(System.getProperty("user.dir"), "../../_deps/sing-box"),
            File(System.getProperty("user.dir"), "../../../_deps/sing-box"),
        )
        return candidates.map { it.canonicalFile }.firstOrNull {
            File(it, "go.mod").isFile && File(it, "cmd/sing-box").isDirectory
        }
    }

    private fun goAvailable(): Boolean = try {
        val process = ProcessBuilder("go", "version").redirectErrorStream(true).start()
        val finished = process.waitFor(20, TimeUnit.SECONDS)
        finished && process.exitValue() == 0
    } catch (_: Exception) {
        false
    }
}
