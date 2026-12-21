#if DEBUG && os(iOS)
import SwiftUI
import shared

/// Deterministic provider-response samples in the production source picker.
/// No fixture URL is played or sent to a download service.
struct AppleSourceDiscoveryReview: View {
    private enum Response: String, Identifiable {
        case samples, empty, mixed, service, offline, timeout, access, missing
        var id: String { rawValue }
    }
    @State private var response: Response?

    private static let samples: [ParsedStream] = [
        sample("Treasure Maps", "Office Treasure sample", url: "https://panda.torve.app/u/fixture/nzb/one"),
        sample("videothek.io (NZB)", "Office Videothek sample", url: "https://videothek.io/fixture.nzb"),
        sample("[RD+] Torrentio", "Office Real-Debrid sample", hash: String(repeating: "a", count: 40)),
        sample("Independent provider", "Office source sample", hash: String(repeating: "b", count: 40))
    ]

    private static func sample(_ name: String, _ title: String, url: String? = nil, hash: String? = nil) -> ParsedStream {
        StreamParser.shared.parse(stream: StremioStream(name: name, title: title + "\nAudio: German, English",
            infoHash: hash, infoHashSnake: nil, hash: nil, fileIdx: nil, url: url, externalUrl: nil,
            magnet: nil, ytId: nil, behaviorHints: nil, description: nil), fallbackAddonName: "Panda", addonBaseUrl: "https://panda.torve.app")
    }

    var body: some View {
        NavigationStack {
            List {
                Button("Search episode samples") { response = .samples }
                Button("Search empty provider response") { response = .empty }
                ForEach([Response.mixed, .service, .offline, .timeout, .access, .missing]) { scenario in
                    Button(scenario.rawValue) { response = scenario }
                }
            }.navigationTitle("Source discovery check")
                .sheet(item: $response) { request in
                    ResponsePicker(scenario: request, onDismiss: { response = nil })
                }
        }.preferredColorScheme(.dark)
    }

    /// Keep response state inside the presented view, where SwiftUI observes it.
    /// The test releases each response explicitly; loading never depends on a timer.
    private struct ResponsePicker: View {
        let scenario: Response
        let onDismiss: () -> Void
        @State private var searching = true
        @State private var retrying = false
        @State private var streams: [ParsedStream] = []
        @State private var error: String?
        @State private var resolving = false
        @State private var preparing: PreparingStreamState?
        @State private var resolutionError: String?
        @State private var selectedTitle = ""

        private var stats: [ProviderSourceStat] {
            guard !searching, scenario != .missing || retrying else { return [] }
            let failure: SourceLookupFailure? = retrying ? nil :
                (scenario == .access ? .access : scenario == .timeout || scenario == .mixed ? .timeout : nil)
            var rows = [ProviderSourceStat(provider: "Sample A", found: failure == nil ? Int32(streams.count) : 0,
                cached: 0, responseMs: 980, failed: failure != nil, fromCache: false,
                requiresService: !retrying && scenario == .service, failure: failure, indexer: false)]
            if scenario == .mixed && !retrying {
                rows.append(ProviderSourceStat(provider: "Sample B", found: Int32(streams.count),
                    cached: 1, responseMs: 85, failed: false, fromCache: false, requiresService: false,
                    failure: nil, indexer: false))
            }
            return rows
        }

        var body: some View {
            StreamPickerView(streams: streams, isResolving: resolving, onStreamSelected: { stream in
                                 selectedTitle = stream.title
                                 resolving = true; resolutionError = nil
                             }, onDismiss: onDismiss,
                             isLoading: searching, searchError: error, onRetry: {
                                 streams = []; error = nil; retrying = true; searching = true
                                 resolutionError = nil
                             }, preparing: preparing, resolveError: resolutionError,
                             onCancelResolution: { resolving = false; preparing = nil; resolutionError = nil },
                             onRetryResolution: { resolving = true; resolutionError = nil },
                             sourceStatistics: stats, playbackContext: "sample.s1e3",
                             offline: scenario == .offline && !retrying)
                .safeAreaInset(edge: .bottom) {
                    if searching {
                        Button("Complete sample response") {
                            let noResults = scenario != .samples && scenario != .mixed && !retrying
                            streams = noResults ? [] : AppleSourceDiscoveryReview.samples
                            error = noResults ? (scenario == .missing ? "No source providers configured" : "No streams found") : nil
                            searching = false
                        }
                        .accessibilityIdentifier("sourceDiscovery.completeResponse")
                        .padding()
                    } else if resolving {
                        Button("Provider still preparing") {
                            resolving = false
                            preparing = PreparingStreamState(title: selectedTitle, startedAt: 0, attempt: 1, serviceName: "Source", canCancel: true)
                        }.padding()
                    } else if preparing != nil {
                        Button("Sample preparation failed") {
                            preparing = nil
                            resolutionError = PandaPreparationFailure.shared.message(code: "nzb_access_denied")
                        }.padding()
                    }
                }
        }
    }
}
#endif
