package com.torve.presentation.providerhealth

import com.torve.domain.integrations.ConnectionProbeResult
import com.torve.domain.providerhealth.*
import kotlinx.coroutines.CancellationException

/** Null means there is no connection in this profile. A saved but invalid account is different. */
class LibraryProviderHealthChecker(
    override val providerKey: String,
    private val label: String,
    private val probe: suspend () -> ConnectionProbeResult?,
) : ProviderHealthChecker {
    override suspend fun check(): ProviderHealthEntry {
        val result = try {
            probe()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            ConnectionProbeResult.UNKNOWN_FAILURE
        }
        val state = when (result) {
            null -> ProviderHealthStatus.UNCONFIGURED
            ConnectionProbeResult.CONNECTED -> ProviderHealthStatus.GREEN
            ConnectionProbeResult.SETUP_INCOMPLETE -> ProviderHealthStatus.YELLOW
            else -> ProviderHealthStatus.RED
        }
        return ProviderHealthEntry(ProviderHealthCategory.PLEX_JELLYFIN, providerKey, label, state,
            message = result?.takeUnless { it == ConnectionProbeResult.CONNECTED }?.failureMessage(label),
            failure = result?.healthFailure)
    }
}
