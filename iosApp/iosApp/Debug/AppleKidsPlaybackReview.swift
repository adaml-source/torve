#if DEBUG && os(iOS)
import SwiftUI
import shared

/// Isolated account, real source repository, DetailScreen handoff, Family gate
/// and AVPlayer. Only the addon/metadata/provider responses use local fixtures.
struct AppleKidsPlaybackReview: View {
    @State private var ready = false
    @State private var failure = ""
    @StateObject private var profile = ProfileViewModelWrapper()
    static let flag = "--torve-kids-playback-review"
    static let seed = #"{"id":"863","tmdbId":863,"imdbId":"tt0120363","type":"MOVIE","title":"Toy Story 2","year":1999}"#
    var body: some View {
        Group {
            if ready {
                AppleFamilyGate {
                    NavigationStack {
                        DetailScreen(mediaId: "863", mediaType: "movie", extensionJSON: Self.seed)
                    }.environment(AppRouter()).iosRetainedPlayback()
                }
            } else if !failure.isEmpty { Text(failure) }
            else { ProgressView("Preparing isolated G playback check") }
        }.preferredColorScheme(.dark).task {
            do {
                let auth = AppleViewModels.shared.auth()
                if (try await auth.getCurrentUser()) == nil {
                    let signed = try await auth.signInViaPairing(accessToken: "kids-local-only-access", refreshToken: "kids-local-only-refresh",
                        expiresInSeconds: 3600, userId: "kids-playback-local", email: "kids@example.invalid", displayName: "Local playback check", isVerified: true, deviceId: nil)
                    guard signed.success else { throw CocoaError(.validationMissingMandatoryProperty) }
                }
                let controls = AppleViewModels.shared.familyControls()
                try await controls.initialize()
                let addons = AppleViewModels.shared.resolve(name: "AddonViewModel") as! AddonViewModel
                addons.setInstallUrl(url: "https://kids-source.invalid/manifest.json")
                addons.installAddon()
                for _ in 0..<200 {
                    let state = addons.state.value as! AddonUiState
                    if state.addons.contains(where: { $0.manifest.id == "kids-fixture" }) { break }
                    try await Task.sleep(for: .milliseconds(100))
                }
                let state = addons.state.value as! AddonUiState
                guard state.addons.contains(where: { $0.manifest.id == "kids-fixture" }) else {
                    Self.save(["phase": "extension-install", "errorKey": state.error ?? "", "complete": true, "passed": false])
                    return
                }
                profile.loadProfiles()
                for _ in 0..<150 {
                    if let active = profile.state.activeProfile {
                        profile.setContentRating(id: active.id, rating: .g); break
                    }
                    try await Task.sleep(for: .milliseconds(100))
                }
                for _ in 0..<150 {
                    if (controls.state.value as! FamilyAccessState).profileContentRating == .g {
                        Self.save(["phase": "ready", "complete": false]); ready = true; return
                    }
                    try await Task.sleep(for: .milliseconds(100))
                }
                Self.save(["phase": "set-rating", "hasProfile": profile.state.activeProfile != nil,
                           "errorKey": profile.state.error ?? "", "complete": true, "passed": false])
                return
            } catch { failure = "Local G profile setup failed"; Self.save(["phase":"setup-failed", "complete":true, "passed":false]) }
        }
    }
    @MainActor static func save(_ report: [String: Any]) {
        if let data = try? JSONSerialization.data(withJSONObject: report, options: [.sortedKeys]) {
            try? data.write(to: FileManager.default.urls(for: .documentDirectory, in: .userDomainMask)[0].appendingPathComponent("kids-playback.json"), options: .atomic)
        }
    }
    @MainActor private static var started = false
    @MainActor static func exercise(_ wrapper: DetailViewModelWrapper) async {
        guard ProcessInfo.processInfo.arguments.contains(flag), !started else { return }
        started = true
        let switchProfile = ProcessInfo.processInfo.arguments.contains("--kids-switch-profile")
        var report: [String: Any] = ["complete":false,"passed":false,"switchProfile":switchProfile]
        func mark(_ phase: String) { report["phase"] = phase; save(report) }
        func wait(_ seconds: Int, _ condition: () -> Bool) async -> Bool {
            for _ in 0..<(seconds*5) {
                if Task.isCancelled { return false }
                if condition() { return true }
                try? await Task.sleep(for: .milliseconds(200))
            }
            return false
        }
        mark("loading-detail")
        guard await wait(15, { wrapper.state.mediaItem != nil }) else { mark("detail-failed"); return }
        wrapper.viewModel.fetchStreams(season: nil, episode: nil, forceManualPick: true)
        guard await wait(40, { !wrapper.state.isLoadingStreams && !wrapper.state.streams.isEmpty }),
              let stream = wrapper.state.streams.first else {
            report["complete"] = true; report["sourceError"] = wrapper.state.streamsError ?? ""
            report["sourceHint"] = wrapper.state.streamsErrorHint ?? ""; mark("sources-failed"); return
        }
        report["sourceCount"] = wrapper.state.streams.count; mark("resolving")
        wrapper.resolveStream(stream)
        let session = iOSPlaybackSession.shared
        guard await wait(35, { session.showPlayer && session.engine.position >= 3 && session.engine.playing && !session.engine.buffering }) else {
            report["complete"] = true; report["resolveError"] = wrapper.state.resolveError ?? ""
            report["engine"] = session.engine.reviewState
            report["urlApprovalMissing"] = !AppleViewModels.shared.familyControls().playbackAllowed(url: session.request?.url ?? "")
            report["titleAllowed"] = wrapper.state.mediaItem.map { AppleViewModels.shared.familyControls().allows(item: $0, source: nil) } ?? false
            mark("playback-failed"); return
        }
        let controls = AppleViewModels.shared.familyControls()
        let url = session.request?.url ?? ""
        report["playing"] = session.engine.playing
        report["position"] = session.engine.position
        report["urlApprovalMissing"] = !controls.playbackAllowed(url: url)
        report["titleAllowed"] = wrapper.state.mediaItem.map { controls.allows(item: $0, source: nil) } ?? false
        report["unrelatedURLDenied"] = !controls.playbackAllowed(url: "http://127.0.0.1:18272/unapproved.mp4")
        report["profileRating"] = (controls.state.value as! FamilyAccessState).profileContentRating?.name ?? ""
        mark("playing")
        try? await Task.sleep(for: .seconds(3))
        let profiles = AppleViewModels.shared.resolve(name: "ProfileViewModel") as! ProfileViewModel
        profiles.loadProfiles()
        let previousOwner = AppleViewModels.shared.nativeFeatures().owner()
        if switchProfile {
            profiles.createProfile(name: "Other child", avatarIndex: 0)
            if await wait(12, { (profiles.state.value as! ProfileUiState).profiles.contains { $0.name == "Other child" } }),
               let other = (profiles.state.value as! ProfileUiState).profiles.first(where: { $0.name == "Other child" }) {
                profiles.setContentRating(id: other.id, rating: .g)
                if await wait(10, { (profiles.state.value as! ProfileUiState).profiles.contains { $0.id == other.id && $0.maxContentRating == .g } }) {
                    profiles.switchProfile(id: other.id)
                }
            }
        } else if await wait(10, { (profiles.state.value as! ProfileUiState).activeProfile != nil }),
                  let active = (profiles.state.value as! ProfileUiState).activeProfile {
            profiles.setContentRating(id: active.id, rating: .pg)
        }
        let stopped = await wait(12, { !session.showPlayer })
        report["profileChanged"] = previousOwner != AppleViewModels.shared.nativeFeatures().owner()
        report["policyChangeRevokedPlayback"] = stopped
        report["passed"] = (report["urlApprovalMissing"] as? Bool == true) && (report["titleAllowed"] as? Bool == true) && stopped
        report["complete"] = true; mark("complete")
    }

