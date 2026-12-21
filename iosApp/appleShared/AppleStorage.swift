import SwiftUI
import UniformTypeIdentifiers
import shared

@MainActor final class StoragePlayback {
    static let shared = StoragePlayback()
    private var pending: (String, URL, StorageLink)?
    private var activeFolder: URL?

    func stage(owner: String, url: URL, link: StorageLink) {
        pending = (owner, url, link)
    }

    func take(_ url: URL) -> [String: String]? {
        defer { pending = nil }
        guard let (owner, target, link) = pending, target == url,
              owner == AppleViewModels.shared.nativeFeatures().owner(),
              AppleViewModels.shared.nativeFeatures().canOpenExternalLibrary() else { return nil }
        if let root = link.folder, url.absoluteString.hasPrefix(root.absoluteString),
           let authorization = link.authorization { return ["Authorization": authorization] }
        #if os(iOS)
        if let bookmark = link.bookmark, let folder = try? Self.resolve(bookmark),
           folder.startAccessingSecurityScopedResource() { activeFolder = folder }
        #endif
        return nil
    }
    func stop() {
        #if os(iOS)
        activeFolder?.stopAccessingSecurityScopedResource()
        #endif
        activeFolder = nil
    }
    #if os(iOS)
    static func resolve(_ data: Data) throws -> URL {
        var stale = false
        let url = try URL(resolvingBookmarkData: data, options: [.withoutUI], relativeTo: nil, bookmarkDataIsStale: &stale)
        guard !stale else { throw StorageIssue.changed }
        return url
    }
    #endif
}

struct AppleStorageView: View {
    @ObservedObject private var preferences = ApplePreferencesStore.shared
    @ObservedObject private var family = AppleFamilyStore.shared
    var body: some View {
        let access = family.state.access
        Group {
            if let owner = preferences.state.personalDataUserId, access.loaded, !access.isKids, !access.needsUnlock {
                StorageHome(owner: owner).id(owner)
            } else {
                ContentUnavailableView("Cloud storage", systemImage: "lock", description: Text("Use an unlocked adult profile to manage storage."))
            }
        }.navigationTitle("Cloud storage")
    }
}

private struct DriveLabel: View {
    let provider: String
    var title: String?
    private static let marks = ["Google Drive": "google", "Dropbox": "dropbox", "OneDrive": "onedrive",
                                "Nextcloud": "nextcloud", "ownCloud": "owncloud"]
    var body: some View {
        Label {
            Text(title ?? provider).lineLimit(2)
        } icon: {
            Group {
                if let name = Self.marks[provider],
                   let path = Bundle.main.path(forResource: "torve_drive_" + name, ofType: "png"),
                   let picture = UIImage(contentsOfFile: path) {
                    Image(uiImage: picture).renderingMode(.original).resizable().scaledToFit()
                } else {
                    Image(systemName: provider == "iCloud Drive" ? "icloud.fill" : provider == "Files" ? "folder.fill" : "externaldrive.connected.to.line.below")
                        .foregroundStyle(provider == "WebDAV" ? AppleAccessTheme.accent : Color.cyan)
                }
            }.frame(width: 32, height: 32).accessibilityHidden(true)
        }.frame(minHeight: 44).foregroundStyle(.primary)
    }
}

