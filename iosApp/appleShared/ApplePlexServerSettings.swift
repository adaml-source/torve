import SwiftUI
import shared
#if os(iOS)
import SafariServices
#endif

struct ApplePlexServerSettings: View {
    @ObservedObject private var preferences = ApplePreferencesStore.shared
    @State private var address = ""
    @State private var name = ""
    @State private var token = ""
    @State private var saving = false
    @State private var manualSetup = false
    @State private var showingAuthorization = false

    var body: some View {
        let settings = preferences.state
        Group {
        if settings.personalDataUserId == nil {
            Text("Sign in to save Plex servers for this profile.")
        } else {
            Text("Sign in with Plex to find your servers, including servers shared with you.")
                .font(AppleTypography.subheadline).foregroundStyle(.secondary)
                #if os(iOS)
                .onChange(of: settings.plexSignIn?.authorizationUrl) { _, value in
                    showingAuthorization = value != nil
                }
                .sheet(isPresented: $showingAuthorization) {
                    if let value = settings.plexSignIn?.authorizationUrl, let url = URL(string: value) {
                        PlexAccountAuthorizationBrowser(url: url).ignoresSafeArea()
                    }
                }
                #endif
                .onDisappear { preferences.vm.cancelPlexSignIn() }
            if let attempt = settings.plexSignIn {
                Text("Open plex.tv/link and enter this code.")
                Text(attempt.code).font(AppleTypography.title.monospaced())
                    .accessibilityIdentifier("plex.account.code")
                #if os(iOS)
                Button("Open Plex sign-in") { showingAuthorization = true }
                #endif
                ProgressView("Waiting for Plex authorization…")
                Button("Cancel", role: .cancel) { preferences.vm.cancelPlexSignIn() }
            } else if settings.plexAccountConnected {
                Label("Plex account connected", systemImage: "checkmark.circle")
                Button("Refresh servers") { preferences.vm.refreshPlexServers() }
                    .disabled(settings.plexLoading).accessibilityIdentifier("plex.account.refresh")
                if settings.plexError != nil {
                    Button("Reconnect Plex account") { preferences.vm.signInWithPlex() }.disabled(settings.plexLoading)
                }
                Button("Disconnect Plex account", role: .destructive) { preferences.vm.disconnectPlexAccount() }
                    .disabled(settings.plexLoading)
            } else {
                Button("Sign in with Plex") { preferences.vm.signInWithPlex() }
                    .disabled(settings.plexLoading).accessibilityIdentifier("plex.account.signIn")
            }
            if let message = settings.plexAccountMessage { AppleUIText(message).font(AppleTypography.subheadline).foregroundStyle(.secondary) }
            ForEach(settings.plexServers, id: \.url) { server in
                VStack(alignment: .leading, spacing: 6) {
                    Text(server.name).font(AppleTypography.headline)
                    Label("Saved to this profile", systemImage: "checkmark").font(AppleTypography.subheadline).foregroundStyle(.secondary)
                    Button("Remove server", role: .destructive) { preferences.vm.removePlexServer(serverUrl: server.url) }
                        .disabled(settings.plexLoading)
                }
            }
            Button(manualSetup ? "Hide manual setup" : "Add server manually") { manualSetup.toggle() }
                .disabled(settings.plexLoading)
            if manualSetup {
                Group {
                    #if os(tvOS)
                    TVSettingsField("Plex server URL", text: $address)
                    TVSettingsField("Server name (optional)", text: $name)
                    TVSettingsField("Access token", text: $token, secure: true)
                    #else
                    TextField("Plex Server URL", text: $address).appleTVTextEntry("Plex Server URL", text: $address).keyboardType(.URL)
                        .textInputAutocapitalization(.never).autocorrectionDisabled().accessibilityIdentifier("plex.server")
                    TextField("Server name (optional)", text: $name).appleTVTextEntry("Server name (optional)", text: $name)
                    SecureField("Access Token", text: $token).appleTVTextEntry("Access Token", text: $token, secure: true).accessibilityIdentifier("plex.token")
                    #endif
                }.disabled(settings.plexLoading)
                Button("Save Plex server") {
                    saving = true
                    preferences.vm.savePlexServer(serverUrl: address, name: name, accessToken: token)
                }.disabled(settings.plexLoading || address.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty ||
                    token.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty).accessibilityIdentifier("plex.connect")
            }
            if settings.plexLoading && settings.plexSignIn == nil { ProgressView("Loading Plex servers…") }
            if let error = settings.plexError { AppleUIText(error).foregroundStyle(.secondary) }
        }
        }
        .onChange(of: settings.plexLoading) { _, loading in
            if saving && !loading {
                if settings.plexError == nil { address = ""; name = ""; token = "" }
                saving = false
            }
        }
    }
}

#if os(iOS)
private struct PlexAccountAuthorizationBrowser: UIViewControllerRepresentable {
    let url: URL
    func makeUIViewController(context: Context) -> SFSafariViewController { SFSafariViewController(url: url) }
    func updateUIViewController(_ controller: SFSafariViewController, context: Context) { }
}
#endif

struct AppleJellyfinServerSettings: View {
    @ObservedObject private var preferences = ApplePreferencesStore.shared
    @State private var address = ""
    @State private var name = ""
    @State private var token = ""
    @State private var saving = false

    var body: some View {
        let settings = preferences.state
        Group {
        if settings.personalDataUserId == nil {
            Text("Sign in to save Jellyfin servers for this profile.")
        } else {
            ForEach(settings.jellyfinServers, id: \.url) { server in
                VStack(alignment: .leading, spacing: 6) {
                    Text(server.name).font(AppleTypography.headline)
                    Label("Saved to this profile", systemImage: "checkmark").font(AppleTypography.subheadline).foregroundStyle(.secondary)
                    Button("Remove server", role: .destructive) { preferences.vm.removeJellyfinServer(serverUrl: server.url) }
                        .disabled(settings.jellyfinBusy)
                }
            }
            Group {
                #if os(tvOS)
                TVSettingsField("Jellyfin server URL", text: $address)
                TVSettingsField("Server name (optional)", text: $name)
                TVSettingsField("API key or access token", text: $token, secure: true)
                #else
                TextField("Jellyfin Server URL", text: $address).appleTVTextEntry("Jellyfin Server URL", text: $address).keyboardType(.URL)
                    .textInputAutocapitalization(.never).autocorrectionDisabled().accessibilityIdentifier("jellyfin.playback.server")
                TextField("Server name (optional)", text: $name).appleTVTextEntry("Server name (optional)", text: $name)
                SecureField("API Key or Access Token", text: $token).appleTVTextEntry("API Key or Access Token", text: $token, secure: true).accessibilityIdentifier("jellyfin.playback.key")
                #endif
            }.disabled(settings.jellyfinBusy)
            Button("Save Jellyfin server") {
                saving = true
                preferences.vm.saveJellyfinServer(serverUrl: address, name: name, apiKey: token)
            }.disabled(settings.jellyfinBusy || address.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty ||
                token.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty).accessibilityIdentifier("jellyfin.playback.connect")
            if settings.jellyfinBusy { ProgressView("Checking connection…") }
            if let error = settings.jellyfinServerError { AppleUIText(error).foregroundStyle(.secondary) }
        }
        }
        .onChange(of: settings.jellyfinBusy) { _, loading in
            if saving && !loading {
                if settings.jellyfinServerError == nil { address = ""; name = ""; token = "" }
                saving = false
            }
        }
    }
}