    /// Swizzled only for this DEBUG process before Ktor creates its sessions.
    static func response(_ request: URLRequest) -> (Int, [String:String], Data) {
        let url = request.url!, host = url.host ?? "", path = url.path
        var body = "{}", code = 200, headers = ["Content-Type":"application/json"]
        if host == "api.torve.app" {
            if path == "/me/family" { body = #"{"configuration":{"enabled":false,"accountId":"kids-playback-local","kids":{},"version":1},"pinRevision":0}"# }
            else { code = 503 }
        } else if host == "kids-source.invalid" {
            if path == "/manifest.json" {
                body = #"{"id":"kids-fixture","name":"Local video","version":"1.0.0","resources":["stream"],"types":["movie"],"catalogs":[]}"#
            } else if path.contains("/stream/") {
                body = #"{"streams":[{"name":"Local 1080p","title":"Local original video 1080p","url":"https://kids-source.invalid/playback/selected","behaviorHints":{"videoSize":150000}}]}"#
            } else { code = 302; headers["Location"] = "http://127.0.0.1:18272/playback.mp4" }
        } else if host == "api.themoviedb.org" {
            if path.contains("/find/") { body = #"{"movie_results":[{"id":863,"title":"Toy Story 2","release_date":"1999-11-24","adult":false}],"tv_results":[]}"# }
            else if path.hasSuffix("/release_dates") { body = #"{"id":863,"results":[{"iso_3166_1":"US","release_dates":[{"certification":"G","type":3,"release_date":"1999-11-24T00:00:00.000Z"}]}]}"# }
            else if path.hasSuffix("/external_ids") { body = #"{"id":863,"imdb_id":"tt0120363"}"# }
            else { body = #"{"id":863,"title":"Toy Story 2","imdb_id":"tt0120363","release_date":"1999-11-24","adult":false,"overview":"Local playback check","genres":[],"results":[]}"# }
        } else { code = 503 }
        return (code, headers, Data(body.utf8))
    }
}
#endif
