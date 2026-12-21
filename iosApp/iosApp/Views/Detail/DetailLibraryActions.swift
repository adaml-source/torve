import SwiftUI
import shared

/// Uses the same lifecycle and request permissions as Android's detail actions.
struct DetailLibraryActions: View {
    @ObservedObject var wrapper: DetailViewModelWrapper
    var onChooseCollection: (() -> Void)? = nil
    var websites: [WatchWebsite] = []
    var onOpenWebsite: ((WatchWebsite) -> Void)? = nil
    var onChooseSource: (() -> Void)? = nil
    var onPlayOnDevice: (() -> Void)? = nil
    var onSetUpLibraryRequests: (() -> Void)? = nil
    var onChoosePlexSource: (() -> Void)? = nil
    var onWatchJellyfin: (() -> Void)? = nil
    var onWatchEmby: (() -> Void)? = nil
    var requestSites: [URL] = []
    var confirmedServerCopy = false
    var iconOnly = false
    @ObservedObject private var preferences = ApplePreferencesStore.shared
    @State private var showHelp = false
    @State private var showConfirmation = false
    @State private var awaitingRequestCheck = false
    @State private var requestSeason: Int32?
    @State private var guestSelection: SeerrSiteSelection?
    @State private var guestMessage: String?
    @State private var guestNeedsSignIn = false
    @State private var sendingGuestRequest = false

    private var state: DetailUiState { wrapper.state }
    private var status: MediaLifecycleStatus? { state.mediaLifecycleStatus }
    private var isSeries: Bool { state.mediaItem?.type == .series }
    private func guestDestination(_ site: URL) -> String {
        SeerrRequestSite.label(site, names: preferences.state.seerrRequestDestinationNames, includeAddress: true)
    }
    private var checking: Bool { state.mediaLifecycleOperation == .checkAvailability }
    private var lookupFailed: Bool { checking && state.mediaLifecycleError != nil }
    private var alreadyInLibrary: Bool { (state.isInLibrary || confirmedServerCopy) && !isSeries }
    private var hasRequestRoute: Bool {
        if status?.state == .unconfigured { return false }
        return status != nil || state.mediaLifecycleError != nil || state.isLoadingMediaLifecycle
    }
    private var canRequest: Bool {
        !state.isLoadingMediaLifecycle && !lookupFailed && !alreadyInLibrary && status?.canRequest == true
    }
    private var canCheckBeforeRequest: Bool {
        !state.isLoadingMediaLifecycle && !lookupFailed && !alreadyInLibrary && status?.state == .unknown
    }
    private var showBadge: Bool {
        state.isInLibrary || confirmedServerCopy || state.isLoadingMediaLifecycle || state.mediaLifecycleError != nil ||
            (status != nil && status?.state != .unconfigured)
    }

    private var statusText: String {
        if state.isLoadingMediaLifecycle {
            switch state.mediaLifecycleOperation {
            case .request: return localized("Sending library request…")
            case .retry: return localized("Restarting library request…")
            case .remove: return localized("Removing library request…")
            default: return localized("Checking library availability…")
            }
        }
        if lookupFailed { return localized("Library availability couldn't be checked.") }
        if let error = state.mediaLifecycleError { return error }
        if let message = state.mediaLifecycleMessage { return message }
        if alreadyInLibrary { return localized("Available in your library") }
        switch status?.state {
        case .notRequested: return localized("Not in library")
        case .pendingApproval: return localized("Waiting for approval")
        case .approved: return localized("Request approved")
        case .processing: return localized("Preparing library copy")
        case .partiallyAvailable: return localized("Partially available")
        case .available: return localized("Available in your library")
        case .declined: return localized("Library request declined")
        case .failed: return localized("Library request needs attention")
        case .deleted: return localized("Library request removed")
        default: return localized("Library availability unknown")
        }
    }

    private var badgeText: String {
        if status?.state == .partiallyAvailable { return localized("Partially available") }
        if state.isInLibrary || confirmedServerCopy || status?.state == .available { return localized("Available in your library") }
        return statusText
    }
    private var requestLabel: String {
        isSeries ? String(format: localized("Add season %lld to library"), Int64(state.selectedSeason))
            : localized("Add to library")
    }
    private var confirmationTitle: String {
        isSeries ? String(format: localized("Request season %lld?"), Int64(requestSeason ?? state.selectedSeason))
            : localized("Request a library copy?")
    }

