#if DEBUG && os(tvOS) && targetEnvironment(simulator)
import Foundation
import ObjectiveC

/// Optional routing for a remote simulator reaching a developer's LAN over SSH.
/// The saved server URL and account credentials are never changed.
enum TVJellyfinSimulatorTunnel {
    static func installIfConfigured() {
        guard TVJellyfinTunnelProtocol.origin != nil else { return }
        _ = installation
    }
    private static let installation: Void = {
        for (original, replacement) in [
            ("defaultSessionConfiguration", "torveJellyfinDefaultConfiguration"),
            ("ephemeralSessionConfiguration", "torveJellyfinEphemeralConfiguration")
        ] {
            guard let first = class_getClassMethod(URLSessionConfiguration.self, NSSelectorFromString(original)),
                  let second = class_getClassMethod(URLSessionConfiguration.self, NSSelectorFromString(replacement)) else { return }
            method_exchangeImplementations(first, second)
        }
    }()
    static func configured(_ configuration: URLSessionConfiguration) -> URLSessionConfiguration {
        configuration.protocolClasses = [TVJellyfinTunnelProtocol.self] + (configuration.protocolClasses ?? [])
            .filter { ObjectIdentifier($0) != ObjectIdentifier(TVJellyfinTunnelProtocol.self) }
        return configuration
    }
}

private extension URLSessionConfiguration {
    @objc class func torveJellyfinDefaultConfiguration() -> URLSessionConfiguration {
        TVJellyfinSimulatorTunnel.configured(torveJellyfinDefaultConfiguration())
    }
    @objc class func torveJellyfinEphemeralConfiguration() -> URLSessionConfiguration {
        TVJellyfinSimulatorTunnel.configured(torveJellyfinEphemeralConfiguration())
    }
}

private final class TVJellyfinTunnelProtocol: URLProtocol, URLSessionDataDelegate, @unchecked Sendable {
    static let origin: URLComponents? = {
        let env = ProcessInfo.processInfo.environment
        guard let raw = env["TORVE_JELLYFIN_TUNNEL_ORIGIN"],
              let source = URLComponents(string: raw), ["http", "https"].contains(source.scheme ?? ""),
              source.host != nil, source.user == nil, source.password == nil,
              source.query == nil, source.fragment == nil,
              let port = Int(env["TORVE_JELLYFIN_TUNNEL_PORT"] ?? ""), (1024...65535).contains(port) else { return nil }
        return source
    }()
    private var connection: URLSession?
    private var forwardedTask: URLSessionDataTask?

    private static func routed(_ request: URLRequest) -> URLRequest? {
        guard let origin, let url = request.url,
              url.scheme == origin.scheme, url.host == origin.host,
              (url.port ?? (url.scheme == "https" ? 443 : 80)) == (origin.port ?? (origin.scheme == "https" ? 443 : 80)),
              origin.path.isEmpty || origin.path == "/" || url.path == origin.path || url.path.hasPrefix(origin.path + "/"),
              var components = URLComponents(url: url, resolvingAgainstBaseURL: false) else { return nil }
        components.scheme = "http"; components.host = "127.0.0.1"
        components.port = Int(ProcessInfo.processInfo.environment["TORVE_JELLYFIN_TUNNEL_PORT"] ?? "")
        guard let target = components.url else { return nil }
        var forwarded = request; forwarded.url = target
        return forwarded
    }
    override class func canInit(with request: URLRequest) -> Bool { routed(request) != nil }
    override class func canonicalRequest(for request: URLRequest) -> URLRequest { request }
    override func startLoading() {
        guard let forwarded = Self.routed(request) else { return }
        let config = URLSessionConfiguration.ephemeral
        config.protocolClasses = (config.protocolClasses ?? []).filter { ObjectIdentifier($0) != ObjectIdentifier(Self.self) }
        config.timeoutIntervalForRequest = 30
        let session = URLSession(configuration: config, delegate: self, delegateQueue: nil)
        connection = session; forwardedTask = session.dataTask(with: forwarded); forwardedTask?.resume()
    }
    override func stopLoading() { forwardedTask?.cancel(); connection?.invalidateAndCancel() }
    func urlSession(_ session: URLSession, dataTask: URLSessionDataTask, didReceive response: URLResponse,
                    completionHandler: @escaping (URLSession.ResponseDisposition) -> Void) {
        client?.urlProtocol(self, didReceive: response, cacheStoragePolicy: .notAllowed)
        completionHandler(.allow)
    }
    func urlSession(_ session: URLSession, dataTask: URLSessionDataTask, didReceive data: Data) {
        client?.urlProtocol(self, didLoad: data)
    }
    func urlSession(_ session: URLSession, task: URLSessionTask, didCompleteWithError error: Error?) {
        if let error { client?.urlProtocol(self, didFailWithError: error) }
        else { client?.urlProtocolDidFinishLoading(self) }
        session.finishTasksAndInvalidate(); connection = nil
    }
    func urlSession(_ session: URLSession, task: URLSessionTask, willPerformHTTPRedirection response: HTTPURLResponse,
                    newRequest request: URLRequest, completionHandler: @escaping (URLRequest?) -> Void) {
        // Never forward the saved token to another host on a redirect.
        if let routed = Self.routed(request) { completionHandler(routed) }
        else if request.url?.host == "127.0.0.1", request.url?.port == Int(ProcessInfo.processInfo.environment["TORVE_JELLYFIN_TUNNEL_PORT"] ?? "") {
            completionHandler(request)
        } else { completionHandler(nil) }
    }
}
#endif
