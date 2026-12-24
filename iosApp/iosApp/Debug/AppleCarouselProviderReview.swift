#if DEBUG && os(iOS)
import SwiftUI
import shared

/// Captured public provider records pass through the real extension parser,
/// installed-provider resolver and network image cache. No provider credentials
/// or personal account data are part of this review route.
struct AppleCarouselProviderReview: View {
    @State private var items: [MediaItem] = []
    @State private var failure = ""
    @State private var setupStep = "account"
    @StateObject private var presentation = HomeHeroPresentation()
    private let base = "http://127.0.0.1:18402"

    var body: some View {
        VStack(alignment: .leading, spacing: 18) {
            Text("Provider carousel regression check").font(.headline).padding(.horizontal)
            if let first = items.first, ProcessInfo.processInfo.arguments.contains("--torve-poster-to-detail") {
                NavigationStack {
                    VStack {
                        NavigationLink {
                            DetailScreen(mediaId: "", mediaType: "", extensionJSON: AppleCatalogueDetail.shared.encode(item: first),
                                         resolveCatalogue: true)
                        } label: {
                            PosterCard(item: first, preferSuppliedArtwork: true).frame(width: 135, height: 258)
                        }.accessibilityIdentifier("detailReview.poster")
                        Text(setupStep).accessibilityIdentifier("detailReview.status")
                    }
                    .task {
                        // Observe only. The production card has to do the preparation.
                        for _ in 0..<200 {
                            let selection = PhoneDetailPreparation.shared.selection(first, language: ApplePreferencesStore.shared.state.appLanguage.code)
                            if let address = selection.logoUrl, let url = URL(string: address) {
                                setupStep = "Metadata ready"
                                if let cached = AppleArtworkCache.memory.image(for: AppleClearLogo.url(url)),
                                   AppleClearLogo.accepts(cached.image) {
                                    setupStep = "Artwork ready"
                                    return
                                }
                            }
                            do { try await Task.sleep(for: .milliseconds(100)) } catch { return }
                        }
                    }
                }
            } else if !items.isEmpty {
                HomeHeroCarousel(items: items, open: { _ in }, presentation: presentation, automaticallyAdvances: false)
                Text(presentation.reviewState).font(.caption).accessibilityIdentifier("carouselProvider.state")
                Text(items.map(\.id).joined(separator: ",")).font(.caption2).accessibilityIdentifier("carouselProvider.ids")
            } else if !failure.isEmpty { Text(failure).accessibilityIdentifier("carouselProvider.failure") }
            else { ProgressView("Preparing captured provider records") }
            Spacer()
        }.padding(.top, 24).background(AppleAccessTheme.background.ignoresSafeArea()).preferredColorScheme(.dark)
            .task {
                do {
                    guard (try await AppleViewModels.shared.auth().getAuthenticatedUser())?.id == "native-local-library-review" else {
                        throw CocoaError(.validationMissingMandatoryProperty)
                    }
                    setupStep = "cache"
                    await AppleArtworkCache.shared.clear()
                    setupStep = "install"
                    let addons = AppleViewModels.shared.resolve(name: "AddonViewModel") as! AddonViewModel
                    let manifest = base + "/manifest.json"
                    addons.setInstallUrl(url: manifest); addons.installAddon()
                    var installed = false
                    for _ in 0..<100 {
                        let state = addons.state.value as! AddonUiState
                        if state.addons.contains(where: { $0.manifestUrl == manifest }) { installed = true; break }
                        try await Task.sleep(for: .milliseconds(100))
                    }
                    guard installed else {
                        let state = addons.state.value as! AddonUiState
                        failure = "Captured provider install failed: \(state.installError ?? "no installation result")"; return
                    }
                    setupStep = "records"
                    let (data, _) = try await URLSession.shared.data(from: URL(string: base + "/carousel.json")!)
                    let rows = try JSONSerialization.jsonObject(with: data) as! [[String: Any]]
                    let codec = AppleCatalogueDetail.shared
                    items = try rows.map { row in
                        let value = String(decoding: try JSONSerialization.data(withJSONObject: row["seed"]!), as: UTF8.self)
                        // Keep the original manifest's catalogue rating semantics.
                        // TMDB Addon catalogues put TMDB scores in imdbRating;
                        // its detail response supplies the actual IMDb score.
                        let seed = codec.extensionCatalogueSeed(value: value, type: row["type"] as! String, manifestId: row["manifestId"] as! String)
                        return codec.decode(value: codec.withExtensionSource(seedJSON: seed, manifestUrl: manifest))
                    }
                } catch {
                    let diagnostic = error as NSError
                    failure = "Captured provider setup failed at \(setupStep): \(diagnostic.domain) \(diagnostic.code)"
                }
            }
    }
}
#endif
