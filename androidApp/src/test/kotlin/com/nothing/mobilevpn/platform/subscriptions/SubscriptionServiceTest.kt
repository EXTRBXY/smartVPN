package com.nothing.mobilecore.platform.subscriptions

import com.nothing.mobilecore.platform.ProfileRepositoryAndroid
import com.nothing.mobilecore.platform.storage.StoredVault
import com.nothing.mobilecore.platform.storage.VaultCipher
import com.nothing.mobilecore.platform.storage.VaultFile
import com.nothing.mobilecore.platform.storage.VaultStore
import com.nothing.mobilecore.shared.application.ProfileService
import com.nothing.mobilecore.shared.domain.SubscriptionMetadata
import com.nothing.mobilecore.shared.domain.VpnError
import com.nothing.mobilecore.shared.domain.VpnException
import com.nothing.mobilecore.shared.domain.vpnFail
import com.nothing.mobilecore.ui.profiles.ImportViewModel
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.IOException

class SubscriptionServiceTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private val firstUrl = "https://one.example.test/feed/key?auth=synthetic-secret"
    private val secondUrl = "https://two.example.test/custom"
    private val one = "trojan://synthetic@node.example.test:443?security=tls#One"
    private val two = "trojan://synthetic@other.example.test:443?security=tls#Two"

    private val cipher = TestCipher()
    private val file by lazy { VaultFile(tmp.root.resolve("vault/state.bin"), cipher) }
    private val store by lazy { VaultStore(file).apply { initialize(StoredVault()) } }
    private val repository by lazy { ProfileRepositoryAndroid(store) }
    private var now = 1_000_000L
    private var busy = false
    private var runningId: String? = null
    private var answer: suspend (String) -> SubscriptionResponse = { response(one, two) }
    private val calls = mutableListOf<String>()
    private val service by lazy {
        SubscriptionService(store, SubscriptionFetcher {
            calls.add(it.host)
            answer(it.host)
        }, isTunnelBusy = { busy }, busyProfileId = { runningId }, clock = { now })
    }

    @Test
    fun normalizesCopiedAndScannedPanelUrlsWithoutChangingQueryOrImportingDuplicates() = runBlocking {
        val raw = "https://example.test:2096/custom/list%23key?auth=%23token"
        val imported = ImportViewModel(ProfileService(repository, isTunnelBusy = { busy }), service)
        val scanned = "\uFEFF \u200B$raw#Panel label\u200B "
        assertTrue(imported.isSubscriptionInput(scanned))
        assertTrue(imported.stageQrSubscription(scanned))
        assertEquals("example.test", imported.qrHost.value)
        assertTrue(calls.isEmpty())
        answer = { response(one) }
        val checkedService = SubscriptionService(store, SubscriptionFetcher { url ->
            assertEquals(raw, url.toString())
            response(one)
        }, isTunnelBusy = { busy }, busyProfileId = { runningId }, clock = { now })
        checkedService.add(scanned).getOrThrow()
        assertEquals(raw, stored().subscriptions.single().url)
        assertEquals(VpnError.SubscriptionDuplicate, code(checkedService.add("$raw#Other label")))
        assertEquals(1, stored().subscriptions.size)
    }

    @Test
    fun isolatedGroupsPreserveRenamedFavoriteAndIndependentEditableCopy() = runBlocking {
        val profiles = ProfileService(repository, isTunnelBusy = { busy })
        val manual = profiles.importLink(one, activate = true).getOrThrow()
        service.add(firstUrl).getOrThrow()
        val first = stored().subscriptions.single()
        assertEquals(manual.id, stored().activeProfileId)
        service.add(secondUrl).getOrThrow()
        assertEquals(VpnError.SubscriptionDuplicate, code(service.add(firstUrl)))
        val second = stored().subscriptions.last()
        val managed = stored().profiles.first { it.subscriptionId == first.id }
        repository.setActiveProfileId(managed.id)
        repository.setFavorite(managed.id, true)
        assertEquals(VpnError.SubscriptionManaged, code(profiles.update(managed.id, managed.copy(name = "Rejected"))))
        assertEquals(VpnError.SubscriptionManaged, code(profiles.delete(managed.id)))
        repository.duplicate(managed.id) { "$it copy" }
        val copy = stored().profiles.single { it.name == "One copy" }
        assertNull(copy.subscriptionId)
        assertFalse(copy.favorite)
        assertTrue(copy.id != managed.id && copy.id != manual.id)
        profiles.update(copy.id, copy.copy(name = "Edited copy")).getOrThrow()

        answer = { response(one.replace("#One", "#Renamed")) }
        service.refresh(first.id).getOrThrow()
        service.refresh(first.id).getOrThrow()
        val updated = stored()
        val member = updated.profiles.single { it.subscriptionId == first.id }
        assertEquals("Renamed", member.name)
        assertEquals(managed.id, member.id)
        assertEquals(managed.id, updated.activeProfileId)
        assertTrue(member.favorite)
        assertEquals(2, updated.profiles.count { it.subscriptionId == second.id })

        service.remove(first.id).getOrThrow()
        assertNull(stored().activeProfileId)
        assertEquals(setOf(manual.id, copy.id), stored().profiles.filter { it.subscriptionId == null }.map { it.id }.toSet())
        assertEquals("Edited copy", stored().profiles.single { it.id == copy.id }.name)
        assertEquals(second.id, stored().subscriptions.single().id)
        assertEquals(stored(), StoredVault.decode(file.read()!!))
        assertFalse(tmp.root.resolve("vault/state.bin").readText().contains("synthetic-secret"))
    }

    @Test
    fun protectsActiveAndRunningNodesAndLeavesPreviousMetadataOnFailedRefresh() = runBlocking {
        service.add(firstUrl).getOrThrow()
        val initial = stored()
        val sub = initial.subscriptions.single()
        val selected = initial.profiles.first()
        repository.setActiveProfileId(selected.id)
        busy = true
        answer = { response(one.replace("synthetic", "changed"), two, interval = 3) }
        now += 1_000L
        assertEquals(VpnError.SubscriptionRequiresDisconnect, code(service.refresh(sub.id)))
        assertEquals(VpnError.SubscriptionRequiresDisconnect, code(service.remove(sub.id)))
        assertEquals(initial.profiles, stored().profiles)
        assertEquals(sub.metadata, stored().subscriptions.single().metadata)
        assertEquals(sub.lastSuccessAt, stored().subscriptions.single().lastSuccessAt)
        assertEquals(now, stored().subscriptions.single().lastAttemptAt)
        assertEquals(VpnError.SubscriptionRequiresDisconnect.code, stored().subscriptions.single().lastErrorCode)

        // Выбор мог поменяться из другого экрана, пока ядро использует прежний сервер.
        runningId = selected.id
        repository.setActiveProfileId(initial.profiles.last().id)
        assertEquals(VpnError.SubscriptionRequiresDisconnect, code(service.refresh(sub.id)))
        answer = { response(one.replace("#One", "#Renamed"), two, interval = 3) }
        service.refresh(sub.id).getOrThrow()
        assertEquals("Renamed", stored().profiles.first { it.id == selected.id }.name)
        assertEquals(3L, stored().subscriptions.single().metadata.intervalHours)

        busy = false
        answer = { response(one, "trojan://invalid") }
        val beforeDamaged = stored()
        assertEquals(VpnError.SubscriptionContent, code(service.refresh(sub.id)))
        assertEquals(beforeDamaged.profiles, stored().profiles)
        assertEquals(beforeDamaged.activeProfileId, stored().activeProfileId)
        answer = { response(one) }
        service.refresh(sub.id).getOrThrow()
        assertNull(stored().activeProfileId)
        assertEquals(1, stored().profiles.size)
    }

    @Test
    fun writeFailureKeepsTheWorkingListAndRecordsOnlyFixedError() = runBlocking {
        service.add(firstUrl).getOrThrow()
        val before = stored()
        val id = before.subscriptions.single().id
        now += 10L
        answer = { response(one) }
        cipher.fail = true
        assertEquals(VpnError.SubscriptionStorage, code(service.refresh(id)))
        assertEquals(before, stored())
        assertEquals(before, StoredVault.decode(file.read()!!))
        cipher.fail = false
        service.refresh(id).getOrThrow()
        assertEquals(1, stored().profiles.size)
        assertEquals(now, stored().subscriptions.single().lastSuccessAt)
        assertNull(stored().subscriptions.single().lastErrorCode)
    }

    @Test
    fun concurrentRefreshCannotDuplicateRequestsOrResurrectDeletedGroup() = runBlocking {
        service.add(firstUrl).getOrThrow()
        val id = stored().subscriptions.single().id
        val entered = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        answer = {
            entered.complete(Unit)
            release.await()
            response(two)
        }
        val pending = async { service.refresh(id) }
        withTimeout(5_000) { entered.await() }
        assertEquals(VpnError.SubscriptionInProgress, code(service.refresh(id)))
        service.remove(id).getOrThrow()
        release.complete(Unit)
        assertEquals(VpnError.SubscriptionMissing, code(withTimeout(5_000) { pending.await() }))
        assertEquals(2, calls.size)
        assertTrue(stored().subscriptions.isEmpty())
        assertTrue(stored().profiles.isEmpty())
    }

    @Test
    fun appliesDownloadAgainstCurrentFavoriteSelectionAndReservation() = runBlocking {
        service.add(firstUrl).getOrThrow()
        val id = stored().subscriptions.single().id
        val original = stored().profiles.first()
        val entered = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        answer = {
            entered.complete(Unit)
            release.await()
            response(one.replace("#One", "#New name"))
        }
        val pending = async { service.refresh(id) }
        withTimeout(5_000) { entered.await() }
        repository.setFavorite(original.id, true)
        repository.setActiveProfileId(original.id)
        release.complete(Unit)
        withTimeout(5_000) { pending.await() }.getOrThrow()
        assertTrue(stored().profiles.single().favorite)
        assertEquals(original.id, stored().activeProfileId)

        answer = { response(two) }
        service.withProfileReserved(original.id) {
            assertEquals(VpnError.SubscriptionRequiresDisconnect, code(service.refresh(id)))
            assertEquals(VpnError.SubscriptionRequiresDisconnect, code(service.remove(id)))
        }
        service.remove(id).getOrThrow()
        assertTrue(stored().profiles.isEmpty())
    }

    @Test
    fun backgroundChecksEachDueTimeAndBacksOffAfterAnError() = runBlocking {
        val hour = SubscriptionMetadata.MILLIS_PER_HOUR
        answer = { host -> response(one, interval = if (host.startsWith("one.")) 1 else 4) }
        service.add(firstUrl).getOrThrow()
        service.add(secondUrl).getOrThrow()
        calls.clear()
        now += hour - 1
        service.refreshDue()
        assertTrue(calls.isEmpty())
        now++
        answer = { vpnFail(VpnError.SubscriptionNetwork) }
        service.refreshDue()
        assertEquals(listOf("one.example.test"), calls)
        assertEquals(now - hour, stored().subscriptions.first().lastSuccessAt)
        assertEquals(now, stored().subscriptions.first().lastAttemptAt)
        now += StoredSubscription.RETRY_MILLIS - 1
        service.refreshDue()
        assertEquals(1, calls.size)

        // Ручное обновление доступно до срока и применяет новый интервал.
        answer = { response(one, interval = 8) }
        val id = stored().subscriptions.first().id
        service.refresh(id).getOrThrow()
        assertEquals(now + 8 * hour, stored().subscriptions.first().nextAttemptAt())
        val second = stored().subscriptions.last()
        now = second.nextAttemptAt()
        service.refreshDue()
        assertEquals(listOf("one.example.test", "one.example.test", "two.example.test"), calls)
    }

    @Test
    fun legacyVaultDefaultsAndOverflowSafeSchedule() {
        val legacy = """{"schemaVersion":3,"activeProfileId":"old","profiles":[{"id":"old","name":"Old","uuid":"test","host":"node.example.test","port":443}]}"""
        val old = StoredVault.decode(legacy.encodeToByteArray())
        assertTrue(old.subscriptions.isEmpty())
        assertNull(old.profiles.single().subscriptionId)
        assertEquals("old", old.activeProfileId)
        val extreme = StoredSubscription("extreme", firstUrl, SubscriptionMetadata(intervalHours = Long.MAX_VALUE),
            lastSuccessAt = Long.MAX_VALUE - 10)
        assertEquals(Long.MAX_VALUE, extreme.nextAttemptAt())
    }

    private fun stored() = store.state.value
    private fun code(result: Result<*>) = (result.exceptionOrNull() as VpnException).error

    private fun response(vararg links: String, interval: Long = 12) = SubscriptionResponse(
        links.joinToString("\n").encodeToByteArray(), mapOf("Profile-Update-Interval" to interval.toString()),
    )

    private class TestCipher : VaultCipher {
        var fail = false
        override fun encrypt(plain: ByteArray): ByteArray {
            if (fail) throw IOException("synthetic write failure")
            return decrypt(plain)
        }
        override fun decrypt(sealed: ByteArray): ByteArray =
            sealed.map { (it.toInt() xor 0x5A).toByte() }.toByteArray()
    }
}
