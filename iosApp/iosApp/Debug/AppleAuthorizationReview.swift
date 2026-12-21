#if DEBUG
import SwiftUI

struct AppleAuthorizationReview: View {
    var body: some View {
        NavigationStack {
            List {
                Section {
                    DeviceAuthorizationView(serviceName: "Trakt", userCode: "TORVE244",
                        verificationURL: "https://trakt.tv/activate", isPolling: true)
                } footer: {
                    Text("Connect your Trakt account to sync watchlists, watch history, and ratings across devices.")
                }
            }
            .navigationTitle("Trakt.tv")
        }
        .tint(SVColor.amber)
        .preferredColorScheme(.dark)
    }
}
#endif
