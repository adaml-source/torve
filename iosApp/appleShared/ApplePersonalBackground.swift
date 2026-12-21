import SwiftUI
import CryptoKit
import ImageIO
import UniformTypeIdentifiers
import shared

enum AppleBackgroundPreset: String, CaseIterable, Identifiable {
    case standard, gold, ocean, orchid, forest, ember, image
    var id: String { rawValue }
    var title: String {
        switch self {
        case .standard: return "Default"
        case .gold: return "Golden glow"
        case .ocean: return "Ocean glow"
        case .orchid: return "Orchid glow"
        case .forest: return "Forest glow"
        case .ember: return "Ember glow"
        case .image: return "Your image"
        }
    }
    var tint: Color {
        switch self {
        case .gold: return Color(red: 0.85, green: 0.6, blue: 0.12)
        case .ocean: return Color(red: 0.05, green: 0.42, blue: 0.85)
        case .orchid: return Color(red: 0.62, green: 0.22, blue: 0.75)
        case .forest: return Color(red: 0.04, green: 0.57, blue: 0.35)
        case .ember: return Color(red: 0.8, green: 0.22, blue: 0.15)
        default: return .clear
        }
    }
}

/// An account/profile-local appearance preference. Personal photographs are
/// normalized, saved outside cloud backup, and never sent to a Torve service.
@MainActor final class AppleBackgroundStore: ObservableObject {
    static let shared = AppleBackgroundStore()
    @Published private(set) var preset: AppleBackgroundPreset = .standard
    @Published private(set) var bitmap: CGImage?
    @Published private(set) var busy = false
    @Published private(set) var error: String?
    private var owner = ""
    private var operation = UUID()
    private var key: String { "Torve.PersonalBackground.v1." + owner }
    private var directory: URL {
        FileManager.default.urls(for: .applicationSupportDirectory, in: .userDomainMask)[0]
            .appendingPathComponent("PersonalBackgrounds", isDirectory: true)
    }
    private var imageURL: URL { directory.appendingPathComponent(owner + ".jpg") }
    func activate(owner value: String) {
        let digest = SHA256.hash(data: Data(value.utf8)).map { String(format: "%02x", $0) }.joined()
        guard digest != owner else { return }
        owner = digest; operation = UUID(); busy = false; error = nil; bitmap = nil
        preset = AppleBackgroundPreset(rawValue: UserDefaults.standard.string(forKey: key) ?? "") ?? .standard
        let url = imageURL, expected = owner
        Task {
            let result = await Task.detached(priority: .utility) { Self.readImage(url) }.value
            guard owner == expected else { return }
            bitmap = result
            if preset == .image && result == nil { select(.standard) }
        }
    }
    func select(_ value: AppleBackgroundPreset) {
        guard value != .image || bitmap != nil else { return }
        if busy { operation = UUID(); busy = false }
        preset = value; UserDefaults.standard.set(value.rawValue, forKey: key)
    }
    func removeImage() {
        operation = UUID(); busy = false; bitmap = nil; error = nil
        try? FileManager.default.removeItem(at: imageURL)
        if preset == .image { select(.standard) }
    }
    func importFile(_ url: URL) async {
        await importImage {
            let access = url.startAccessingSecurityScopedResource()
            defer { if access { url.stopAccessingSecurityScopedResource() } }
            let size = try url.resourceValues(forKeys: [.fileSizeKey]).fileSize ?? 0
            guard size <= 20 * 1024 * 1024 else { throw BackgroundError.tooLarge }
            return try Data(contentsOf: url, options: .mappedIfSafe)
        }
    }
    func importAddress(_ text: String) async {
        guard let url = URL(string: text.trimmingCharacters(in: .whitespacesAndNewlines)),
              url.scheme?.lowercased() == "https", url.host != nil, url.user == nil, url.password == nil else {
            error = "Enter an HTTPS address for an image."; return
        }
        let token = begin(), expected = owner
        do {
            let configuration = URLSessionConfiguration.ephemeral
            configuration.timeoutIntervalForResource = 45
            configuration.httpCookieStorage = nil; configuration.urlCredentialStorage = nil
            let session = URLSession(configuration: configuration)
            defer { session.invalidateAndCancel() }
            let (bytes, response) = try await session.bytes(from: url)
            guard let response = response as? HTTPURLResponse, (200..<300).contains(response.statusCode),
                  response.expectedContentLength <= 20 * 1024 * 1024 else { throw BackgroundError.invalidImage }
            var data = Data()
            for try await byte in bytes {
                guard data.count < 20 * 1024 * 1024 else { throw BackgroundError.tooLarge }
                data.append(byte)
            }
            try await finish(data: data, owner: expected, token: token)
        } catch { fail(error, owner: expected, token: token) }
    }
    private func importImage(_ read: @escaping @Sendable () throws -> Data) async {
        let token = begin(), expected = owner
        do {
            let data = try await Task.detached(priority: .userInitiated, operation: read).value
            try await finish(data: data, owner: expected, token: token)
        } catch { fail(error, owner: expected, token: token) }
    }
    private func begin() -> UUID { operation = UUID(); busy = true; error = nil; return operation }
    private func finish(data: Data, owner expected: String, token: UUID) async throws {
        let result = try await Task.detached(priority: .userInitiated) { try Self.normalize(data) }.value
        guard owner == expected, operation == token else { return }
        var folder = directory
        try FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true)
        var values = URLResourceValues(); values.isExcludedFromBackup = true
        try folder.setResourceValues(values)
        try result.write(to: imageURL, options: .atomic)
        bitmap = Self.readImage(imageURL); busy = false; select(.image)
    }
    private func fail(_ value: Error, owner expected: String, token: UUID) {
        guard owner == expected, operation == token else { return }
        busy = false; error = (value as? BackgroundError)?.message ?? "This image could not be imported. Try another image."
    }
    private nonisolated static func readImage(_ url: URL) -> CGImage? {
        guard let source = CGImageSourceCreateWithURL(url as CFURL, nil) else { return nil }
        return CGImageSourceCreateImageAtIndex(source, 0, nil)
    }
    private nonisolated static func normalize(_ data: Data) throws -> Data {
        guard data.count <= 20 * 1024 * 1024 else { throw BackgroundError.tooLarge }
        guard let source = CGImageSourceCreateWithData(data as CFData, nil),
              let image = CGImageSourceCreateThumbnailAtIndex(source, 0, [
                kCGImageSourceCreateThumbnailFromImageAlways: true,
                kCGImageSourceCreateThumbnailWithTransform: true,
                kCGImageSourceThumbnailMaxPixelSize: 2560] as CFDictionary) else { throw BackgroundError.invalidImage }
        let output = NSMutableData()
        guard let destination = CGImageDestinationCreateWithData(output, UTType.jpeg.identifier as CFString, 1, nil) else { throw BackgroundError.invalidImage }
        CGImageDestinationAddImage(destination, image, [kCGImageDestinationLossyCompressionQuality: 0.86] as CFDictionary)
        guard CGImageDestinationFinalize(destination) else { throw BackgroundError.invalidImage }
        return output as Data
    }
    private enum BackgroundError: Error, Equatable {
        case tooLarge, invalidImage
        var message: String { self == .tooLarge ? "Choose an image smaller than 20 MB." : "Choose a valid image file." }
    }
}

