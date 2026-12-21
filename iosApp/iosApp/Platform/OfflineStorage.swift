import Foundation
import CryptoKit

/// Store the grant with the job, so changing the destination doesn't strand earlier downloads.
struct DownloadFolder: Codable {
    let name: String
    private let bookmark: Data

    init(picked url: URL) throws {
        let grant = try FolderAccess(url)
        defer { withExtendedLifetime(grant) {} }
        let info = try url.resourceValues(forKeys: [.isDirectoryKey, .isWritableKey])
        guard info.isDirectory == true, info.isWritable != false else { throw CocoaError(.fileWriteNoPermission) }
        name = url.lastPathComponent
        bookmark = try url.bookmarkData(options: .minimalBookmark, includingResourceValuesForKeys: nil, relativeTo: nil)
    }

    func access() throws -> FolderAccess {
        var stale = false
        let folder = try URL(resolvingBookmarkData: bookmark, options: [.withoutUI], relativeTo: nil, bookmarkDataIsStale: &stale)
        return try FolderAccess(folder)
    }

    private static func key(_ owner: String) -> String {
        "torve.downloadFolder." + SHA256.hash(data: Data(owner.utf8)).map { String(format: "%02x", $0) }.joined()
    }

    static func selected(owner: String) -> Self? {
        guard let data = UserDefaults.standard.data(forKey: key(owner)) else { return nil }
        return try? JSONDecoder().decode(Self.self, from: data)
    }

    static func select(_ folder: Self?, owner: String) throws {
        let data = try folder.map { try JSONEncoder().encode($0) }
        UserDefaults.standard.set(data, forKey: key(owner))
    }
}

final class FolderAccess {
    let url: URL
    init(_ url: URL) throws {
        guard url.isFileURL, url.startAccessingSecurityScopedResource() else { throw CocoaError(.fileReadNoPermission) }
        self.url = url
    }
    deinit { url.stopAccessingSecurityScopedResource() }
}

/// Keep access alive while the player, export or transfer is using a file.
final class OfflineFile {
    let url: URL
    private let grant: FolderAccess?

    init(_ url: URL, grant: FolderAccess? = nil) {
        self.url = url
        self.grant = grant
    }

    var readable: Bool {
        guard let info = try? url.resourceValues(forKeys: [.isRegularFileKey, .isDirectoryKey, .isSymbolicLinkKey, .fileSizeKey]),
              info.isSymbolicLink != true, FileManager.default.isReadableFile(atPath: url.path) else { return false }
        if url.pathExtension.lowercased() == "movpkg" { return grant == nil && info.isDirectory == true }
        return info.isRegularFile == true && (info.fileSize ?? 0) > 0
    }

    static let directory = URL.applicationSupportDirectory.appending(component: "Offline", directoryHint: .isDirectory)
    static let mediaExtensions: Set<String> = ["mp4", "mkv", "m4v", "mov", "ts", "webm"]

    /// Old builds saved the whole sandbox path. Only rebase recognized media roots
    /// into this installation. Never follow a user-supplied path outside those roots.
    static func local(_ reference: String, home: URL = URL(fileURLWithPath: NSHomeDirectory())) -> OfflineFile? {
        let path: String
        if reference.hasPrefix("file:") {
            guard let url = URL(string: reference), url.isFileURL, (url.host ?? "").isEmpty else { return nil }
            path = url.path
        } else { path = reference }
        let parts = path.split(separator: "/").map(String.init)
        guard !parts.contains(".."), !parts.contains("."), let filename = parts.last else { return nil }
        let suffix: [String]
        if parts.dropLast().suffix(3) == ["Library", "Application Support", "Offline"] {
            suffix = Array(parts.suffix(4))
        } else if parts.dropLast().suffix(2) == ["Documents", "Downloads"] {
            suffix = Array(parts.suffix(3))
        } else if (filename as NSString).pathExtension.lowercased() == "movpkg",
                  let index = parts.lastIndex(of: "Library") {
            suffix = Array(parts[index...])
        } else { return nil }
        let root = home.resolvingSymlinksInPath()
        let url = suffix.reduce(root) { $0.appendingPathComponent($1) }
        guard mediaExtensions.contains(url.pathExtension.lowercased()) || url.pathExtension.lowercased() == "movpkg",
              url.resolvingSymlinksInPath().path == url.path else { return nil }
        return OfflineFile(url)
    }

    static func destination(_ filename: String, folder: DownloadFolder?) throws -> OfflineFile {
        guard filename == (filename as NSString).lastPathComponent,
              mediaExtensions.contains((filename as NSString).pathExtension.lowercased()) else { throw CocoaError(.fileWriteInvalidFileName) }
        let grant = try folder?.access()
        let root = grant?.url ?? directory
        let url = root.appendingPathComponent(filename)
        guard url.resolvingSymlinksInPath().path == root.resolvingSymlinksInPath().appendingPathComponent(filename).path else {
            throw CocoaError(.fileWriteNoPermission)
        }
        return OfflineFile(url, grant: grant)
    }

    func store(_ temporary: URL) throws {
        let files = FileManager.default
        if grant == nil {
            if files.fileExists(atPath: url.path) {
                _ = try files.replaceItemAt(url, withItemAt: temporary)
            } else { try files.moveItem(at: temporary, to: url) }
            var values = URLResourceValues()
            values.isExcludedFromBackup = true
            var file = url
            try? file.setResourceValues(values)
            return
        }
        var error: NSError?
        var result: Result<Void, Error>?
        NSFileCoordinator().coordinate(writingItemAt: url, options: [], error: &error) { target in
            result = Result { try files.moveItem(at: temporary, to: target) }
        }
        if let error { throw error }
        guard let result else { throw CocoaError(.fileWriteUnknown) }
        try result.get()
    }

    func remove() throws {
        guard readable else { return }
        if grant == nil { try FileManager.default.removeItem(at: url); return }
        var error: NSError?
        var failure: Error?
        NSFileCoordinator().coordinate(writingItemAt: url, options: .forDeleting, error: &error) { target in
            do { try FileManager.default.removeItem(at: target) } catch { failure = error }
        }
        if let error { throw error }
        if let failure { throw failure }
    }
}
