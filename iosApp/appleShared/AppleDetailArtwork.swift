import SwiftUI

struct AppleDetailArtworkPalette: Sendable {
    private let leading: SIMD3<Double>
    private let trailing: SIMD3<Double>

    static func load(from url: URL) async -> Self? {
        guard let bitmap = try? await AppleArtworkCache.shared.image(for: url) else { return nil }
        let image = bitmap.image
        return await Task.detached(priority: .utility) { sample(image) }.value
    }

    static func load(from image: CGImage) async -> Self? {
        await Task.detached(priority: .utility) { sample(image) }.value
    }

    func colors(in scheme: ColorScheme) -> [Color] {
        let light = scheme == .light
        let base = light ? SIMD3<Double>(0.96, 0.96, 0.97) : SIMD3<Double>(0.04, 0.05, 0.07)
        let amount = light ? 0.13 : 0.27
        return [leading, base, trailing].map { tint in
            let mixed = base + (tint - base) * amount
            return Color(red: mixed.x, green: mixed.y, blue: mixed.z)
        }
    }

    private static func sample(_ image: CGImage) -> Self? {
        let width = 12, height = 8
        var pixels = [UInt8](repeating: 0, count: width * height * 4)
        let decoded = pixels.withUnsafeMutableBytes { bytes in
            guard let context = CGContext(
                data: bytes.baseAddress, width: width, height: height, bitsPerComponent: 8,
                bytesPerRow: width * 4, space: CGColorSpaceCreateDeviceRGB(),
                bitmapInfo: CGImageAlphaInfo.premultipliedLast.rawValue | CGBitmapInfo.byteOrder32Big.rawValue
            ) else { return false }
            context.interpolationQuality = .medium
            context.draw(image, in: CGRect(x: 0, y: 0, width: CGFloat(width), height: CGFloat(height)))
            return true
        }
        guard decoded else { return nil }
        func color(columns: Range<Int>) -> SIMD3<Double> {
            var sum = SIMD3<Double>.zero
            var total = 0.0
            for y in 1..<(height - 1) {
                for x in columns {
                    let i = (y * width + x) * 4
                    let pixel = SIMD3(Double(pixels[i]), Double(pixels[i + 1]), Double(pixels[i + 2])) / 255
                    let weight = 0.25 + max(pixel.x, pixel.y, pixel.z) - min(pixel.x, pixel.y, pixel.z)
                    sum += pixel * weight
                    total += weight
                }
            }
            return sum / total
        }
        return Self(leading: color(columns: 1..<6), trailing: color(columns: 6..<11))
    }
}

struct AppleDetailColorBackground: View {
    @Environment(\.colorScheme) private var scheme
    @ObservedObject private var appearance = AppleBackgroundStore.shared
    var palette: AppleDetailArtworkPalette?

    var body: some View {
        if appearance.preset == .standard, let palette {
            LinearGradient(colors: palette.colors(in: scheme), startPoint: .topLeading, endPoint: .bottomTrailing)
                .ignoresSafeArea().allowsHitTesting(false).accessibilityHidden(true)
        } else {
            AppleAppBackground()
        }
    }
}

struct AppleDetailArtworkFade: View {
    var gradual: Bool = false

    var body: some View {
        LinearGradient(stops: gradual ? [
            .init(color: .black, location: 0),
            .init(color: .black, location: 0.21),
            .init(color: .black.opacity(0.94), location: 0.32),
            .init(color: .black.opacity(0.77), location: 0.45),
            .init(color: .black.opacity(0.51), location: 0.58),
            .init(color: .black.opacity(0.27), location: 0.70),
            .init(color: .black.opacity(0.10), location: 0.82),
            .init(color: .black.opacity(0.02), location: 0.93),
            .init(color: .clear, location: 1)
        ] : [
            .init(color: .black, location: 0),
            .init(color: .black, location: 0.37),
            .init(color: .black.opacity(0.42), location: 0.72),
            .init(color: .clear, location: 1)
        ], startPoint: .top, endPoint: .bottom)
    }
}

#if os(tvOS)
struct AppleTVDetailArtwork: View {
    let url: URL?
    let useArtworkColors: Bool
    @State private var palette: AppleDetailArtworkPalette?
    @State private var paletteURL: URL?

    var body: some View {
        ZStack(alignment: .top) {
            AppleDetailColorBackground(palette: paletteURL == url ? palette : nil)
            if let url {
                GeometryReader { geometry in
                    let height = geometry.size.height * 0.76
                    AppleCachedImage(url: url) { image in
                        image.resizable().scaledToFill()
                            .frame(width: geometry.size.width, height: height, alignment: .topTrailing)
                            .clipped()
                            .overlay {
                                LinearGradient(colors: [.black.opacity(0.9), .black.opacity(0.4), .clear],
                                    startPoint: .leading, endPoint: .trailing)
                            }
                            .mask { AppleDetailArtworkFade() }
                    } placeholder: { Color.clear }
                }.ignoresSafeArea()
            }
        }
        .allowsHitTesting(false).accessibilityHidden(true)
        .task(id: useArtworkColors ? url : nil) {
            guard useArtworkColors, let url else { return }
            let colors = await AppleDetailArtworkPalette.load(from: url)
            guard !Task.isCancelled else { return }
            palette = colors
            paletteURL = url
        }
    }
}
#endif
