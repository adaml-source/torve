import Foundation
import CoreFoundation

/// Only services with a documented, read-only job API need a status connection.
/// Easynews, native NNTP and AIOStreams' direct engine keep the same preparation
/// UI, without asking for credentials for an API they do not expose to clients.
enum AppleDownloadProgressService: String, CaseIterable, Codable, Sendable {
    case nzbdav, altmount, sabnzbd
    var name: String {
        switch self {
        case .nzbdav: return "NZBDav"
        case .altmount: return "AltMount"
        case .sabnzbd: return "SABnzbd"
        }
    }
    var tracksWholeDownload: Bool { self != .nzbdav && self != .altmount }
}

struct AppleDownloadProgressConnection: Codable, Hashable, Sendable {
    let service: AppleDownloadProgressService
    let apiKey: String
    var address: String? = nil

    func validated() throws -> Self {
        guard !apiKey.isEmpty, apiKey.utf8.count <= 4096,
              !apiKey.contains(where: { $0.isWhitespace || $0.isNewline }),
              !apiKey.contains("*"), !apiKey.lowercased().contains("redact") else { throw AppleDownloadStatusError.accessDenied }
        _ = try apiURL()
        return self
    }
    func apiURL() throws -> URL {
        guard let address, address.utf8.count <= 2048, let parts = URLComponents(string: address),
              let host = parts.host, !host.isEmpty, parts.user == nil, parts.password == nil,
              parts.query == nil, parts.fragment == nil,
              !parts.path.split(separator: "/").contains(where: { $0 == ".." || $0 == "." }),
              parts.scheme == "https" || (parts.scheme == "http" && Self.isLocal(host)),
              let url = parts.url else { throw AppleDownloadStatusError.invalidResponse }
        return url.lastPathComponent == "api" ? url : url.appendingPathComponent("api")
    }
    private static func isLocal(_ host: String) -> Bool {
        if host.contains(":") { return host == "::1" || host.lowercased().hasPrefix("fc") || host.lowercased().hasPrefix("fd") || host.lowercased().hasPrefix("fe80:") }
        if host == "localhost" || host.hasSuffix(".local") || !host.contains(".") { return true }
        let octets = host.split(separator: ".").compactMap { Int($0) }
        guard octets.count == 4 && octets.allSatisfy({ (0...255).contains($0) }) else { return false }
        return octets[0] == 10 || octets[0] == 127 || (octets[0] == 192 && octets[1] == 168) ||
            (octets[0] == 172 && (16...31).contains(octets[1]))
    }
}

struct AppleProviderDownload: Identifiable, Sendable {
    let id: String
    let record: AppleQueueItem
    let tracksWholeDownload: Bool
    var name: String? { record.name }
    var fraction: Double? { record.fraction }
    var stage: AppleQueueItem.Stage {
        let state = record.downloadState?.lowercased() ?? ""
        if state == "processing" || state.contains("importing") { return .processing }
        if record.downloadState?.lowercased() == "downloading", !record.downloadFinished, record.fraction != 1 { return tracksWholeDownload ? .downloading : .processing }
        return record.stage
    }
    static func match(release: String?, jobs: [Self]) -> Self? {
        guard let release else { return nil }
        let wanted = AppleQueueItem.normalizedRelease(release)
        guard !wanted.isEmpty else { return nil }
        let matches = jobs.filter { job in
            job.name.map { AppleQueueItem.normalizedRelease($0) == wanted } ?? false
        }
        return matches.count == 1 ? matches.first : nil
    }
}

private final class AppleProgressNoRedirect: NSObject, URLSessionTaskDelegate, @unchecked Sendable {
    func urlSession(_ session: URLSession, task: URLSessionTask, willPerformHTTPRedirection response: HTTPURLResponse,
                    newRequest request: URLRequest, completionHandler: @escaping (URLRequest?) -> Void) { completionHandler(nil) }
}

