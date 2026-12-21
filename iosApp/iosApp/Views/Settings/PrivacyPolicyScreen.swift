import SwiftUI

struct PrivacyPolicyScreen: View {
    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 20) {
                Text("Privacy Policy")
                    .font(.title)
                    .fontWeight(.bold)

                Text("Last updated: October 2026")
                    .font(.caption)
                    .foregroundColor(.secondary)

                Group {
                    sectionText(
                        title: "Overview",
                        body: "Torve stores information on your device and processes account information through its servers to provide sign-in, synchronization and connected-service features. This summary describes the Apple app. The full privacy policy includes further information about the website, backend and other platforms."
                    )

                    sectionText(
                        title: "Account and Sync Data",
                        body: """
                        When you use a Torve account, the service processes your email address, account identifier, password hash and authentication sessions. Account-backed features synchronize supported settings, favorites, watch history and playback progress. Device identifiers, names and connection information support synchronization and device management.

                        Credentials selected for account storage are encrypted on Torve's servers and can be restored to signed-in devices. Device-only credentials remain on that device where this storage option is offered.
                        """
                    )

                    sectionText(
                        title: "Cloud Backups",
                        body: "Optional cloud backups save your profiles, watchlist, history, playback progress and supported preferences to your Torve account. The 10 most recent versions are encrypted on Torve's servers. Connection URLs, extensions, credentials, profile PINs and downloaded media are excluded. Automatic backups run at most once a day while you use the app. Deleting your Torve account removes these cloud backups."
                    )

                    sectionText(
                        title: "Local Data",
                        body: "Torve stores preferences, cached metadata and artwork, playback state, playlists and connected-service configuration locally. Authentication material uses the iOS Keychain where supported. Downloads use device storage. Uninstalling removes local app data, but does not delete synchronized account data or data held by connected services."
                    )

                    sectionText(
                        title: "Third-Party Services",
                        body: "Torve makes requests to metadata and rating services and to services you connect, such as Trakt, SIMKL, Jellyfin, Plex, channel playlist providers and cloud providers. Those services receive the network information and request data needed for the feature you use. Their own terms and privacy policies apply. Torve does not sell personal data or share it with advertisers or data brokers."
                    )

                    sectionText(
                        title: "Apple Subscriptions",
                        body: "When Apple subscriptions are available, Apple processes payment details. Torve verifies signed purchase records and stores transaction identifiers, product, expiry and refund status linked to your Torve account. Registered Apple device information supports access management. Torve does not receive your payment card details from Apple. Deleting your Torve account does not cancel billing managed by Apple."
                    )

                    sectionText(
                        title: "Security and Retention",
                        body: "Torve uses platform secure storage and encrypts supported credentials selected for account storage. The service also processes security and operational records needed to protect and operate it. Retention and deletion details are described in the full privacy policy. Current iOS builds do not include Firebase Analytics or Firebase Crashlytics."
                    )

                    sectionText(
                        title: "Your Rights",
                        body: """
                        - Export supported account data in Settings > Account.
                        - Delete your Torve account in the app, including from the subscription screen. Deleting an account does not delete records held independently by Apple or connected services.
                        - Disconnect integrations and choose device-only storage where available.
                        - Manage or cancel Apple billing in Apple's subscription settings.
                        - Contact us about access, correction, deletion or other applicable privacy rights.
                        """
                    )

                    sectionText(
                        title: "Contact",
                        body: "For privacy-related questions or concerns, contact us at:\nprivacy@torve.app"
                    )
                }

                Link("Read the full privacy policy", destination: URL(string: "https://www.torve.app/privacy.html")!)
            }
            .padding()
        }
        .localizedNavigationTitle("Privacy Policy")
        .navigationBarTitleDisplayMode(.inline)
    }

    private func sectionText(title: String, body: String) -> some View {
        VStack(alignment: .leading, spacing: 8) {
            AppleUIText(title)
                .font(.headline)
            AppleUIText(body)
                .font(.body)
                .foregroundColor(.secondary)
        }
    }
}