struct AppleAppBackground: View {
    @ObservedObject private var store = AppleBackgroundStore.shared
    @Environment(\.colorScheme) private var scheme
    var preset: AppleBackgroundPreset? = nil
    var body: some View {
        let value = preset ?? store.preset
        GeometryReader { geometry in
            ZStack {
                AppleAccessTheme.background
                if value == .image, let image = store.bitmap {
                    Image(decorative: image, scale: 1).resizable().scaledToFill()
                        .frame(width: geometry.size.width, height: geometry.size.height).clipped()
                    (scheme == .dark ? Color.black.opacity(0.72) : Color.white.opacity(0.82))
                } else if value != .standard {
                    RadialGradient(colors: [value.tint.opacity(scheme == .dark ? 0.32 : 0.18), .clear],
                        center: .topLeading, startRadius: 0, endRadius: max(geometry.size.width, geometry.size.height) * 0.9)
                    RadialGradient(colors: [value.tint.opacity(scheme == .dark ? 0.14 : 0.08), .clear],
                        center: .bottomTrailing, startRadius: 0, endRadius: max(geometry.size.width, geometry.size.height) * 0.65)
                }
            }
        }.ignoresSafeArea().allowsHitTesting(false).accessibilityHidden(true)
    }
}

extension View {
    func applePersonalBackground(artworkPalette: AppleDetailArtworkPalette? = nil) -> some View {
        self.appleTransparentScrollContent().background {
            if let artworkPalette { AppleDetailColorBackground(palette: artworkPalette) }
            else { AppleAppBackground() }
        }
            .task(id: AppleViewModels.shared.nativeFeatures().owner()) {
                AppleBackgroundStore.shared.activate(owner: AppleViewModels.shared.nativeFeatures().owner())
            }
    }
    @ViewBuilder private func appleTransparentScrollContent() -> some View {
        #if os(iOS)
        self.scrollContentBackground(.hidden)
        #else
        self
        #endif
    }
}