    var body: some View {
        Menu {
            ForEach(websites) { website in
                Button("Open \(website.name) in browser", systemImage: "safari") { onOpenWebsite?(website) }
            }
            if onChooseSource != nil || onPlayOnDevice != nil {
                if let onChooseSource {
                    Button(action: onChooseSource) { Label("Choose source", systemImage: "list.bullet") }
                        .accessibilityIdentifier("detail.chooseSource")
                }
                if let onPlayOnDevice {
                    Button("Play on device", systemImage: "tv", action: onPlayOnDevice)
                        .accessibilityIdentifier("detail.playOnDevice")
                }
                Divider()
            }
            if showBadge {
                Button { showHelp = true } label: {
                    Label(badgeText, systemImage: "books.vertical")
                }.accessibilityIdentifier("detail.library.badge")
            }
            if let onChoosePlexSource {
                Button("Choose Plex version", systemImage: "film", action: onChoosePlexSource)
            }
            if let onWatchJellyfin {
                Button("Watch on Jellyfin", systemImage: "play", action: onWatchJellyfin)
            }
            if let onWatchEmby {
                Button("Watch on Emby", systemImage: "play", action: onWatchEmby)
            }
            if hasRequestRoute {
                libraryMenu
                Divider()
            } else if requestSites.isEmpty, let onSetUpLibraryRequests {
                Button("Set up library requests", systemImage: "books.vertical", action: onSetUpLibraryRequests)
                    .accessibilityIdentifier("detail.library.setup")
                Divider()
            }
            if !alreadyInLibrary, let first = requestSites.first {
                if requestSites.count == 1 {
                    Button("Request from Seerr", systemImage: "tray.and.arrow.down") { guestSelection = SeerrSiteSelection(url: first) }
                        .accessibilityIdentifier("detail.library.requestSite")
                        .disabled(sendingGuestRequest)
                } else {
                    Menu("Request from Seerr", systemImage: "tray.and.arrow.down") {
                        ForEach(requestSites, id: \.self) { site in
                            Button(guestDestination(site)) { guestSelection = SeerrSiteSelection(url: site) }
                        }
                    }.accessibilityIdentifier("detail.library.requestSite")
                        .disabled(sendingGuestRequest)
                }
                Divider()
            }
            if let onChooseCollection {
                Button(action: onChooseCollection) {
                    AppleUILabel(wrapper.state.mediaItem?.collectionName ?? "Choose a collection", systemImage: "square.stack")
                }.accessibilityIdentifier("detail.collection")
            }
            Button { wrapper.toggleWatched() } label: {
                Label(localized(state.isMarkedWatched ? "Mark unwatched" : "Mark watched"),
                      systemImage: state.isMarkedWatched ? "eye.slash" : "eye")
            }
        } label: {
            ServerDetailActionLabel(title: "More", symbol: "ellipsis", iconOnly: iconOnly)
        }
        .buttonStyle(.plain)
        .accessibilityLabel("More actions")
        .accessibilityIdentifier("detail.more")
        .alert("Library availability", isPresented: $showHelp) {
            Button("Close", role: .cancel) { }
        } message: {
            Text(helpText)
        }
        .confirmationDialog(confirmationTitle, isPresented: $showConfirmation, titleVisibility: .visible) {
            Button("Send request") {
                guard canRequest, !isSeries || requestSeason == state.selectedSeason else { return }
                wrapper.requestLibraryCopy(season: requestSeason)
            }.disabled(!canRequest)
            Button("Cancel", role: .cancel) { }
        } message: {
            Text("Requests a copy for your media server through Seerr. This does not download to your phone or add to your watchlist.")
        }
        .confirmationDialog("Send library request?", isPresented: Binding(
            get: { guestSelection != nil }, set: { if !$0 { guestSelection = nil } }
        ), titleVisibility: .visible, presenting: guestSelection) { selection in
            Button("Send request") { sendGuestRequest(to: selection.url) }
            Button("Cancel", role: .cancel) { }
        } message: { selection in
            if isSeries {
                Text("Request season \(state.selectedSeason) from \(guestDestination(selection.url)).")
            } else {
                Text("Request this movie from \(guestDestination(selection.url)).")
            }
        }
        .alert("Seerr request", isPresented: Binding(
            get: { guestMessage != nil }, set: { if !$0 { guestMessage = nil } }
        )) {
            if guestNeedsSignIn, let onSetUpLibraryRequests {
                Button("Open Seerr setup", action: onSetUpLibraryRequests)
            }
            Button("OK", role: .cancel) { guestMessage = nil }
        } message: { Text(guestMessage ?? "") }
        .onReceive(wrapper.$state) { updated in
            // Availability checks can only open confirmation; they never submit a request.
            guard awaitingRequestCheck, !updated.isLoadingMediaLifecycle,
                  updated.mediaLifecycleStatus?.state != .unknown || updated.mediaLifecycleError != nil else { return }
            awaitingRequestCheck = false
            if updated.mediaLifecycleError == nil, updated.mediaLifecycleStatus?.canRequest == true,
               !(updated.isInLibrary && !isSeries),
               !isSeries || requestSeason == updated.selectedSeason {
                showConfirmation = true
            }
        }
        .onChange(of: state.selectedSeason) { _, _ in resetConfirmation(); guestSelection = nil }
        .onChange(of: state.mediaItem?.id) { _, _ in resetConfirmation(); guestSelection = nil }
        .onChange(of: preferences.state.personalDataUserId) { _, _ in guestSelection = nil; guestMessage = nil }
    }

