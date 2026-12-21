import Foundation
import shared

/// HTTP/JSON descriptions only. Extensions never supply executable app code.
struct ExtensionLinkDocument {
    let name: String
    let summary: String
    let entries: [ExtensionLinkEntry]
    let isCollection: Bool
}

enum ExtensionLinkError: LocalizedError {
    case message(String)
    var errorDescription: String? {
        if case .message(let message) = self { return message }
        return nil
    }
}

enum ExtensionLinkDecoder {
    static let maximumBytes = 512 * 1024
    static let maximumEntries = 50
    private static let resources = ["catalog", "meta", "stream", "subtitles"]

    /// An installed manifest is already validated and retained locally; browsing doesn't fetch it again.
    static func installed(_ addon: InstalledAddon, type: String? = nil) throws -> ExtensionLinkEntry {
        let policy = AppleCataloguePolicy.shared
        let manifest = policy.browsing(addon: addon).manifest, url = try manifestURL(addon.manifestUrl)
        let catalogues = manifest.catalogs.filter { catalog in
            (type == nil || type == catalog.type) && ["movie", "series"].contains(catalog.type) &&
                !AiRecommendationCatalogPolicy.shared.isRemoved(id: catalog.id, name: catalog.name ?? "") &&
                !catalog.extra.contains { $0.isRequired && $0.name != "search" && $0.name != "genre" }
        }.map { catalog in
            let defaultGenre = policy.defaultGenre(catalog: catalog)
            return ExtensionCatalogue(id: catalog.id, type: catalog.type, name: catalog.name ?? catalog.id,
                supportsSearch: catalog.extra.contains { $0.name == "search" },
                requiresSearch: catalog.extra.contains { $0.name == "search" && $0.isRequired },
                supportsSkip: catalog.extra.contains { $0.name == "skip" },
                requiresGenre: defaultGenre == nil && catalog.extra.contains { $0.name == "genre" && $0.isRequired },
                browseRank: Int(policy.rank(catalog: catalog)), options: ["genre": policy.genres(catalog: catalog)],
                parameters: defaultGenre.map { ["genre": $0] } ?? [:])
        }
        return ExtensionLinkEntry(manifestURL: url, name: manifest.name, summary: manifest.description_,
            capabilities: manifest.resources, configurationURL: url.deletingLastPathComponent().appendingPathComponent("configure"),
            requiresConfiguration: false, catalogues: catalogues, manifestID: manifest.id)
    }

    static func resourceURL(_ manifest: URL, resource: String, type: String, id: String, search: String? = nil, skip: Int? = nil, parameters: [String: String] = [:]) throws -> URL {
        let allowed = CharacterSet.urlPathAllowed.subtracting(CharacterSet(charactersIn: "/?#%"))
        guard ["catalog", "meta", "stream", "subtitles"].contains(resource),
              let components = URLComponents(url: manifest.deletingLastPathComponent(), resolvingAgainstBaseURL: false),
              let encodedType = type.addingPercentEncoding(withAllowedCharacters: allowed),
              let encodedID = id.addingPercentEncoding(withAllowedCharacters: allowed),
              !["", ".", ".."].contains(id), !["", ".", ".."].contains(type) else { throw URLError(.badURL) }
        var endpoint = components
        let prefix = components.percentEncodedPath.trimmingCharacters(in: CharacterSet(charactersIn: "/"))
        let optionCharacters = allowed.subtracting(CharacterSet(charactersIn: "=&"))
        var extras = parameters.keys.sorted().filter { !["search", "skip"].contains($0) }.compactMap { key -> String? in
            guard let name = key.addingPercentEncoding(withAllowedCharacters: optionCharacters),
                  let value = parameters[key]?.addingPercentEncoding(withAllowedCharacters: optionCharacters) else { return nil }
            return name + "=" + value
        }
        if let search, let encoded = search.addingPercentEncoding(withAllowedCharacters: allowed.subtracting(CharacterSet(charactersIn: "=&"))) {
            extras.append("search=" + encoded)
        }
        if let skip, skip > 0 { extras.append("skip=" + String(skip)) }
        let tail = encodedID + (extras.isEmpty ? "" : "/" + extras.joined(separator: "&")) + ".json"
        endpoint.percentEncodedPath = "/" + [prefix, resource, encodedType, tail].filter { !$0.isEmpty }.joined(separator: "/")
        return try url(endpoint.url?.absoluteString ?? "")
    }