struct AppleBackgroundSettings: View {
    @ObservedObject private var store = AppleBackgroundStore.shared
    #if os(iOS)
    @State private var importing = false
    #endif
    @State private var address = ""
    @State private var enteringAddress = false
    private var optionWidth: CGFloat {
        #if os(tvOS)
        260
        #else
        150
        #endif
    }
    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 24) {
                Text("Choose a subtle glow or your own image. Images stay on this device.").foregroundStyle(.secondary)
                AppleAppBackground().frame(height: 180).clipShape(RoundedRectangle(cornerRadius: 20))
                    .overlay(Text("Torve").font(AppleTypography.largeTitle.weight(.semibold))).accessibilityLabel("Background preview")
                LazyVGrid(columns: [GridItem(.adaptive(minimum: optionWidth))], spacing: 16) {
                    ForEach(AppleBackgroundPreset.allCases.filter { $0 != .image || store.bitmap != nil }) { value in
                        Button { store.select(value) } label: {
                            HStack { Circle().fill(value == .standard ? .gray : value == .image ? .secondary : value.tint).frame(width: 16, height: 16)
                                Text(value.title).lineLimit(1).minimumScaleFactor(0.85); Spacer(minLength: 0)
                                if store.preset == value { Image(systemName: "checkmark") }
                            }.frame(height: 36)
                        }.buttonStyle(AppleBackgroundOptionStyle(selected: store.preset == value))
                            .accessibilityIdentifier("background." + value.rawValue)
                            .accessibilityAddTraits(store.preset == value ? .isSelected : [])
                    }
                }
                #if os(iOS)
                Button { importing = true } label: { Label("Choose your image", systemImage: "photo") }
                    .accessibilityIdentifier("background.import")
                #else
                Button("Use your own image") { enteringAddress.toggle() }.accessibilityIdentifier("background.import")
                if enteringAddress {
                TextField("HTTPS image address", text: $address).appleTVTextEntry("HTTPS image address", text: $address).textContentType(.URL)
                    .accessibilityIdentifier("background.imageAddress")
                Button("Use image") { Task { await store.importAddress(address); if store.error == nil { address = "" } } }
                    .disabled(address.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty || store.busy)
                Text("Apple TV can download a background from a direct image address.").font(AppleTypography.callout).foregroundStyle(.secondary)
                }
                #endif
                if store.busy { ProgressView("Importing image…") }
                if let error = store.error { AppleUIText(error).foregroundStyle(.red).accessibilityIdentifier("background.error") }
                if store.bitmap != nil { Button("Remove your image", role: .destructive) { store.removeImage() } }
            }.padding(32).frame(maxWidth: 960)
                .frame(maxWidth: .infinity, alignment: .leading)
        }.applePersonalBackground()
        #if os(iOS)
        .navigationTitle("App background").navigationBarTitleDisplayMode(.inline)
        .fileImporter(isPresented: $importing, allowedContentTypes: [.image]) { result in
            if case .success(let url) = result { Task { await store.importFile(url) } }
        }
        #endif
    }
}

private struct AppleBackgroundOptionStyle: ButtonStyle {
    let selected: Bool
    @Environment(\.isFocused) private var focused
    func makeBody(configuration: Configuration) -> some View {
        #if os(tvOS)
        configuration.label.font(TVLayout.controlFont)
            .foregroundStyle(AppleAccessTheme.text).padding(.horizontal, 20)
            .frame(maxWidth: .infinity, minHeight: TVLayout.controlHeight)
            .modifier(AppleGlassSurface(radius: 20, active: focused || selected, interactive: false))
            .opacity(configuration.isPressed ? 0.8 : 1).focusEffectDisabled()
        #else
        configuration.label.font(.system(size: size, weight: .medium))
            .foregroundStyle(AppleAccessTheme.text).padding(.horizontal, 14).padding(.vertical, 10)
            .frame(maxWidth: .infinity)
            .background(AppleAccessTheme.surface.opacity(0.85), in: RoundedRectangle(cornerRadius: 14))
            .overlay(RoundedRectangle(cornerRadius: 14).strokeBorder(focused ? Color.white : selected ? AppleAccessTheme.accent : AppleAccessTheme.border, lineWidth: focused ? 2 : 1))
            .opacity(configuration.isPressed ? 0.8 : 1)
            #if os(tvOS)
            .focusEffectDisabled()
            #endif
        #endif
    }
    private var size: CGFloat {
        #if os(tvOS)
        22
        #else
        15
        #endif
    }
}
