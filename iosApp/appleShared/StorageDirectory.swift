import Foundation
import Security

enum StorageIssue: String, LocalizedError {
    case invalid = "Enter the full HTTPS WebDAV folder address from your storage provider."
    case denied = "Access was refused. Reconnect with your username and app password."
    case changed = "Access to this folder has changed. Select it again in Files."
    case unavailable = "The folder could not be opened. Check the address and connection."
    case large = "This folder is too large to list. Connect a smaller subfolder."
    case save = "Torve could not save this connection on this device."
    var errorDescription: String? { rawValue }
}

struct StorageLink: Codable, Identifiable, Sendable {
    let id: UUID
    let provider: String
    let name: String
    var folder: URL?
    var authorization: String?
    var bookmark: Data?

    // Bookmarks and app passwords stay device-local, out of synced settings and diagnostics.
    static func connections(_ owner: String, replacing links: [Self]? = nil) throws -> [Self] {
        guard !owner.isEmpty else { throw StorageIssue.save }
        let query: [String: Any] = [
            kSecClass as String: kSecClassGenericPassword,
            kSecAttrService as String: "com.torve.storage.v1",
            kSecAttrAccount as String: owner
        ]
        if let links {
            let update: [String: Any] = [
                kSecValueData as String: try JSONEncoder().encode(links),
                kSecAttrAccessible as String: kSecAttrAccessibleWhenUnlockedThisDeviceOnly
            ]
            var status = SecItemUpdate(query as CFDictionary, update as CFDictionary)
            if status == errSecItemNotFound {
                status = SecItemAdd(query.merging(update) { _, rhs in rhs } as CFDictionary, nil)
            }
            guard status == errSecSuccess else { throw StorageIssue.save }
            return links
        }
        var result: CFTypeRef?
        var read = query
        read[kSecReturnData as String] = true
        let status = SecItemCopyMatching(read as CFDictionary, &result)
        if status == errSecItemNotFound { return [] }
        guard status == errSecSuccess, let data = result as? Data else { throw StorageIssue.save }
        return try JSONDecoder().decode([Self].self, from: data)
    }
}

struct StorageEntry: Identifiable, Sendable {
    let url: URL
    let folder: Bool
    var id: String { url.absoluteString }
    var name: String { folder ? url.lastPathComponent : url.deletingPathExtension().lastPathComponent }
    static let video: Set<String> = ["mkv", "mp4", "m4v", "mov", "avi", "webm", "mpg", "mpeg", "m2ts", "ts"]
    static func ordered(_ entries: [StorageEntry]) -> [StorageEntry] {
        entries.filter { $0.folder || video.contains($0.url.pathExtension.lowercased()) }
            .sorted { $0.folder != $1.folder ? $0.folder : $0.name.localizedStandardCompare($1.name) == .orderedAscending }
    }
}

enum StorageDirectory {
    static func endpoint(_ input: String) throws -> URL {
        guard let u = URL(string: input.trimmingCharacters(in: .whitespacesAndNewlines)),
              u.scheme?.lowercased() == "https", u.host?.isEmpty == false,
              u.user == nil, u.password == nil, u.query == nil, u.fragment == nil else { throw StorageIssue.invalid }
        return u.hasDirectoryPath ? u : u.appendingPathComponent("", isDirectory: true)
    }