    static func url(_ text: String, relativeTo base: URL? = nil) throws -> URL {
        let supplied = text.trimmingCharacters(in: .whitespacesAndNewlines)
        // Community Install buttons use Stremio's transport alias. Fetch the
        // same manifest over HTTPS; never invoke another app or execute code.
        let trimmed = supplied.lowercased().hasPrefix("stremio://")
            ? "https://" + supplied.dropFirst("stremio://".count) : supplied
        guard !trimmed.isEmpty,
              let url = URL(string: trimmed, relativeTo: base)?.absoluteURL,
              let parts = URLComponents(url: url, resolvingAgainstBaseURL: true),
              let host = parts.host, !host.isEmpty,
              parts.user == nil, parts.password == nil, parts.fragment == nil,
              parts.scheme == "https" || (parts.scheme == "http" && localHost(host)) else {
            throw ExtensionLinkError.message("Use an HTTPS JSON URL. HTTP is supported only for a server on your local network.")
        }
        return url
    }

    private static func localHost(_ host: String) -> Bool {
        if ["localhost", "127.0.0.1", "::1", "[::1]"].contains(host.lowercased()) { return true }
        let labels = host.split(separator: ".", omittingEmptySubsequences: false)
        let parts = labels.compactMap { Int($0) }
        guard labels.count == 4, parts.count == 4, parts.allSatisfy({ (0...255).contains($0) }) else { return false }
        return parts[0] == 10 || (parts[0] == 192 && parts[1] == 168) ||
            (parts[0] == 172 && (16...31).contains(parts[1]))
    }

