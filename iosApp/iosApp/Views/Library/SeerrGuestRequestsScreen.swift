import SwiftUI
import shared

struct SeerrGuestRequestsScreen: View {
    @State private var requests: [SeerrGuestRequest] = []
    @ObservedObject private var preferences = ApplePreferencesStore.shared

    var body: some View {
        List {
            if requests.isEmpty {
                ContentUnavailableView("No Seerr requests", systemImage: "tray.and.arrow.down",
                    description: Text("Use Request from Seerr on a movie or show to send your first request."))
            }
            ForEach(requests, id: \.key) { request in
                VStack(alignment: .leading, spacing: 5) {
                    Text(request.title).font(.headline)
                    if let season = request.season { Text("Season \(season.int32Value)").font(.subheadline) }
                    Label(status(request.state), systemImage: request.state == .available ? "checkmark.circle" : "clock")
                        .font(.caption).foregroundStyle(request.state == .available ? SVColor.emerald : Color.secondary)
                    if let url = URL(string: request.site) {
                        Text(SeerrRequestSite.label(url, names: preferences.state.seerrRequestDestinationNames))
                            .font(.caption).foregroundStyle(.secondary)
                    }
                }
                .padding(.vertical, 4)
            }
        }
        .listStyle(.insetGrouped).scrollContentBackground(.hidden).applePersonalBackground()
        .localizedNavigationTitle("Seerr requests")
        .task { await reload(force: false) }
        .refreshable { await reload(force: true) }
    }

    private func reload(force: Bool) async {
        let features = AppleViewModels.shared.nativeFeatures()
        let owner = features.owner()
        let cached = (try? await features.seerrGuestRequests()) ?? []
        guard !Task.isCancelled, owner == features.owner() else { return }
        requests = cached
        await SeerrGuestNotifications.shared.check(force: force)
        let updated = (try? await features.seerrGuestRequests()) ?? []
        guard !Task.isCancelled, owner == features.owner() else { return }
        requests = updated
    }

    private func status(_ state: MediaLifecycleState) -> LocalizedStringKey {
        switch state {
        case .available: return "Available"
        case .declined: return "Library request declined"
        case .pendingApproval: return "Waiting for approval"
        case .partiallyAvailable: return "Partially available"
        case .deleted: return "Library request removed"
        default: return "Request sent"
        }
    }
}
