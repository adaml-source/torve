import SwiftUI
import shared

/// Retained for existing deep links; every provider uses the shared browser.
struct PlexLibraryScreen: View {
    var parent: PlexLibraryEntry? = nil
    var parentServer: String? = nil
    var body: some View { ServerLibraryScreen(provider: "plex", serverUrl: parentServer, parent: parent) }
}
typealias PlexLibraryPosterCard = ServerLibraryPosterCard