    static func decode(_ data: Data, at documentURL: URL) throws -> ExtensionLinkDocument {
        guard data.count <= maximumBytes else { throw ExtensionLinkError.message("This JSON document is too large.") }
        let value: Any
        do { value = try JSONSerialization.jsonObject(with: data) }
        catch { throw ExtensionLinkError.message("This link did not return a valid JSON manifest or source collection.") }
        guard let root = value as? [String: Any] else {
            throw ExtensionLinkError.message("The JSON must describe an extension or source collection.")
        }
        if root["extensions"] != nil {
            guard (root["schemaVersion"] as? Int) == 1,
                  let values = root["extensions"] as? [[String: Any]],
                  !values.isEmpty, values.count <= maximumEntries else {
                throw ExtensionLinkError.message("A source collection needs schemaVersion 1 and between 1 and 50 extensions.")
            }
            var seen = Set<String>()
            let entries = try values.compactMap { item -> ExtensionLinkEntry? in
                guard let text = item["manifestUrl"] as? String else {
                    throw ExtensionLinkError.message("Every collection entry needs a manifestUrl.")
                }
                let manifestURL = try manifestURL(text, relativeTo: documentURL)
                guard seen.insert(manifestURL.absoluteString).inserted else { return nil }
                let configuration = try (item["configurationUrl"] as? String).map { try url($0, relativeTo: documentURL) }
                return ExtensionLinkEntry(manifestURL: manifestURL,
                    name: nonempty(item["name"]) ?? manifestURL.host ?? "Extension",
                    summary: item["description"] as? String ?? "",
                    capabilities: capabilityNames(item["capabilities"] as? [String] ?? []),
                    configurationURL: configuration, requiresConfiguration: false)
            }
            return ExtensionLinkDocument(name: nonempty(root["name"]) ?? "Source collection",
                summary: root["description"] as? String ?? "", entries: entries, isCollection: true)
        }
        guard root["entryPointV3"] == nil, root["entryPointV4"] == nil else {
            throw ExtensionLinkError.message("This is an executable Wako plug-in. Torve accepts HTTP/JSON extensions instead.")
        }
        guard nonempty(root["id"]) != nil, let name = nonempty(root["name"]), nonempty(root["version"]) != nil else {
            throw ExtensionLinkError.message("An extension manifest needs an id, name and version.")
        }
        let declared = (root["resources"] as? [Any] ?? []).compactMap { value -> String? in
            (value as? String) ?? ((value as? [String: Any])?["name"] as? String)
        }.map { $0.lowercased() }
        let hints = root["behaviorHints"] as? [String: Any] ?? [:]
        let configurationOnly = hints["configurable"] as? Bool == true && hints["configurationRequired"] as? Bool == true
        guard declared.contains(where: resources.contains) || configurationOnly else {
            if declared.contains("addon_catalog") {
                throw ExtensionLinkError.message("This manifest lists other extensions rather than media. Enter an individual extension’s manifest URL from your provider.")
            }
            throw ExtensionLinkError.message("This manifest does not declare a supported catalogue, metadata, playback or subtitle resource.")
        }
        let links = root["links"] as? [[String: Any]] ?? []
        let configureLink = links.first { (nonempty($0["name"]) ?? "").lowercased().contains("configure") }?["url"] as? String
        let configurationText = nonempty(root["configurationUrl"]) ?? nonempty(hints["configurationUrl"]) ?? configureLink
        let configurationURL: URL?
        if let configurationText { configurationURL = try url(configurationText, relativeTo: documentURL) }
        else if hints["configurable"] as? Bool == true {
            configurationURL = try url(documentURL.deletingLastPathComponent().appendingPathComponent("configure").absoluteString)
        } else { configurationURL = nil }
        // Some configurable providers expose an explicit setup action while their
        // generic configurationRequired hint is false. Do not install that placeholder.
        let setupAction = (root["config"] as? [[String: Any]] ?? []).contains { $0["key"] as? String == "configure" }
        var entry = ExtensionLinkEntry(manifestURL: try manifestURL(documentURL.absoluteString), name: name,
            summary: root["description"] as? String ?? "", capabilities: capabilityNames(declared),
            configurationURL: configurationURL, requiresConfiguration: hints["configurationRequired"] as? Bool == true || setupAction)
        entry.catalogues = (root["catalogs"] as? [[String: Any]] ?? []).compactMap { value in
            let extras = value["extra"] as? [[String: Any]] ?? (value["extraSupported"] as? [String] ?? []).map { ["name": $0] }
            guard let id = nonempty(value["id"]), let type = nonempty(value["type"]),
                  !AiRecommendationCatalogPolicy.shared.isRemoved(id: id, name: nonempty(value["name"]) ?? ""),
                  !extras.contains(where: { $0["isRequired"] as? Bool == true && $0["name"] as? String != "search" }) else { return nil }
            let search = extras.first { $0["name"] as? String == "search" }
            return ExtensionCatalogue(id: id, type: type, name: nonempty(value["name"]) ?? id,
                supportsSearch: search != nil, requiresSearch: search?["isRequired"] as? Bool == true,
                supportsSkip: extras.contains { $0["name"] as? String == "skip" },
                options: Dictionary(extras.compactMap { extra -> (String, [String])? in
                    guard let name = extra["name"] as? String, let options = extra["options"] as? [String], !options.isEmpty else { return nil }
                    return (name, options)
                }, uniquingKeysWith: { first, _ in first }))
        }
        entry.manifestID = root["id"] as? String ?? ""
        return ExtensionLinkDocument(name: name, summary: entry.summary, entries: [entry], isCollection: false)
    }

    static func manifestURL(_ text: String, relativeTo base: URL? = nil) throws -> URL {
        let value = try url(text, relativeTo: base)
        guard value.path.hasSuffix("/manifest.json"), value.query == nil else {
            throw ExtensionLinkError.message("An extension URL must end with /manifest.json. Use the provider’s complete configured manifest URL.")
        }
        return value
    }

    private static func nonempty(_ value: Any?) -> String? {
        guard let text = value as? String, !text.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty else { return nil }
        return text
    }

    private static func capabilityNames(_ values: [String]) -> [String] {
        let labels = ["catalog": "Catalogue", "meta": "Metadata", "stream": "Playback", "subtitles": "Subtitles"]
        return resources.compactMap { key in values.map { $0.lowercased() }.contains(key) ? labels[key] : nil }
    }
}

