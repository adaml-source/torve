package com.torve.presentation.providerhealth

import com.torve.data.addon.StremioAddonClient
import com.torve.data.addon.ManifestCheckFailure
import io.ktor.client.plugins.HttpRequestTimeoutException
import io.ktor.client.network.sockets.SocketTimeoutException
import io.ktor.client.network.sockets.ConnectTimeoutException
import kotlinx.coroutines.CancellationException
import com.torve.domain.providerhealth.ProviderHealthCategory
import com.torve.domain.providerhealth.ProviderHealthEntry
import com.torve.domain.providerhealth.ProviderHealthStatus

/**
 * Probe installed extensions without changing their saved configuration.
 * Only missing details on a successful response can use recent source results.
 * An explicit provider or HTTP failure always takes precedence.
 *
 * The list of addons comes from a caller-supplied lambda so this checker
 * can live in shared code without taking a dependency on the desktop's
 * AddonRepository.
 */
class AddonProviderHealthChecker(
    private val addonsSource: suspend () -> List<AddonProbeTarget>,
    private val addonClient: StremioAddonClient,
) : ProviderHealthChecker {

    override val providerKey: String = "addon:stremio_manifest"

    override suspend fun check(): ProviderHealthEntry {
        val addons = addonsSource()
        if (addons.isEmpty()) return base().copy(
            status = ProviderHealthStatus.UNCONFIGURED,
            message = "No addons installed yet.",
            nextAction = "Install an addon",
        )
        var verified = 0
        var recent = 0
        var firstFailure: String? = null
        var unavailable = 0
        for (target in addons) {
            try {
                addonClient.checkManifest(target.baseUrl)
                verified++
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                val reason = when (failure) {
                    is ManifestCheckFailure -> {
                        if (failure.incomplete && addonClient.recentlyReturnedSources(target.baseUrl)) {
                            recent++
                            continue
                        }
                        if (failure.httpStatus != null) unavailable++
                        failure.message
                    }
                    is HttpRequestTimeoutException, is SocketTimeoutException, is ConnectTimeoutException -> {
                        unavailable++
                        "The connection timed out. Try again."
                    }
                    else -> {
                        unavailable++
                        "Could not reach the extension. Check your connection and try again."
                    }
                }
                // A fallback name can itself be a configured URL. Do not copy it or exception bodies.
                val name = target.label.takeIf { it.isNotBlank() && it.length <= 80 &&
                    it.none { c -> c.isISOControl() || c in "/?&=#" } } ?: "Extension"
                if (firstFailure == null) firstFailure = "$name: $reason"
            }
        }
        val total = addons.size
        val available = verified + recent
        return when {
            available == total -> base().copy(
                status = ProviderHealthStatus.GREEN,
                message = if (recent == 0) "All $total addon manifests reachable."
                    else if (total == 1) "Sources returned recently. Extension details were unavailable."
                    else "Manifests verified: $verified. Recent source results: $recent.",
            )
            else -> base().copy(
                status = if (unavailable == total) ProviderHealthStatus.RED else ProviderHealthStatus.YELLOW,
                message = if (total == 1) firstFailure else "$available of $total extensions confirmed. $firstFailure",
                nextAction = "Check again",
            )
        }
    }

    private fun base(): ProviderHealthEntry = ProviderHealthEntry(
        category = ProviderHealthCategory.ADDON,
        providerKey = providerKey,
        label = "External extensions",
        status = ProviderHealthStatus.UNKNOWN,
    )
}

/**
 * Minimal shape passed by the caller per installed addon.
 */
data class AddonProbeTarget(
    val label: String,
    /** The addon's base URL — `manifest.json` is appended by the client. */
    val baseUrl: String,
)
