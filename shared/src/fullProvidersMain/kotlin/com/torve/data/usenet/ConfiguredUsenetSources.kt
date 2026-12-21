package com.torve.data.usenet

import com.torve.domain.model.DebridServiceType
import com.torve.domain.model.ResolvedStream

/** Android and desktop keep the existing cloud client, with shared indexer discovery. */
class ConfiguredUsenetSources(
    newznab: NewznabClient,
    torbox: TorBoxUsenetClient,
    readSettings: suspend () -> UsenetSourceConfiguration?,
    currentOwner: () -> String,
) : NativeUsenetSources by IndexedUsenetSources(
    newznab = newznab, readSettings = readSettings, currentOwner = currentOwner,
    playback = { config, reference, url, checkOwner ->
        check(config.downloadClient == "torbox" && config.downloadClientApiKey.isNotBlank() &&
            !config.downloadClientApiKey.contains("redact", true)) {
            "Select TorBox as the download client in Usenet settings and enter its API key."
        }
        val ready = torbox.resolveForEpisode(url, config.downloadClientApiKey, reference.season, reference.episode) {
            checkOwner()
        }.getOrThrow()
        ResolvedStream(ready.streamUrl, DebridServiceType.TORBOX, ready.fileName, ready.sizeBytes)
    },
)