private final class ExtensionRedirectPolicy: NSObject, URLSessionTaskDelegate {
    func urlSession(_ session: URLSession, task: URLSessionTask, willPerformHTTPRedirection response: HTTPURLResponse,
                    newRequest request: URLRequest, completionHandler: @escaping (URLRequest?) -> Void) {
        guard let destination = request.url,
              (try? ExtensionLinkDecoder.url(destination.absoluteString)) != nil else { completionHandler(nil); return }
        completionHandler(request)
    }
}

final class ExtensionLinkLoader {
    // Keep active typing independent of the four slots used for catalogue prefetches.
    private static let session = makeSession()
    private static let titleSearchSession = makeSession()
    private static func makeSession() -> URLSession {
        let config = URLSessionConfiguration.ephemeral
        config.timeoutIntervalForRequest = 15
        config.timeoutIntervalForResource = 25
        config.httpMaximumConnectionsPerHost = 4
        config.httpCookieStorage = nil
        config.urlCredentialStorage = nil
        return URLSession(configuration: config, delegate: ExtensionRedirectPolicy(), delegateQueue: nil)
    }
    /// A collection's description is only a hint. Review the selected provider's
    /// own manifest before allowing installation on either Apple platform.
    func review(_ entry: ExtensionLinkEntry) async throws -> ExtensionLinkEntry {
        let document = try await load(entry.manifestURL)
        guard !document.isCollection, let manifest = document.entries.first,
              manifest.manifestURL == entry.manifestURL else {
            throw ExtensionLinkError.message("A collection entry must point to an extension manifest.")
        }
        return manifest
    }

    func load(_ url: URL) async throws -> ExtensionLinkDocument {
        try ExtensionLinkDecoder.decode(await data(url), at: url)
    }

    func data(_ url: URL, maximumBytes: Int = ExtensionLinkDecoder.maximumBytes, catalogue: Bool = false,
              titleSearch: Bool = false) async throws -> Data {
        _ = try ExtensionLinkDecoder.url(url.absoluteString)
        var request = URLRequest(url: url)
        // Catalogue cache freshness is controlled by ExtensionCatalogueCache.
        // A forced retry must also bypass the ephemeral URLSession response cache.
        if catalogue { request.cachePolicy = .reloadIgnoringLocalCacheData }
        request.setValue("application/json", forHTTPHeaderField: "Accept")
        request.setValue("Mozilla/5.0 (Torve; compatible Stremio client)", forHTTPHeaderField: "User-Agent")
        do {
            // Download to a temporary file: large episode-bearing catalogues must
            // not incur an async suspension and allocation for every JSON byte.
            let session = titleSearch ? Self.titleSearchSession : Self.session
            let (file, response) = try await session.download(for: request)
            defer { try? FileManager.default.removeItem(at: file) }
            if catalogue, let http = response as? HTTPURLResponse {
                if http.statusCode == 204 { return Data(#"{"metas":[]}"#.utf8) }
                guard (200...299).contains(http.statusCode) else {
                    throw ExtensionCatalogueFetch.HTTPFailure(status: http.statusCode, retryAfter: http.value(forHTTPHeaderField: "Retry-After"))
                }
            }
            guard let http = response as? HTTPURLResponse, (200...299).contains(http.statusCode) else {
                throw ExtensionLinkError.message("The provider could not load this JSON link. Check the link and try again.")
            }
            let size = try file.resourceValues(forKeys: [.fileSizeKey]).fileSize ?? 0
            guard response.expectedContentLength <= maximumBytes, size <= maximumBytes else {
                throw ExtensionLinkError.message("This JSON document is too large.")
            }
            return try Data(contentsOf: file)
        } catch is CancellationError { throw CancellationError() }
        catch let failure as ExtensionCatalogueFetch.HTTPFailure { throw failure }
        catch let error as URLError where catalogue { throw error }
        catch let error as ExtensionLinkError { throw error }
        catch { throw ExtensionLinkError.message("Could not reach the extension provider. Check your connection and try again.") }
    }
}