    private func sendGuestRequest(to site: URL) {
        guard !sendingGuestRequest, let item = state.mediaItem else { return }
        let season = state.selectedSeason
        let features = AppleViewModels.shared.nativeFeatures()
        let owner = features.owner()
        guestNeedsSignIn = false
        sendingGuestRequest = true
        Task {
            defer { sendingGuestRequest = false }
            do {
                guard owner == features.owner() else { return }
                let signedIn = try await features.seerrGuestSignedIn(site: site.absoluteString)
                guard owner == features.owner() else { return }
                guard signedIn.boolValue else {
                    guestNeedsSignIn = true
                    guestMessage = "Sign in to \(guestDestination(site)) first."
                    return
                }
                let receipt = try await features.submitSeerrGuestRequest(site: site.absoluteString, item: item, season: season)
                guard owner == features.owner() else { return }
                guestMessage = receipt.state == .available ? "Already available on this server." : "Request sent to \(guestDestination(site))."
                if receipt.state != .available { await SeerrGuestNotifications.shared.requestPermission() }
            } catch {
                guard owner == features.owner() else { return }
                guestMessage = seerrGuestError(error, fallback: "Couldn’t send the Seerr request.")
            }
        }
    }

    @ViewBuilder private var libraryMenu: some View {
        if !showBadge || badgeText != statusText { AppleUIText(statusText) }
        if !state.isLoadingMediaLifecycle {
            if lookupFailed {
                refreshButton
            } else {
                if status?.canRetry == true {
                    Button("Retry library request", systemImage: "arrow.clockwise") { wrapper.retryLibraryRequest() }
                        .accessibilityIdentifier("detail.library.retry")
                } else if canRequest || canCheckBeforeRequest {
                    Button(requestLabel, systemImage: "plus") { beginRequest() }
                        .accessibilityIdentifier("detail.library.request")
                }
                if status?.isInProgress == true || state.mediaLifecycleError != nil { refreshButton }
                if status?.canDeleteRequest == true {
                    Button(localized(status?.isInProgress == true ? "Cancel library request" : "Remove library request"),
                           systemImage: "xmark", role: .destructive) { wrapper.removeLibraryRequest() }
                        .accessibilityIdentifier("detail.library.remove")
                }
            }
        }
        Button("About library requests", systemImage: "questionmark.circle") { showHelp = true }
    }

    private var refreshButton: some View {
        Button("Check again", systemImage: "arrow.clockwise") { wrapper.refreshLibraryAvailability() }
            .accessibilityIdentifier("detail.library.refresh")
    }
    private var helpText: String {
        var lines = [badgeText]
        if statusText != badgeText { lines.append(statusText) }
        if hasRequestRoute {
            lines.append(localized("Requests a copy for your media server through Seerr. This does not download to your phone or add to your watchlist."))
        }
        if lookupFailed { lines.append(localized("No request was sent. You can still watch streams.")) }
        if status?.canDeleteRequest == true { lines.append(localized("Downloaded files stay in your library.")) }
        return lines.joined(separator: "\n\n")
    }
    private func localized(_ key: String) -> String {
        appleLocalizedString(key, language: preferences.state.appLanguage.code)
    }
    private func beginRequest() {
        requestSeason = isSeries ? state.selectedSeason : nil
        if canCheckBeforeRequest {
            awaitingRequestCheck = true
            wrapper.refreshLibraryAvailability()
        } else { showConfirmation = true }
    }
    private func resetConfirmation() {
        awaitingRequestCheck = false
        showConfirmation = false
        requestSeason = nil
    }
}
