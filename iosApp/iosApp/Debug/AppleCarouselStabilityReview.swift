#if DEBUG && os(iOS)
import SwiftUI
import shared

/// Controlled asynchronous responses exercise the production queue and renderer.
/// Original test bitmaps are generated locally; no live account data is modified.
struct AppleCarouselStabilityReview: View {
    @StateObject private var network: CarouselReviewResponses
    @StateObject private var presentation: HomeHeroPresentation
    @State private var items: [MediaItem]

    init() {
        let responses = CarouselReviewResponses()
        _network = StateObject(wrappedValue: responses)
        _presentation = StateObject(wrappedValue: HomeHeroPresentation(resolve: { item, _ in
            await responses.detail(item)
        }, loadImage: { url in await responses.image(url) }, cache: nil, loadCachedImage: { _ in nil }))
        _items = State(initialValue: (0..<7).map { responses.seed($0) })
    }
    var body: some View {
        VStack(alignment: .leading, spacing: 18) {
            Text("Carousel loading check").font(.headline).padding(.horizontal)
            HomeHeroCarousel(items: items, open: { _ in }, presentation: presentation,
                automaticallyAdvances: ProcessInfo.processInfo.arguments.contains("--torve-carousel-auto"))
            Text(presentation.reviewState).font(.caption).accessibilityIdentifier("carouselReview.state")
            Text(String(network.resolved)).accessibilityIdentifier("carouselReview.resolved")
            Button("Release delayed responses") { network.release = true; network.releaseImages = true; network.releaseLogos = true }.accessibilityIdentifier("carouselReview.release")
            Button("Release backdrop images") { network.releaseImages = true }.accessibilityIdentifier("carouselReview.releaseImages")
            Button("Release logos") { network.releaseLogos = true }.accessibilityIdentifier("carouselReview.releaseLogos")
            Button("Replace the first titles") { items = Array(items.dropFirst(2)) }.accessibilityIdentifier("carouselReview.replaceItems")
            Spacer()
        }.padding(.top, 24).background(AppleAccessTheme.background.ignoresSafeArea()).preferredColorScheme(.dark)
    }
}

@MainActor private final class CarouselReviewResponses: ObservableObject {
    @Published var resolved = 0
    var release = !ProcessInfo.processInfo.arguments.contains("--torve-carousel-slow")
    var releaseImages = !ProcessInfo.processInfo.arguments.contains("--torve-carousel-slow-artwork")
    var releaseLogos = !ProcessInfo.processInfo.arguments.contains("--torve-carousel-slow-logos")
    private let onlyFirstBackdrop = ProcessInfo.processInfo.arguments.contains("--torve-carousel-only-first-backdrop")
    private let missing = ProcessInfo.processInfo.arguments.contains("--torve-carousel-missing-logo")
    private let names = ["AURORA", "FALCON", "ORBIT", "NORTH STAR", "VELVET", "ECHO", "MARINER"]
    private var images: [String: AppleArtworkBitmap] = [:]

    func seed(_ index: Int) -> MediaItem {
        decode(["id": "hero-review-\(index)", "type": "MOVIE", "title": names[index], "year": 2026,
                "backdropUrl": "https://carousel-fixture.invalid/backdrop-\(index)",
                "ratings": ["tmdbScore": 6.0]])
    }
    func detail(_ item: MediaItem) async -> MediaItem {
        while !release && !Task.isCancelled { try? await Task.sleep(for: .milliseconds(100)) }
        let index = Int(item.id.replacingOccurrences(of: "hero-review-", with: "")) ?? 0
        do { try await Task.sleep(for: .milliseconds(index % 2 == 0 ? 80 : 350)) } catch { return item }
        resolved += 1
        return decode(["id": item.id, "type": "MOVIE", "title": item.title, "year": 2026,
                       "backdropUrl": "https://carousel-fixture.invalid/backdrop-\(index)",
                       "overview": "An expedition leaves the last outpost before winter. Across the frozen horizon, the crew finds traces of a lost observatory, an unexpected signal and the map that could bring them safely home.",
                       "logoUrl": "https://carousel-fixture.invalid/\(missing ? "missing" : "logo")-\(index)",
                       "ratings": ["tmdbScore": 6.0, "imdbScore": index % 2 == 0 ? 8.0 : 9.0]])
    }
    func image(_ url: URL) async -> AppleArtworkBitmap? {
        let index = Int(url.lastPathComponent.split(separator: "-").last ?? "0") ?? 0
        if onlyFirstBackdrop && index > 0 && url.lastPathComponent.hasPrefix("backdrop") { return nil }
        while !releaseImages && url.lastPathComponent.hasPrefix("backdrop") && !Task.isCancelled {
            try? await Task.sleep(for: .milliseconds(100))
        }
        while !releaseLogos && url.lastPathComponent.hasPrefix("logo") && !Task.isCancelled {
            try? await Task.sleep(for: .milliseconds(100))
        }
        if url.lastPathComponent.hasPrefix("missing") { return nil }
        if let image = images[url.absoluteString] { return image }
        do { try await Task.sleep(for: .milliseconds(120)) } catch { return nil }
        let logo = url.lastPathComponent.hasPrefix("logo")
        let format = UIGraphicsImageRendererFormat(); format.opaque = !logo; format.scale = 1
        let size = logo ? CGSize(width: 640, height: 160) : CGSize(width: 1024, height: 600)
        let image = UIGraphicsImageRenderer(size: size, format: format).image { context in
            if logo {
                let text = names[index] as NSString
                text.draw(in: CGRect(x: 28, y: 44, width: 590, height: 105), withAttributes: [
                    .font: UIFont.boldSystemFont(ofSize: 72), .foregroundColor: UIColor.white])
            } else {
                UIColor(hue: CGFloat(index) / 8, saturation: 0.55, brightness: 0.4, alpha: 1).setFill()
                context.fill(CGRect(origin: .zero, size: size))
                UIColor.white.withAlphaComponent(0.1).setFill()
                context.cgContext.fillEllipse(in: CGRect(x: 600, y: -120, width: 600, height: 600))
            }
        }
        guard let cgImage = image.cgImage else { return nil }
        let bitmap = AppleArtworkBitmap(cgImage, expiresAt: Date().addingTimeInterval(3600))
        images[url.absoluteString] = bitmap
        return bitmap
    }
    private func decode(_ data: [String: Any]) -> MediaItem {
        AppleCatalogueDetail.shared.decode(value: String(decoding: try! JSONSerialization.data(withJSONObject: data), as: UTF8.self))
    }
}
#endif
