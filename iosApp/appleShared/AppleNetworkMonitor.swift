import Network
import shared

final class AppleNetworkMonitor {
    static let shared = AppleNetworkMonitor()
    private let monitor = NWPathMonitor()
    private(set) var wasOffline = false
    private init() {
        monitor.pathUpdateHandler = { path in
            let value = path.status != .satisfied ? "NONE" : path.usesInterfaceType(.cellular) ? "CELLULAR" : path.usesInterfaceType(.wiredEthernet) ? "ETHERNET" : path.usesInterfaceType(.wifi) ? "WIFI" : "UNKNOWN"
            DispatchQueue.main.async { [weak self] in
                if value != "NONE", self?.wasOffline == true { AppleArtworkCache.retryFailed() }
                self?.wasOffline = value == "NONE"
                IosNetworkState.shared.update(value: value)
            }
        }
        monitor.start(queue: DispatchQueue(label: "com.torve.network"))
    }
}
