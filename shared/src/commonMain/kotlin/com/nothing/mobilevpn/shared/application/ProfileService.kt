package com.nothing.mobilecore.shared.application

import com.nothing.mobilecore.shared.domain.ProfilePolicy
import com.nothing.mobilecore.shared.domain.RetainedParam
import com.nothing.mobilecore.shared.domain.RetainedReason
import com.nothing.mobilecore.shared.domain.VlessProfile
import com.nothing.mobilecore.shared.domain.VlessSecurity
import com.nothing.mobilecore.shared.domain.VlessTransport
import com.nothing.mobilecore.shared.domain.XhttpMode
import com.nothing.mobilecore.shared.domain.withoutEmptyDownload
import com.nothing.mobilecore.shared.domain.VpnError
import com.nothing.mobilecore.shared.domain.ensure
import com.nothing.mobilecore.shared.domain.vpnFail
import com.nothing.mobilecore.shared.infrastructure.ShareLinkParser
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Операции с профилями: импорт ссылки, правка, удаление. Ошибки возвращаются в [Result] как
 * [com.nothing.mobilecore.shared.domain.VpnException]; общий `lastError` сессии они не трогают.
 *
 * [isTunnelBusy] — активна ли сессия (подключено/подключается/отключается): активный профиль
 * в это время удалять нельзя.
 */
class ProfileService(
    private val profiles: ProfileRepositoryPort,
    private val isTunnelBusy: () -> Boolean,
    private val dispatcher: CoroutineDispatcher = Dispatchers.Default,
) {
    /** Разбор ссылки vless/vmess/trojan/ss без сохранения. */
    fun parseLink(link: String): Result<VlessProfile> = runCatching { ShareLinkParser.parse(link.trim()) }

    /** Разбор и сохранение; при [activate] профиль становится активным. */
    suspend fun importLink(link: String, activate: Boolean): Result<VlessProfile> = withContext(dispatcher) {
        runCatching {
            val normalized = parseImportedProfile(link).getOrThrow()
            normalized.also { profile ->
                profiles.upsert(profile)
                if (activate) profiles.setActiveProfileId(profile.id)
            }
        }
    }

    suspend fun update(profileId: String, draft: VlessProfile): Result<Unit> = withContext(dispatcher) {
        runCatching {
            ensure(draft.id == profileId) { VpnError.ProfileIdImmutable }
            val existing = profiles.listProfiles().find { it.id == profileId } ?: vpnFail(VpnError.ProfileNotFound)
            ensure(existing.subscriptionId == null && draft.subscriptionId == null) { VpnError.SubscriptionManaged }
            val normalized = normalize(draft)
            ProfilePolicy.requireValid(normalized)
            profiles.upsert(normalized)
        }
    }

    suspend fun delete(profileId: String): Result<Unit> = withContext(dispatcher) {
        runCatching {
            val existing = profiles.listProfiles().find { it.id == profileId } ?: vpnFail(VpnError.ProfileNotFound)
            ensure(existing.subscriptionId == null) { VpnError.SubscriptionManaged }
            val isDeletingActive = profiles.getActiveProfileId() == existing.id
            ensure(!(isDeletingActive && isTunnelBusy())) { VpnError.ProfileDeleteRequiresDisconnect }
            profiles.delete(existing.id)
            if (isDeletingActive) profiles.setActiveProfileId(null)
        }
    }

    companion object {
        internal fun parseImportedProfile(link: String): Result<VlessProfile> = runCatching {
            normalize(ShareLinkParser.parse(link.trim())).also(ProfilePolicy::requireValid)
        }

        private fun normalize(profile: VlessProfile): VlessProfile {
            val keepReality = profile.security == VlessSecurity.REALITY
            val xhttp = profile.type == VlessTransport.XHTTP
            val httpHosts = profile.transportExtras.httpHosts.ifEmpty {
                if (profile.type == VlessTransport.HTTP) {
                    listOfNotNull(profile.wsHost?.trim()?.takeIf { it.isNotEmpty() })
                } else {
                    emptyList()
                }
            }
            val retained = if (profile.retained.isEmpty()) {
                profile.extraQuery.map { (key, value) -> RetainedParam(key, value, RetainedReason.UNKNOWN) }
            } else {
                profile.retained
            }
            return profile.copy(
                name = profile.name.trim(),
                uuid = profile.uuid.trim(),
                host = profile.host.trim(),
                encryption = profile.encryption.trim().ifEmpty { "none" },
                password = profile.password?.trim()?.takeIf { it.isNotEmpty() },
                flow = profile.flow?.trim()?.takeIf { it.isNotEmpty() && profile.type == VlessTransport.TCP },
                realityPublicKey = profile.realityPublicKey?.trim()?.takeIf { keepReality && it.isNotEmpty() },
                realityShortId = profile.realityShortId?.trim()?.takeIf { keepReality && it.isNotEmpty() },
                wsPath = profile.wsPath?.trim()?.takeIf { profile.type.ownsPath() && it.isNotEmpty() },
                wsHost = profile.wsHost?.trim()?.takeIf { profile.type.ownsHost() && it.isNotEmpty() },
                transportExtras = profile.transportExtras.copy(httpHosts = httpHosts),
                grpcServiceName = profile.grpcServiceName?.trim()?.takeIf { profile.type == VlessTransport.GRPC && it.isNotEmpty() },
                xhttpPath = profile.xhttpPath?.trim()?.takeIf { xhttp && it.isNotEmpty() },
                xhttpHost = profile.xhttpHost?.trim()?.takeIf { xhttp && it.isNotEmpty() },
                xhttpMode = if (xhttp) profile.xhttpMode else XhttpMode.AUTO,
                xhttpExtra = if (xhttp) profile.xhttpExtra?.withoutEmptyDownload() else null,
                retained = retained,
                tlsExtras = if (profile.security == VlessSecurity.NONE) profile.tlsExtras.copy(realityMlkem = false) else profile.tlsExtras,
            )
        }
    }
}