private struct StorageHome: View {
    let owner: String
    @State private var links: [StorageLink] = []
    @State private var editing: StorageLink?
    @State private var error: String?
    @State private var failedRead = false
    #if os(iOS)
    @State private var importer = false
    @State private var pickingVideo = false
    @State private var provider = "Files"
    #endif
    var body: some View {
        List {
            if let error { Text(error).foregroundStyle(AppleAccessTheme.accent) }
            if !links.isEmpty {
                Section("Your folders") {
                    ForEach(links) { link in
                        NavigationLink {
                            StorageFolder(owner: owner, link: link, path: nil, reconnect: {
                                if link.folder != nil { editing = link }
                                #if os(iOS)
                                if link.folder == nil { provider = link.provider; pickingVideo = false; importer = true }
                                #endif
                            }, forget: { save(links.filter { $0.id != link.id }) })
                            .id(link.id)
                        } label: { DriveLabel(provider: link.provider, title: link.name) }
                    }
                }
            }
            if !failedRead {
                #if os(iOS)
                Section {
                    ForEach(["iCloud Drive", "Google Drive", "OneDrive", "Dropbox", "Files"], id: \.self) { name in
                        Button {
                            provider = name; pickingVideo = false; importer = true
                        } label: { DriveLabel(provider: name) }
                    }
                    Button("Open a single video") { provider = "Files"; pickingVideo = true; importer = true }
                } header: { Text("Add from Files") } footer: {
                    Text("Sign in to the provider’s app and enable it in Files. Choose its location and a folder. If folders aren’t supported, open a single video.")
                }
                #endif
                Section("Connect a server") {
                    ForEach(["Nextcloud", "ownCloud", "WebDAV"], id: \.self) { name in
                        Button { editing = StorageLink(id: UUID(), provider: name, name: name) } label: { DriveLabel(provider: name) }
                    }
                }
            }
        }
        .task {
            do { links = try StorageLink.connections(owner) }
            catch { failedRead = true; self.error = "Unlock your device and reopen storage." }
        }
        .sheet(item: $editing) { link in
            StorageForm(link: link) { validated in
                if save(links.filter { $0.id != validated.id } + [validated]) { editing = nil }
            }
        }
        #if os(iOS)
        .fileImporter(isPresented: $importer, allowedContentTypes: pickingVideo ? [.movie, .video, .audiovisualContent] : [.folder]) { result in
            guard case .success(let url) = result, url.startAccessingSecurityScopedResource() else {
                error = "This location did not grant access. Try another location in Files."
                return
            }
            defer { url.stopAccessingSecurityScopedResource() }
            do {
                let bookmark = try url.bookmarkData(options: [.minimalBookmark], includingResourceValuesForKeys: nil, relativeTo: nil)
                let link = StorageLink(id: UUID(), provider: provider, name: url.lastPathComponent, bookmark: bookmark)
                if pickingVideo {
                    playStorage(url, owner: owner, link: link)
                } else { save(links + [link]) }
            } catch { self.error = StorageIssue.changed.rawValue }
        }
        #endif
    }

    @discardableResult private func save(_ items: [StorageLink]) -> Bool {
        guard owner == AppleViewModels.shared.nativeFeatures().owner(), !failedRead else { return false }
        do { links = try StorageLink.connections(owner, replacing: items); error = nil; return true }
        catch { self.error = StorageIssue.save.rawValue; return false }
    }
}

private struct StorageForm: View {
    let link: StorageLink
    let completed: (StorageLink) -> Void
    @Environment(\.dismiss) private var dismiss
    @State private var name = ""
    @State private var address = ""
    @State private var username = ""
    @State private var password = ""
    @State private var busy = false
    @State private var error: String?
    var body: some View {
        NavigationStack {
            Form {
                Section {
                    TextField("Folder name", text: $name)
                    TextField("https://server.example/webdav/", text: $address)
                        .autocorrectionDisabled().textInputAutocapitalization(.never)
                    TextField("Username", text: $username).autocorrectionDisabled().textInputAutocapitalization(.never)
                    SecureField("App password", text: $password)
                } footer: {
                    Text("Copy the HTTPS WebDAV address from your server’s Files settings. Your credentials stay on this device.")
                }
                if let error { Text(error).foregroundStyle(AppleAccessTheme.accent) }
                if busy { ProgressView("Checking folder…") }
                else {
                    Button("Connect") { busy = true }.disabled(address.isEmpty || username.isEmpty || password.isEmpty)
                    Button("Cancel") { dismiss() }
                }
            }.navigationTitle(link.provider)
        }.onAppear { address = link.folder?.absoluteString ?? ""; name = link.name }
        .task(id: busy) {
            guard busy else { return }
            defer { busy = false }
            do {
                let url = try StorageDirectory.endpoint(address)
                let auth = "Basic " + Data((username + ":" + password).utf8).base64EncodedString()
                let result = StorageLink(id: link.id, provider: link.provider, name: name.isEmpty ? link.provider : name,
                                         folder: url, authorization: auth)
                _ = try await StorageDirectory.list(url, link: result)
                try Task.checkCancellation()
                completed(result)
            } catch { self.error = (error as? StorageIssue ?? .unavailable).rawValue }
        }
    }
}

