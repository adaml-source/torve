#if DEBUG
import Foundation
import SwiftUI

/// Simulator review of the same decoded access contract used by iOS and tvOS.
@MainActor private enum AppleSubscriptionContractCheck {
    static func run() -> String {
        let owner = UUID()
        let currentDevice = UUID()
        let verified: Int64 = 1_800_000_000_000
        let devices: [[String: Any]] = (0..<12).map { index in
            ["device_id": (index == 11 ? currentDevice : UUID()).uuidString,
             "platform": index.isMultiple(of: 2) ? "ios" : "tvos",
             "display_name": "Apple device \(index + 1)",
             "current": index == 11]
        }
        var response: [String: Any] = [
            "account_id": owner.uuidString,
            "product_id": StoreKitManager.productID,
            "subscription_active": true,
            "device_activated": true,
            "access_allowed": true,
            "device_limit": 5,
            "device_limit_unlimited": true,
            "expires_at_ms": verified + 7_200_000,
            "verified_at_ms": verified,
            "lease_expires_at_ms": verified + 3_600_000,
            "devices": devices
        ]
        func decode(_ value: [String: Any]) throws -> AppleSubscriptionAccess {
            try JSONDecoder().decode(AppleSubscriptionAccess.self, from: JSONSerialization.data(withJSONObject: value))
        }
        do {
            let current = try decode(response)
            try current.validate(owner: owner, currentDeviceID: currentDevice, expectedProductID: StoreKitManager.productID)
            guard current.devices.count == 12,
                  current.allowsAccess(owner: owner, currentDeviceID: currentDevice,
                                       expectedProductID: StoreKitManager.productID, at: verified + 1),
                  !current.allowsAccess(owner: UUID(), currentDeviceID: currentDevice,
                                        expectedProductID: StoreKitManager.productID, at: verified + 1),
                  !current.allowsAccess(owner: owner, currentDeviceID: currentDevice,
                                        expectedProductID: StoreKitManager.productID, at: verified + 3_600_000) else {
                return "Apple device contract failed"
            }
            response.removeValue(forKey: "device_limit_unlimited")
            let olderResponse = try decode(response)
            guard olderResponse.allowsAccess(owner: owner, currentDeviceID: currentDevice,
                                             expectedProductID: StoreKitManager.productID, at: verified + 1) else {
                return "Older Apple lease failed"
            }
            response["device_limit"] = 0
            let unlimitedResponse = try decode(response)
            guard unlimitedResponse.allowsAccess(owner: owner, currentDeviceID: currentDevice,
                                                 expectedProductID: StoreKitManager.productID, at: verified + 1) else {
                return "Unlimited Apple lease failed"
            }
            response["subscription_active"] = false
            let inactive = try decode(response)
            guard !inactive.allowsAccess(owner: owner, currentDeviceID: currentDevice,
                                         expectedProductID: StoreKitManager.productID, at: verified + 1) else {
                return "Inactive Apple subscription was accepted"
            }
            response["subscription_active"] = true
            response["access_allowed"] = false
            let revoked = try decode(response)
            guard !revoked.allowsAccess(owner: owner, currentDeviceID: currentDevice,
                                        expectedProductID: StoreKitManager.productID, at: verified + 1) else {
                return "Revoked Apple access was accepted"
            }
            return "12 Apple devices accepted; expired, inactive, revoked and foreign access denied"
        } catch {
            return "Apple device contract failed: \(error.localizedDescription)"
        }
    }
}

struct AppleSubscriptionContractReview: View {
    var body: some View {
        Text(AppleSubscriptionContractCheck.run())
            .accessibilityIdentifier("appleSubscription.contractResult")
    }
}
#endif
