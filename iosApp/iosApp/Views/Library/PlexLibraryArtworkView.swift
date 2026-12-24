import SwiftUI
import UIKit
import ImageIO
import shared

/// Plex images use the saved server's headers and a separate memory-only cache.
/// They never enter the public metadata artwork cache or URLs containing tokens.
struct ServerLibraryArtworkView: View {
    let artwork: PlexLibraryArtwork?
    let scope: String
    var publicURL: String? = nil
    var fit = false
    var fallback: PlexLibraryArtwork? = nil
    var identity: String? = nil
    var onImage: ((UIImage?) -> Void)? = nil
    @State private var bitmap: UIImage?
    @State private var loadedKey: String?
    private var sources: [(artwork: PlexLibraryArtwork?, address: String)] {
        var values: [(PlexLibraryArtwork?, String)] = []
        if let artwork { values.append((artwork, artwork.url)) }
        if let fallback, !values.contains(where: { $0.1 == fallback.url }) { values.append((fallback, fallback.url)) }
        if let publicURL, !publicURL.isEmpty, !values.contains(where: { $0.1 == publicURL }) { values.append((nil, publicURL)) }
        return values
    }
    private var displayKey: String { scope + "|" + (identity ?? sources.first?.address ?? "") }
    private var key: String { displayKey + "|" + sources.map(\.address).joined(separator: "|") }

    var body: some View {
        GeometryReader { geometry in
            ZStack {
                Rectangle().fill(fit ? Color.clear : Color.primary.opacity(0.06))
                if loadedKey == displayKey, let bitmap {
                    Image(uiImage: bitmap).resizable().aspectRatio(contentMode: fit ? .fit : .fill)
                        .frame(width: geometry.size.width, height: geometry.size.height)
                } else {
                    if !fit { Image(systemName: "film").font(.title).foregroundStyle(.tertiary) }
                }
            }.frame(width: geometry.size.width, height: geometry.size.height).clipped()
        }
        .accessibilityHidden(true)
        .task(id: key) {
            if loadedKey != displayKey { bitmap = nil; loadedKey = nil }
            let features = AppleViewModels.shared.nativeFeatures()
            let owner = features.owner()
            let requestKey = key
            guard features.canOpenExternalLibrary() else { bitmap = nil; loadedKey = nil; onImage?(nil); return }
            // Only a catalogue hero without any server artwork can use the
            // public cache. Authenticated requests stay in PlexLibraryImages.
            if artwork == nil, fallback == nil, let url = AppleArtworkCache.publicImage(publicURL) {
                let result = try? await AppleArtworkCache.shared.image(for: url)
                guard !Task.isCancelled, requestKey == key, owner == features.owner(), features.canOpenExternalLibrary() else { return }
                if let result {
                    let image = UIImage(cgImage: result.image)
                    bitmap = image; loadedKey = displayKey; onImage?(image)
                    return
                }
            }
            let candidates = sources
            // A grid poster is already decoded. Paint it before waiting for the
            // larger hero, and keep it if the server's backdrop is unavailable.
            for (index, source) in candidates.enumerated() {
                if let cached = PlexLibraryImages.shared.cached(key: scope + "|" + source.address) {
                    bitmap = cached; loadedKey = displayKey; onImage?(cached)
                    if index == 0 { return }
                    break
                }
            }
            for source in candidates {
                let value = try? await PlexLibraryImages.shared.image(source.artwork, address: source.address, key: scope + "|" + source.address)
                guard !Task.isCancelled, requestKey == key, owner == features.owner(), features.canOpenExternalLibrary() else { return }
                if let value {
                    bitmap = value; loadedKey = displayKey; onImage?(value)
                    return
                }
            }
            if bitmap == nil { onImage?(nil) }
        }
    }
}

private final class PlexArtworkRedirectPolicy: NSObject, URLSessionTaskDelegate {
    func urlSession(_ session: URLSession, task: URLSessionTask, willPerformHTTPRedirection response: HTTPURLResponse,
                    newRequest request: URLRequest, completionHandler: @escaping (URLRequest?) -> Void) {
        completionHandler(nil)
    }
}

private struct PlexDecodedArtwork: @unchecked Sendable {
    let image: UIImage
    let cost: Int
}

@MainActor final class PlexLibraryImages {
    static let shared = PlexLibraryImages()
    private let cache = NSCache<NSString, UIImage>()
    private var inFlight: [String: Task<UIImage?, Error>] = [:]
    private let redirects = PlexArtworkRedirectPolicy()
    private lazy var session: URLSession = {
        let configuration = URLSessionConfiguration.ephemeral
        configuration.urlCache = nil
        configuration.httpCookieStorage = nil
        configuration.urlCredentialStorage = nil
        configuration.httpMaximumConnectionsPerHost = 6
        configuration.timeoutIntervalForRequest = 20
        return URLSession(configuration: configuration, delegate: redirects, delegateQueue: nil)
    }()

    init() { cache.totalCostLimit = 48 * 1024 * 1024 }

    func cached(key: String) -> UIImage? { cache.object(forKey: key as NSString) }

    func image(_ artwork: PlexLibraryArtwork?, address: String, key: String) async throws -> UIImage? {
        if let cached = cache.object(forKey: key as NSString) { return cached }
        if let task = inFlight[key] { return try await task.value }
        // Sharing a request prevents two views from retranscoding the same image.
        // Cancelling one view must not cancel the image another view still needs.
        let task = Task { () async throws -> UIImage? in
            for candidate in [address, artwork?.originalUrl].compactMap({ $0 }) {
                do {
                    if let image = try await download(artwork, address: candidate) {
                        cache.setObject(image, forKey: key as NSString, cost: image.cgImage.map { $0.bytesPerRow * $0.height } ?? 0)
                        return image
                    }
                } catch {
                    if Task.isCancelled { throw error }
                }
            }
            return nil
        }
        inFlight[key] = task
        defer { inFlight.removeValue(forKey: key) }
        return try await task.value
    }

    private func download(_ artwork: PlexLibraryArtwork?, address: String) async throws -> UIImage? {
        guard let url = URL(string: address), artwork != nil || url.scheme == "https" else { return nil }
        var request = URLRequest(url: url, cachePolicy: .reloadIgnoringLocalCacheData)
        for (header, value) in artwork?.requestHeaders() ?? [:] { request.setValue(value, forHTTPHeaderField: header) }
        let (data, response) = try await session.data(for: request)
        guard !Task.isCancelled, let response = response as? HTTPURLResponse, response.statusCode == 200,
              data.count <= 12 * 1024 * 1024 else { return nil }
        let decoded = await Task.detached(priority: .utility) { () -> PlexDecodedArtwork? in
            guard let source = CGImageSourceCreateWithData(data as CFData, nil),
                  let thumbnail = CGImageSourceCreateThumbnailAtIndex(source, 0, [
                kCGImageSourceCreateThumbnailFromImageAlways: true,
                kCGImageSourceThumbnailMaxPixelSize: 1280,
                kCGImageSourceCreateThumbnailWithTransform: true,
                  ] as CFDictionary) else { return nil }
            return PlexDecodedArtwork(image: UIImage(cgImage: thumbnail), cost: thumbnail.bytesPerRow * thumbnail.height)
        }.value
        guard !Task.isCancelled, let decoded else { return nil }
        return decoded.image
    }
}
