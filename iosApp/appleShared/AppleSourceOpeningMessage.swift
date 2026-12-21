import SwiftUI
import shared

struct AppleSourcePreparationStatus: View {
    let startedAt: Int64
    var body: some View {
        VStack(spacing: 6) {
            HStack(spacing: 4) {
                Text("Waiting")
                Text(Date(timeIntervalSince1970: Double(startedAt) / 1000), style: .timer).monospacedDigit()
            }.accessibilityIdentifier("sources.preparingElapsed")
            Text("Your provider is preparing the video. Downloading or processing a large file can take several minutes.")
                .multilineTextAlignment(.center)
        }.font(AppleTypography.caption).foregroundStyle(.secondary)
    }
}

/// Only known shared messages are displayed; arbitrary provider bodies may include credentials.
enum AppleSourceOpeningMessage {
    static func text(_ error: String) -> String {
        let codes = ["nzb_access_denied", "nzb_rate_limited", "nzb_not_found", "nzb_invalid", "nzb_too_large",
            "nzb_fetch_failed", "nzb_download_failed", "nzb_episode_missing", "nzb_video_missing", "download_client_auth",
            "download_client_limit", "download_client_rate_limited", "download_client_unavailable", "download_client_busy",
            "download_client_rejected", "download_client_link_failed", "nzb_preparation_failed"]
        for code in codes {
            if let message = PandaPreparationFailure.shared.message(code: code), error == code || error == message { return message }
        }
        switch error {
        case "News server playback is unavailable.",
             "Check the news server username and password in Usenet & NZB indexers.",
             "The news server is missing part of this release. Choose another source.",
             "The indexer did not return a readable NZB. Check the indexer key or try another release.",
             "Could not connect to the news server. Check the host, port and SSL setting.",
             "Could not open this Usenet video. Try another release.",
             "This release needs unpacking. Choose an unpacked video or connect NzbDAV.",
             "Set up a news server or connect NzbDAV in Usenet & NZB indexers to play this release.": return error
        case "error_addon_video_unavailable":
            return "The download finished, but only archive parts or sample clips are available. Your provider needs to extract the full video. Choose another source or check unpacking with your provider."
        case "error_addon_sample_only":
            return "The extension returned a sample clip instead of the full video. Check that the download was unpacked, or choose another source."
        case "error_addon_limit": return "Your playback service reports a limit. Check your account limits or wait for a download to finish."
        case "error_addon_file_too_large": return "This file exceeds your service’s size limit. Choose a smaller file."
        case "error_addon_archive": return "This source returned an archive. Choose a video file instead."
        case "error_addon_unavailable": return "The service couldn’t open this file. Choose another source."
        case "error_addon_download_failed": return "The extension returned an error instead of a video. Try another source."
        case "error_addon_download_pending":
            return "Your provider is still preparing this download. Wait for it to complete before trying this source again."
        case "error_addon_access_denied": return "The service refused access. Check the account linked to this extension."
        case "error_stream_preparing_timeout", "error_stream_resolve_timeout":
            return "The video is taking too long to prepare. Try again or choose another source."
        case "error_stream_real_debrid_missing", "error_stream_real_debrid_reconnect", "error_stream_real_debrid_refresh_failed":
            return "Connect a playback service in the extension and install its configured link, then try again."
        case "error_rate_limited": return "Your service received too many requests. Wait a moment, then try again."
        case "error_stream_reference_unavailable", "error_playback_link_expired": return "This source link has expired. Refresh sources and try again."
        default: return "This source could not start. Try it again or choose another source."
        }
    }
}
