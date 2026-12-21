import Foundation
import shared

/// Creates the Koin module with iOS-specific platform bindings.
enum IOSAppModule {

    static func create() -> Module {
        return IosPlatformModuleKt.buildIosPlatformModule(storage: IOSKeychainSecretStore(), deviceInfo: IOSDeviceIdProvider())
    }
}
