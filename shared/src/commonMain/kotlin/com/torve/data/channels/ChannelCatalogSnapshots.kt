package com.torve.data.channels

internal data class ChannelCatalogRecoveryPlan(
    val fallbackActiveGeneration: Long?,
    val staleGenerationToDelete: Long?,
    val clearStagedGeneration: Boolean,
)

internal fun planChannelCatalogRecovery(
    activeGeneration: Long?,
    stagedGeneration: Long?,
    writeInProgress: Boolean = false,
): ChannelCatalogRecoveryPlan {
    if (writeInProgress || stagedGeneration == null) {
        return ChannelCatalogRecoveryPlan(
            fallbackActiveGeneration = activeGeneration,
            staleGenerationToDelete = null,
            clearStagedGeneration = false,
        )
    }

    if (activeGeneration == null) {
        return ChannelCatalogRecoveryPlan(
            fallbackActiveGeneration = null,
            staleGenerationToDelete = stagedGeneration,
            clearStagedGeneration = true,
        )
    }

    if (stagedGeneration == activeGeneration) {
        return ChannelCatalogRecoveryPlan(
            fallbackActiveGeneration = activeGeneration,
            staleGenerationToDelete = null,
            clearStagedGeneration = true,
        )
    }

    return ChannelCatalogRecoveryPlan(
        fallbackActiveGeneration = activeGeneration,
        staleGenerationToDelete = stagedGeneration,
        clearStagedGeneration = true,
    )
}

internal fun nextChannelSnapshotGeneration(
    updatedAt: Long,
    activeGeneration: Long?,
): Long {
    if (activeGeneration == null) return updatedAt
    return if (updatedAt > activeGeneration) updatedAt else activeGeneration + 1
}

internal fun shouldAcceptIncomingChannelSnapshot(
    existingChannelCount: Int,
    incomingChannelCount: Int,
): Boolean {
    return existingChannelCount >= 0 && incomingChannelCount > 0
}

// A WAL read transaction cannot become a writer after another connection commits.
// Retry the whole repair with a fresh snapshot. If it races again, the next read
// can do the cleanup. The committed generation is still safe to display.
internal inline fun repairOnFreshSnapshot(repair: () -> Unit) {
    repeat(2) {
        try {
            repair()
            return
        } catch (failure: Exception) {
            if (failure is kotlinx.coroutines.CancellationException ||
                failure.message?.contains("[SQLITE_BUSY_SNAPSHOT]") != true
            ) throw failure
        }
    }
}
