package com.nothing.mobilecore.ui.settings

import com.nothing.mobilecore.shared.application.ProfileRepositoryPort
import com.nothing.mobilecore.shared.application.SessionConfigWriter
import com.nothing.mobilecore.shared.application.SingBoxConfigCompilerPort
import com.nothing.mobilecore.shared.application.SingBoxCoreInfoPort
import com.nothing.mobilecore.shared.application.SystemVpnPort
import com.nothing.mobilecore.shared.application.VpnSessionController
import com.nothing.mobilecore.shared.domain.DnsMode
import com.nothing.mobilecore.shared.domain.TunnelPolicy
import com.nothing.mobilecore.shared.domain.TunnelStatus
import com.nothing.mobilecore.shared.domain.VlessProfile
import com.nothing.mobilecore.shared.domain.VpnError
import com.nothing.mobilecore.shared.domain.toVpnError
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class SettingsViewModelTest {
    private val repo = FakeRepository()
    private val dispatcher = UnconfinedTestDispatcher()
    private val controllerScope = CoroutineScope(SupervisorJob() + dispatcher)
    private val controller = VpnSessionController(
        repo,
        object : SingBoxConfigCompilerPort {
            override fun compile(profile: VlessProfile, policy: TunnelPolicy): Result<String> = Result.success("{}")
        },
        SingBoxCoreInfoPort { "test" },
        object : SystemVpnPort {
            override val tunnelStatus: StateFlow<TunnelStatus> = MutableStateFlow(TunnelStatus.Stopped())
            override suspend fun startVpn(policy: TunnelPolicy, singBoxConfigPath: String): Result<Unit> = Result.success(Unit)
            override suspend fun stopVpn() = Unit
            override suspend fun stopVpnAndAwait(): Result<Unit> = Result.success(Unit)
            override suspend fun smokeCheck(policy: TunnelPolicy): Result<Unit> = Result.success(Unit)
            override fun vpnPermissionNeeded(): Boolean = false
        },
        SessionConfigWriter { "session.json" },
        dispatcher = dispatcher,
        scope = controllerScope,
    )

    @Before
    fun setUp() = Dispatchers.setMain(dispatcher)

    @After
    fun tearDown() {
        controllerScope.cancel()
        Dispatchers.resetMain()
    }

    @Test
    fun saveBypassDomains_persistsNormalizedListAndKeepsOtherPolicy() = runTest {
        repo.policy = TunnelPolicy(
            dnsMode = DnsMode.DOH,
            dohServer = "dns.google",
            dohPath = "/dns-query",
            dohSni = "dns.google",
            localDnsDomains = listOf("lan"),
        )
        val vm = SettingsViewModel(repo, null, null, null, "test", controller)
        var result: Result<List<String>>? = null

        vm.saveBypassDomains(listOf(" *.Example.com ", ".example.com", "", "example.com", "  ")) { result = it }

        assertTrue(result!!.isSuccess)
        assertEquals(listOf("Example.com", "example.com"), result.getOrThrow())
        assertEquals(listOf("Example.com", "example.com"), repo.policy.bypassDomains)
        assertEquals(DnsMode.DOH, repo.policy.dnsMode)
        assertEquals(listOf("lan"), repo.policy.localDnsDomains)
        assertEquals(false, vm.bypassSaving.value)
    }

    @Test
    fun saveBypassDomains_rejectsInvalidDomainWithoutWritingPolicy() = runTest {
        repo.policy = TunnelPolicy(bypassDomains = listOf("keep.example"), localDnsDomains = listOf("lan"))
        val vm = SettingsViewModel(repo, null, null, null, "test", controller)
        var result: Result<List<String>>? = null

        vm.saveBypassDomains(listOf("1.2.3.4")) { result = it }

        assertEquals(VpnError.InvalidBypassDomain, result!!.exceptionOrNull()!!.toVpnError())
        assertEquals(listOf("keep.example"), repo.policy.bypassDomains)
        assertEquals(listOf("lan"), repo.policy.localDnsDomains)
        assertEquals(false, vm.bypassSaving.value)
    }

    @Test
    fun saveBypassDomains_rejectsGarbageAndTooManyWithoutWritingPolicy() = runTest {
        repo.policy = TunnelPolicy(bypassDomains = listOf("keep.example"))
        val vm = SettingsViewModel(repo, null, null, null, "test", controller)
        var garbage: Result<List<String>>? = null
        var tooMany: Result<List<String>>? = null

        vm.saveBypassDomains(listOf("*.*.example.com")) { garbage = it }
        vm.saveBypassDomains(List(129) { "d$it.example" }) { tooMany = it }

        assertEquals(VpnError.InvalidBypassDomain, garbage!!.exceptionOrNull()!!.toVpnError())
        assertEquals(VpnError.TooManyBypassDomains, tooMany!!.exceptionOrNull()!!.toVpnError())
        assertEquals(listOf("keep.example"), repo.policy.bypassDomains)
    }

    private class FakeRepository : ProfileRepositoryPort {
        var policy = TunnelPolicy()
        override fun observeProfiles(): Flow<List<VlessProfile>> = MutableStateFlow(emptyList())
        override suspend fun listProfiles(): List<VlessProfile> = emptyList()
        override suspend fun upsert(profile: VlessProfile) = Unit
        override suspend fun delete(profileId: String) = Unit
        override suspend fun getActiveProfileId(): String? = null
        override suspend fun setActiveProfileId(id: String?) = Unit
        override suspend fun getTunnelPolicy(): TunnelPolicy = policy
        override suspend fun setTunnelPolicy(policy: TunnelPolicy) {
            this.policy = policy
        }
    }
}
