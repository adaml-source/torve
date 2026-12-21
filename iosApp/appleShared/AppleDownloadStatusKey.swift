import Foundation
import Security
import CryptoKit

/// Separate Keychain service: excluded from preference sync, backup exports and
/// Panda restores. Device-only accessibility also excludes migration backups.
enum AppleDownloadStatusKey {
    static func query(owner: String, provider: String) -> [String: Any] {
        [kSecClass as String: kSecClassGenericPassword, kSecAttrService as String: "com.torve.apple.download-status." + provider,
         kSecAttrAccount as String: SHA256.hash(data: Data(owner.utf8)).map { String(format: "%02x", $0) }.joined(),
         kSecAttrSynchronizable as String: false]
    }
    static func read(owner: String, provider: String) -> String? {
        var match = query(owner: owner, provider: provider); match[kSecReturnData as String] = true; match[kSecMatchLimit as String] = kSecMatchLimitOne
        var value: CFTypeRef?
        guard SecItemCopyMatching(match as CFDictionary, &value) == errSecSuccess, let data = value as? Data else { return nil }
        return String(data: data, encoding: .utf8)
    }
    static func save(_ key: String, owner: String, provider: String) throws {
        let match = query(owner: owner, provider: provider)
        let attributes: [String: Any] = [kSecValueData as String: Data(key.utf8),
            kSecAttrAccessible as String: kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly]
        let status = SecItemUpdate(match as CFDictionary, attributes as CFDictionary)
        if status == errSecItemNotFound {
            let added = SecItemAdd(match.merging(attributes) { _, new in new } as CFDictionary, nil)
            if added != errSecSuccess { throw NSError(domain: NSOSStatusErrorDomain, code: Int(added)) }
        } else if status != errSecSuccess { throw NSError(domain: NSOSStatusErrorDomain, code: Int(status)) }
    }
    @discardableResult static func remove(owner: String, provider: String) -> Bool {
        let status = SecItemDelete(query(owner: owner, provider: provider) as CFDictionary)
        return status == errSecSuccess || status == errSecItemNotFound
    }
}


/// Only the selected service's status credential is retained; never the AIOStreams
/// password, NNTP credentials or complete extension configuration.
enum AppleDownloadProgressConnections {
    static func read(owner: String, service: AppleDownloadProgressService) -> AppleDownloadProgressConnection? {
        guard let value = AppleDownloadStatusKey.read(owner: owner, provider: service.rawValue) else { return nil }
        guard let data = value.data(using: .utf8), let result = try? JSONDecoder().decode(AppleDownloadProgressConnection.self, from: data),
              result.service == service else { return nil }
        return try? result.validated()
    }
    static func save(_ connection: AppleDownloadProgressConnection, owner: String) throws {
        _ = try connection.validated()
        let value = String(decoding: try JSONEncoder().encode(connection), as: UTF8.self)
        try AppleDownloadStatusKey.save(value, owner: owner, provider: connection.service.rawValue)
    }
    static func remove(owner: String, service: AppleDownloadProgressService) -> Bool {
        AppleDownloadStatusKey.remove(owner: owner, provider: service.rawValue)
    }
}
