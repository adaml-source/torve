#if DEBUG && os(iOS)
import SwiftUI
import shared
import CryptoKit

@MainActor enum AppleHomeCarouselTrace {
    static var enabled: Bool { ProcessInfo.processInfo.arguments.contains("--torve-home-carousel-lifecycle-review") }
    static func hash(_ value: String) -> String {
        SHA256.hash(data: Data(value.utf8)).prefix(8).map { String(format: "%02x", $0) }.joined()
    }
    static func record(_ event: String, _ fields: [String: Any] = [:]) {
        guard enabled else { return }
        var row = fields; row["event"] = event; row["time"] = ProcessInfo.processInfo.systemUptime
        let file = FileManager.default.urls(for: .documentDirectory, in: .userDomainMask)[0].appendingPathComponent("home-carousel-trace.jsonl")
        guard var data = try? JSONSerialization.data(withJSONObject: row, options: .sortedKeys) else { return }
        data.append(10)
        if !FileManager.default.fileExists(atPath: file.path) { FileManager.default.createFile(atPath: file.path, contents: nil) }
        guard let handle = try? FileHandle(forWritingTo: file) else { return }
        defer { try? handle.close() }; do { try handle.seekToEnd(); try handle.write(contentsOf: data) } catch { }
    }
}

/// Uses ContentView/HomeScreen and their actual view models, without injecting a
/// carousel or prepared titles. Account calls stay in the isolated test backend.
struct AppleHomeCarouselLifecycleReview: View {
    @State private var ready = false
    @State private var failure = ""
    var body: some View {
        Group {
            if ready { ContentView(initialTab: .home) }
            else if !failure.isEmpty { Text(failure).accessibilityIdentifier("homeLifecycle.failure") }
            else { ProgressView("Preparing full Home check") }
        }.task {
            do {
                guard (try await AppleViewModels.shared.auth().getAuthenticatedUser())?.id == "native-local-library-review" else {
                    throw CocoaError(.validationMissingMandatoryProperty)
                }
                let preferences = ApplePreferencesStore.shared
                preferences.vm.setTmdbCatalogueEnabled(enabled: false)
                if ProcessInfo.processInfo.arguments.contains("--torve-home-startup-warm") {
                    AppleHomeCarouselTrace.record("session", ["warm": true]); ready = true; return
                }
                let live = ProcessInfo.processInfo.arguments.contains("--torve-home-carousel-live")
                let manifest: String
                if ProcessInfo.processInfo.arguments.contains("--torve-home-startup-cache-review") {
                    manifest = "http://127.0.0.1:18403/manifest.json"
                } else if live {
                    let file = FileManager.default.urls(for: .documentDirectory, in: .userDomainMask)[0].appendingPathComponent("carousel-home-provider.private.json")
                    let value = try JSONSerialization.jsonObject(with: Data(contentsOf: file)) as! [String: String]
                    manifest = value["manifest"]!; try FileManager.default.removeItem(at: file)
                } else { manifest = "http://127.0.0.1:18403/manifest.json" }
                let addons = AppleViewModels.shared.resolve(name: "AddonViewModel") as! AddonViewModel
                addons.setInstallUrl(url: manifest); addons.installAddon()
                var installed = false
                for _ in 0..<120 {
                    if (addons.state.value as! AddonUiState).addons.contains(where: { $0.manifestUrl == manifest }) { installed = true; break }
                    try await Task.sleep(for: .milliseconds(100))
                }
                guard installed else { throw CocoaError(.fileReadUnknown) }
                await AppleArtworkCache.shared.clear()
                AppleHomeCarouselTrace.record("session", ["live": live]); ready = true
            } catch {
                let e = error as NSError
                failure = "Full Home setup failed: \(e.domain) \(e.code)"
            }
        }
    }
}
#endif
