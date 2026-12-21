import Foundation
import UIKit
import shared

final class IOSDeviceIdProvider: IosDeviceInfo {
    private lazy var fallbackId = UUID().uuidString
    func deviceId() -> String { UIDevice.current.identifierForVendor?.uuidString ?? fallbackId }
    func stableDeviceId() -> String? { UIDevice.current.identifierForVendor?.uuidString }
    func deviceName() -> String { UIDevice.current.name }
    func deviceType() -> String {
        #if os(tvOS)
        return "tv"
        #else
        return UIDevice.current.userInterfaceIdiom == .pad ? "tablet" : "phone"
        #endif
    }
    func appVersion() -> String? { Bundle.main.object(forInfoDictionaryKey: "CFBundleShortVersionString") as? String }
    func getDeviceId() -> String {
        return UIDevice.current.identifierForVendor?.uuidString ?? UUID().uuidString
    }

    func getStableDeviceId() -> String? {
        return UIDevice.current.identifierForVendor?.uuidString
    }
}

/// Model numbers describe hardware. They are separate from the user's
/// device name and the identifier used to pair this installation.
enum AppleHardware {
    static let identifier: String = {
        #if targetEnvironment(simulator)
        if let model = ProcessInfo.processInfo.environment["SIMULATOR_MODEL_IDENTIFIER"] { return model }
        #endif
        var info = utsname()
        uname(&info)
        return withUnsafeBytes(of: &info.machine) { String(decoding: $0.prefix { $0 != 0 }, as: UTF8.self) }
    }()
    static func name(_ code: String, fallback: String) -> String {
        switch code {
        case "iPhone11,2": return "iPhone XS"
        case "iPhone11,4", "iPhone11,6": return "iPhone XS Max"
        case "iPhone11,8": return "iPhone XR"
        case "iPhone12,1": return "iPhone 11"
        case "iPhone12,3": return "iPhone 11 Pro"
        case "iPhone12,5": return "iPhone 11 Pro Max"
        case "iPhone12,8": return "iPhone SE (2nd generation)"
        case "iPhone13,1": return "iPhone 12 mini"
        case "iPhone13,2": return "iPhone 12"
        case "iPhone13,3": return "iPhone 12 Pro"
        case "iPhone13,4": return "iPhone 12 Pro Max"
        case "iPhone14,2": return "iPhone 13 Pro"
        case "iPhone14,3": return "iPhone 13 Pro Max"
        case "iPhone14,4": return "iPhone 13 mini"
        case "iPhone14,5": return "iPhone 13"
        case "iPhone14,6": return "iPhone SE (3rd generation)"
        case "iPhone14,7": return "iPhone 14"
        case "iPhone14,8": return "iPhone 14 Plus"
        case "iPhone15,2": return "iPhone 14 Pro"
        case "iPhone15,3": return "iPhone 14 Pro Max"
        case "iPhone15,4": return "iPhone 15"
        case "iPhone15,5": return "iPhone 15 Plus"
        case "iPhone16,1": return "iPhone 15 Pro"
        case "iPhone16,2": return "iPhone 15 Pro Max"
        case "iPhone17,1": return "iPhone 16 Pro"
        case "iPhone17,2": return "iPhone 16 Pro Max"
        case "iPhone17,3": return "iPhone 16"
        case "iPhone17,4": return "iPhone 16 Plus"
        case "iPhone17,5": return "iPhone 16e"
        case "iPhone18,1": return "iPhone 17 Pro"
        case "iPhone18,2": return "iPhone 17 Pro Max"
        case "iPhone18,3": return "iPhone 17"
        case "iPhone18,4": return "iPhone Air"
        case "AppleTV5,3": return "Apple TV HD"
        case "AppleTV6,2": return "Apple TV 4K (1st generation)"
        case "AppleTV11,1": return "Apple TV 4K (2nd generation)"
        case "AppleTV14,1": return "Apple TV 4K (3rd generation)"
        default: return fallback
        }
    }

    static var region: String { Locale.autoupdatingCurrent.region?.identifier ?? "—" }
    static func regionName(_ code: String) -> String {
        guard let label = Locale.current.localizedString(forRegionCode: code), label != code else { return code }
        return "\(label) (\(code))"
    }
}