    static func list(_ url: URL, link: StorageLink) async throws -> [StorageEntry] {
        if url.isFileURL {
            return try StorageEntry.ordered(FileManager.default.contentsOfDirectory(at: url,
                includingPropertiesForKeys: [.isDirectoryKey, .isSymbolicLinkKey], options: [.skipsHiddenFiles])
                .compactMap { child in
                    guard let info = try? child.resourceValues(forKeys: [.isDirectoryKey, .isSymbolicLinkKey]),
                          info.isSymbolicLink != true else { return nil }
                    return StorageEntry(url: child, folder: info.isDirectory == true)
                })
        }
        guard let root = link.folder, url.absoluteString.hasPrefix(root.absoluteString) else { throw StorageIssue.invalid }
        var request = URLRequest(url: url, timeoutInterval: 25)
        request.httpMethod = "PROPFIND"
        request.setValue("1", forHTTPHeaderField: "Depth")
        request.setValue("application/xml; charset=utf-8", forHTTPHeaderField: "Content-Type")
        request.setValue(link.authorization, forHTTPHeaderField: "Authorization")
        request.httpBody = Data(#"<d:propfind xmlns:d="DAV:"><d:prop><d:resourcetype/></d:prop></d:propfind>"#.utf8)
        let config = URLSessionConfiguration.ephemeral
        config.urlCredentialStorage = nil
        config.httpShouldSetCookies = false
        let session = URLSession(configuration: config, delegate: NoRedirect(), delegateQueue: nil)
        defer { session.invalidateAndCancel() }
        let (bytes, result) = try await session.bytes(for: request)
        switch (result as? HTTPURLResponse)?.statusCode {
        case 401, 403: throw StorageIssue.denied
        case 207: break
        default: throw StorageIssue.unavailable
        }
        var data = Data()
        for try await byte in bytes {
            guard data.count < 8 * 1024 * 1024 else { throw StorageIssue.large }
            data.append(byte)
        }
        try Task.checkCancellation()
        return try parse(data, in: url)
    }

    static func parse(_ data: Data, in url: URL) throws -> [StorageEntry] {
        guard let xml = String(data: data, encoding: .utf8), !xml.contains("<!DOCTYPE") else { throw StorageIssue.unavailable }
        let decoder = DirectoryParser(base: url), parser = XMLParser(data: data)
        parser.shouldProcessNamespaces = true
        parser.shouldResolveExternalEntities = false
        parser.delegate = decoder
        guard parser.parse(), decoder.multi else { throw StorageIssue.unavailable }
        return StorageEntry.ordered(Array(decoder.entries.values))
    }

    private final class NoRedirect: NSObject, URLSessionTaskDelegate {
        func urlSession(_ session: URLSession, task: URLSessionTask, willPerformHTTPRedirection response: HTTPURLResponse,
                        newRequest request: URLRequest, completionHandler: @escaping (URLRequest?) -> Void) { completionHandler(nil) }
    }

    private final class DirectoryParser: NSObject, XMLParserDelegate {
        let base: URL
        var entries = [String: StorageEntry]()
        var multi = false, inHref = false, folder = false
        var path = ""
        init(base: URL) { self.base = base }
        func parser(_ parser: XMLParser, didStartElement name: String, namespaceURI: String?, qualifiedName: String?,
                    attributes attributeDict: [String: String] = [:]) {
            if name == "multistatus" { multi = true }
            if name == "response" { path = ""; folder = false }
            if name == "href" { inHref = true }
            if name == "collection" { folder = true }
        }
        func parser(_ parser: XMLParser, foundCharacters string: String) { if inHref { path += string } }
        func parser(_ parser: XMLParser, didEndElement name: String, namespaceURI: String?, qualifiedName: String?) {
            if name == "href" { inHref = false }
            guard name == "response",
                  let href = URL(string: path.trimmingCharacters(in: .whitespacesAndNewlines), relativeTo: base)?.absoluteURL,
                  href.scheme == base.scheme, href.host?.lowercased() == base.host?.lowercased(), href.port == base.port,
                  href.user == nil, href.password == nil, href.query == nil, href.fragment == nil,
                  href.deletingLastPathComponent().standardized.path == base.standardized.path,
                  let leaf = href.path(percentEncoded: true).split(separator: "/").last?.removingPercentEncoding,
                  !leaf.hasPrefix("."), !leaf.contains("/"), !leaf.contains("\\"), !leaf.contains("%"),
                  !leaf.unicodeScalars.contains(where: CharacterSet.controlCharacters.contains) else { return }
            // Reconstruct from the approved folder. Never send credentials to an href supplied by the server.
            let child = base.appendingPathComponent(leaf, isDirectory: folder)
            entries[child.absoluteString] = StorageEntry(url: child, folder: folder)
        }
    }
}
