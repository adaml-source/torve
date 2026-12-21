#if DEBUG && os(tvOS)
import SwiftUI
import shared

/// Isolated audit entry points mount production views, not look-alike mockups.
/// The caller must use the existing isolated TV review account and network layer.
struct TVPageAudit: View {
    let route: String
    var body: some View {
        NavigationStack {
            Group {
                if route.hasPrefix("settings:") {
                    TVSettingsPanel(initialSection: String(route.dropFirst(9)))
                } else {
                    switch route {
                    case "home", "movies", "shows", "search", "channels", "library", "yourshows":
                        TelevisionRoot(initialDestination: route)
                    case "library-tools": TVLibraryTools()
                    case "statistics": TVWatchStatistics()
                    case "mood": TVMoodMatcher()
                    case "trakt-lists": TVTraktLists()
                    case "catalog-groups": TVCatalogGroups()
                    case "collections": AppleSavedCollectionsScreen()
                    case "mdblist": AppleMdbListScreen()
                    case "jellyfin": TVServerLibrary(service: .jellyfin)
                    case "plex": TVServerLibrary(service: .plex)
                    case "emby": TVServerLibrary(service: .emby)
                    case "family", "family-editor": AppleFamilyControlsScreen()
                    case "profiles": TVProfilesScreen(familySettings: {})
                    case "cloud", "requests", "favorites", "history": AppleLibraryBrowserView(kind: route)
                    case "welcome": TVWelcomeScreen(useEmail: {}, terms: {}, privacy: {})
                    case "playlist": TVPlaylistSetup {}
                    case "download-progress": AppleDownloadProgressSettingsView()
                    case "home-rows": TVHomeRowsEditor()
                    case "card-preset": TVCardPresetEditor(id: ApplePreferencesStore.shared.state.cardStylePresets.first?.presetId ?? "")
                    case "background": TVSettingsDetailPage(title: "App background", close: {}) { AppleBackgroundSettings() }
                    case "focus-preview": TVSettingsDetailPage(title: "Focus Preview", close: {}) { TVFocusPreviewSettings() }
                    case "see-all": AppleSeeAllScreen(title: "Movies", category: "POPULAR_MOVIES", mediaType: "movie")
                    case "person": TVPersonScreen(personID: -1)
                    case "collection-chooser": AppleCollectionChooser(movieID: nil, collectionID: nil, collectionName: nil, title: "Collection")
                    case "collection": AppleCollectionScreen(collectionID: 1)
                    case "source-picker": TVSourcePickerContent(streams: [], onSelect: { _ in })
                    case "now-streaming": TVNowStreamingBrowse(configure: {}, open: { _ in })
                    case "replay-browser": AppleWebReplayBrowser(configure: {})
                    case "replay-detail": AppleWebReplayDetail(id: "audit-event")
                    case "seerr-sites": TVSettingsDetailPage(title: "Seerr request sites", close: {}) { TVSeerrRequestSites() }
                    case "seerr-sign-in": SeerrGuestSignInSheet(site: URL(string: "https://seerr.fixture.invalid")!)
                    case "seerr-destination":
                        if let item = try? AppleCatalogueDetail.shared.decode(value: "{\"id\":\"audit:original-film\",\"type\":\"MOVIE\",\"title\":\"Original garden film\",\"year\":2026}") {
                            TVSeerrDestinationSheet(item: item, season: 0, onSetup: {})
                        }
                    case let value where value.hasPrefix("progress:"):
                        if let service = AppleDownloadProgressService(rawValue: String(value.dropFirst(9))) {
                            AppleDownloadConnectionView(service: service)
                        }
                    case let value where value.hasPrefix("source-progress:"):
                        if let service = AppleDownloadProgressService(rawValue: String(value.dropFirst(16))) {
                            AppleDownloadProgressView(releaseTitle: "Original audit film", service: service, onCancel: {})
                        }
                    default: Text("Unknown audit route").accessibilityIdentifier("audit.unknown")
                    }
                }
            }
        }.modifier(TVPageDefaults())
            .preferredColorScheme(ProcessInfo.processInfo.arguments.contains("--torve-audit-light") ? .light : .dark)
    }
}
#endif