/// No add/download/delete endpoints. Keys are sent only to the selected service.
final class AppleDownloadProgressClient: @unchecked Sendable {
    private let session: URLSession
    init(session: URLSession? = nil) {
        let config = URLSessionConfiguration.ephemeral
        config.urlCache = nil; config.httpCookieStorage = nil; config.urlCredentialStorage = nil
        config.requestCachePolicy = .reloadIgnoringLocalCacheData
        config.timeoutIntervalForRequest = 15; config.timeoutIntervalForResource = 20
        self.session = session ?? URLSession(configuration: config, delegate: AppleProgressNoRedirect(), delegateQueue: nil)
    }
    static func request(_ connection: AppleDownloadProgressConnection, mode: String? = nil) throws -> URLRequest {
        _ = try connection.validated()
        var parts = URLComponents(url: try connection.apiURL(), resolvingAgainstBaseURL: false)!
        parts.queryItems = [URLQueryItem(name: "mode", value: mode ?? "queue"), URLQueryItem(name: "output", value: "json"),
                            URLQueryItem(name: "limit", value: "100")]
        // SABnzbd uses its documented API-key query parameter. Compatible
        // streaming gateways accept X-Api-Key, keeping the key out of URLs.
        if connection.service == .sabnzbd { parts.queryItems?.append(URLQueryItem(name: "apikey", value: connection.apiKey)) }
        var request = URLRequest(url: parts.url!)
        request.setValue("application/json", forHTTPHeaderField: "Accept")
        request.setValue(connection.apiKey, forHTTPHeaderField: "X-Api-Key")
        request.cachePolicy = .reloadIgnoringLocalCacheData
        return request
    }
    func downloads(_ connection: AppleDownloadProgressConnection) async throws -> [AppleProviderDownload] {
        _ = try connection.validated()
        var jobs: [AppleProviderDownload] = []
        do { jobs = try Self.sab(try await data(Self.request(connection, mode: "queue")), service: connection.service, history: false) }
        catch AppleDownloadStatusError.invalidResponse { } // Some gateways expose only history.
        let history = try Self.sab(try await data(Self.request(connection, mode: "history")), service: connection.service, history: true)
        let ids = Set(jobs.map(\.id))
        return jobs + history.filter { !ids.contains($0.id) }
    }
    private func data(_ request: URLRequest) async throws -> Data {
        let (data, response) = try await session.data(for: request)
        try Task.checkCancellation()
        guard let response = response as? HTTPURLResponse, response.url == request.url else { throw AppleDownloadStatusError.invalidResponse }
        if [401,403].contains(response.statusCode) { throw AppleDownloadStatusError.accessDenied }
        if response.statusCode == 429 {
            throw AppleDownloadStatusError.rateLimited(min(300, max(10, Int(response.value(forHTTPHeaderField: "Retry-After") ?? "") ?? 60)))
        }
        guard data.count <= 8 * 1024 * 1024 else { throw AppleDownloadStatusError.invalidResponse }
        guard response.statusCode == 200 else {
            if [400,404,501].contains(response.statusCode) { throw AppleDownloadStatusError.invalidResponse }
            throw AppleDownloadStatusError.unavailable
        }
        return data
    }
    private static func object(_ data: Data) throws -> [String: Any] {
        guard data.count <= 8 * 1024 * 1024, let value = try JSONSerialization.jsonObject(with: data) as? [String: Any] else { throw AppleDownloadStatusError.invalidResponse }
        return value
    }
    private static func number(_ value: Any?) -> Double? {
        let result: Double?
        if let value = value as? NSNumber, CFGetTypeID(value) != CFBooleanGetTypeID() { result = value.doubleValue }
        else if let value = value as? String { result = Double(value) }
        else { result = nil }
        return result.flatMap { $0.isFinite ? $0 : nil }
    }
    static func sab(_ data: Data, service: AppleDownloadProgressService, history: Bool) throws -> [AppleProviderDownload] {
        let value = try object(data)
        guard let container = value[history ? "history" : "queue"] as? [String: Any],
              let rows = container["slots"] as? [[String: Any]] else { throw AppleDownloadStatusError.invalidResponse }
        return rows.prefix(1000).compactMap { row in
            guard let id = row["nzo_id"] as? String, let name = row["name"] as? String else { return nil }
            let state = (row["status"] as? String ?? "queued").lowercased()
            let ready = history && state == "completed"
            var fraction = number(row["percentage"]).map { $0 / 100 }
            let sizeMB = number(row["mb"]), leftMB = number(row["mbleft"])
            if fraction == nil, service.tracksWholeDownload, let sizeMB, sizeMB > 0, let leftMB { fraction = 1 - leftMB / sizeMB }
            if ready && service.tracksWholeDownload { fraction = 1 }
            let byteValue = number(row["bytes"]) ?? sizeMB.map { $0 * 1_048_576 }
            let size = byteValue.flatMap { $0 >= 0 && $0 < Double(Int64.max) ? Int64($0) : nil }
            let job = AppleQueueItem(name: name, size: size, progress: fraction, downloadState: state,
                                     downloadFinished: ready)
            return AppleProviderDownload(id: id, record: job, tracksWholeDownload: service.tracksWholeDownload)
        }
    }
}
