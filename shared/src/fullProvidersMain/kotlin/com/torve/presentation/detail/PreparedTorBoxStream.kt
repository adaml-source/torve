package com.torve.presentation.detail

import com.torve.data.addon.ParsedStream
import com.torve.data.addon.isAddonHostedUrl
import com.torve.domain.model.DebridServiceType
import com.torve.domain.model.ResolvedStream
import io.ktor.http.Url

/** A native provider client may recover an already-prepared, exact file.
 * Keep its original source identity and run the usual readiness/continuation
 * path. Never accept the credential-bearing TorBox requestdl API URL here.
 */
fun DetailPlaybackStartupOrchestrator.preparedTorBoxStream(stream: ParsedStream, url: String, fileName: String, fileSize: Long): ResolvedStream? {
    if (!stream.isAddonHostedUrl() || fileName.isBlank() || fileSize <= 0) return null
    val address = runCatching { Url(url) }.getOrNull() ?: return null
    if (address.protocol.name != "https" || !address.host.lowercase().endsWith(".tb-cdn.st") ||
        address.port != 443 || address.user != null || address.password != null) return null
    return ResolvedStream(url = url, service = DebridServiceType.TORBOX, fileName = fileName, fileSize = fileSize)
}