@MainActor private func playStorage(_ url: URL, owner: String, link: StorageLink) {
    guard owner == AppleViewModels.shared.nativeFeatures().owner(), AppleFeatureAccess.allowed,
          AppleViewModels.shared.nativeFeatures().canOpenExternalLibrary() else { return }
    StoragePlayback.shared.stage(owner: owner, url: url, link: link)
    #if os(iOS)
    iOSPlaybackSession.shared.present(url: url.absoluteString, title: url.deletingPathExtension().lastPathComponent)
    #endif
}

private struct StorageFolder: View {
    let owner: String
    let link: StorageLink
    let path: URL?
    let reconnect: () -> Void
    let forget: () -> Void
    @Environment(\.dismiss) private var dismiss
    @State private var rows = [StorageEntry]()
    @State private var loading = true
    @State private var error: String?
    @State private var scoped: URL?
    @State private var active: StorageEntry?
    @State private var confirm = false
    var body: some View {
        List {
            if loading { ProgressView("Opening folder…") }
            else if let error { Text(error); Button("Retry") { loading = true } }
            else if rows.isEmpty { Text("No videos or subfolders here.") }
            ForEach(rows) { entry in
                if entry.folder {
                    NavigationLink {
                        StorageFolder(owner: owner, link: link, path: entry.url, reconnect: reconnect, forget: forget)
                    } label: { Label(entry.name, systemImage: "folder") }
                } else {
                    Button {
                        guard AppleFeatureAccess.allowed && AppleViewModels.shared.nativeFeatures().canOpenExternalLibrary()
                            else { error = "Check your profile and playback access in Settings."; return }
                        playStorage(entry.url, owner: owner, link: link)
                        #if os(tvOS)
                        active = entry
                        #endif
                    } label: { Label(entry.name, systemImage: "play.circle.fill").lineLimit(2) }
                }
            }
            if path == nil {
                Section(link.provider) {
                    if error != nil { Button("Reconnect") { dismiss(); reconnect() } }
                    Button("Disconnect", role: .destructive) { confirm = true }
                }
            }
        }.navigationTitle(path?.lastPathComponent ?? link.name)
        .confirmationDialog("Disconnect this folder?", isPresented: $confirm) {
            Button("Disconnect", role: .destructive) { dismiss(); forget() }
        }
        .fullScreenCover(item: $active) { entry in
            ApplePlayerView(url: entry.url.absoluteString, title: entry.name)
        }
        .task(id: loading) {
            guard loading else { return }
            defer { loading = false }
            do {
                var root = link.folder
                #if os(iOS)
                if let data = link.bookmark {
                    let url = try StoragePlayback.resolve(data)
                    guard url.startAccessingSecurityScopedResource() else { throw StorageIssue.changed }
                    scoped = url
                    root = url
                }
                #endif
                guard let base = root else { throw StorageIssue.changed }
                let results = try await StorageDirectory.list(path ?? base, link: link)
                try Task.checkCancellation()
                guard owner == AppleViewModels.shared.nativeFeatures().owner() else { return }
                rows = results; error = nil
            } catch { self.error = (error as? StorageIssue ?? .unavailable).rawValue }
            #if os(iOS)
            scoped?.stopAccessingSecurityScopedResource(); scoped = nil
            #endif
        }
    }
}
