import SwiftUI
import shared
#if os(iOS)
import SafariServices
#endif

enum SeerrRequestSite {
    static func base(_ input: String) -> URL? {
        guard var parts = URLComponents(string: input.trimmingCharacters(in: .whitespacesAndNewlines)),
              parts.scheme?.lowercased() == "https",
              let host = parts.host, !host.isEmpty, parts.user == nil, parts.password == nil else { return nil }
        parts.scheme = "https"
        parts.host = host.lowercased()
        parts.query = nil
        parts.fragment = nil
        while parts.path.hasSuffix("/") { parts.path.removeLast() }
        if parts.path.hasSuffix("/login") { parts.path.removeLast("/login".count) }
        return parts.url
    }

    static func label(_ site: URL, names: [String: String] = [:], includeAddress: Bool = false) -> String {
        let port = site.port.map { ":\($0)" } ?? ""
        let address = (site.host ?? site.absoluteString) + port + site.path
        guard let name = names[site.absoluteString], !name.isEmpty else { return address }
        return includeAddress ? "\(name) · \(address)" : name
    }

}

struct AppleSeerrServerLinkMenu: View {
    let site: URL
    let settings: SettingsUiState
    let onSelect: (SeerrServerLink?) -> Void

    var body: some View {
        let choices = settings.seerrServerChoices
        let link = settings.seerrRequestSiteLinks[site.absoluteString]
        if !choices.isEmpty || link != nil {
            Menu(link == nil ? "Link media server" : "Change linked server") {
                ForEach(choices, id: \.id) { choice in
                    Button { onSelect(choice.link) } label: {
                        let title = "\(choice.label) · \(choice.addressLabel)"
                        if choice.id == link?.serverId { Label(title, systemImage: "checkmark") }
                        else { Text(title) }
                    }
                }
                if link != nil {
                    Button("Unlink server", role: .destructive) { onSelect(nil) }
                }
            }
        }
    }
}

struct SeerrSiteSelection: Identifiable {
    let url: URL
    var id: URL { url }
}

struct SeerrGuestSignInSheet: View {
    let site: URL
    @Environment(\.dismiss) private var dismiss
    @State private var attempt: SeerrGuestSignIn?
    @State private var safari: SeerrSiteSelection?
    @State private var error: String?
    @State private var method: SeerrGuestSignInMethod?
    @State private var account = ""
    @State private var password = ""
    @State private var submitting = false
    @State private var owner: String?

    var body: some View {
        NavigationStack {
            AppleSettingsForm {
                Text(SeerrRequestSite.label(site)).font(AppleTypography.headline)
                if let method, method.requiresCredentials {
                    let local = method == .local
                    let accountLabel = local ? "Email" : "Username"
                    if local {
                        Text("Use your email address and password for this Seerr site.")
                    } else {
                        Text("Use the \(method.displayName) account for this server.")
                    }
                    #if os(tvOS)
                    TVSettingsField(accountLabel, text: $account).disabled(submitting)
                    TVSettingsField("Password", text: $password, secure: true).disabled(submitting)
                    #else
                    TextField(LocalizedStringKey(accountLabel), text: $account).appleTVTextEntry(accountLabel, text: $account)
                        .keyboardType(local ? .emailAddress : .default).textInputAutocapitalization(.never).autocorrectionDisabled()
                        .disabled(submitting)
                    SecureField("Password", text: $password).appleTVTextEntry("Password", text: $password, secure: true).disabled(submitting)
                    #endif
                    Button(submitting ? "Signing in…" : "Sign in") { submitting = true }
                        .disabled(account.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty || (local && password.isEmpty) || submitting)
                    if let error { Text(error).foregroundStyle(.secondary) }
                } else if let attempt {
                    #if os(tvOS)
                    Text("Open plex.tv/link on another device and enter this code.")
                    Text(attempt.code).font(AppleTypography.title.monospaced())
                    #else
                    Text("Authorize Torve with the Plex account that has access to this server. Enter the code if Plex asks for it.")
                    Text(attempt.code).font(AppleTypography.title.monospaced()).textSelection(.enabled)
                    if let url = URL(string: attempt.authorizationUrl) {
                        Button("Open Plex sign-in") { safari = SeerrSiteSelection(url: url) }
                    }
                    #endif
                    ProgressView("Waiting for Plex authorization…")
                } else if let error {
                    Text(error).foregroundStyle(.secondary)
                } else { ProgressView("Checking request site…") }
                #if os(tvOS)
                Button("Cancel", role: .cancel) { dismiss() }
                #endif
            }
            .applePageTitle(method?.provider.flatMap { $0.requiresCredentials ? "Sign in with \($0.displayName)" : nil } ?? "Sign in to Seerr")
            #if os(iOS)
            .navigationBarTitleDisplayMode(.inline)
            .toolbar { ToolbarItem(placement: .cancellationAction) { Button("Cancel") { dismiss() } } }
            #endif
        }
        .task {
            do {
                let features = AppleViewModels.shared.nativeFeatures()
                let owner = features.owner()
                self.owner = owner
                let method = try await features.seerrGuestSignInMethod(site: site.absoluteString)
                guard !Task.isCancelled, features.owner() == owner else { return }
                self.method = method
                guard method == .plex else { return }
                let value = try await features.beginSeerrGuestSignIn(site: site.absoluteString)
                guard !Task.isCancelled else { return }
                attempt = value
                if let url = URL(string: value.authorizationUrl) { safari = SeerrSiteSelection(url: url) }
                try await features.finishSeerrGuestSignIn(attempt: value)
                guard !Task.isCancelled else { return }
                safari = nil
                dismiss()
            } catch {
                guard !Task.isCancelled else { return }
                safari = nil; attempt = nil
                self.error = seerrGuestError(error, fallback: "Couldn’t sign in to Seerr.")
            }
        }
        .task(id: submitting) {
            guard submitting, let owner, let method, method.requiresCredentials else { return }
            defer { password = ""; submitting = false }
            error = nil
            do {
                try await AppleViewModels.shared.nativeFeatures().signInToSeerrWithPassword(
                    site: site.absoluteString, method: method, account: account, password: password, expectedOwner: owner)
                if !Task.isCancelled { dismiss() }
            } catch {
                if !Task.isCancelled { self.error = seerrGuestError(error, fallback: "Couldn’t sign in to Seerr.") }
            }
        }
        #if os(iOS)
        .sheet(item: $safari) { selection in SeerrPlexAuthorizationView(url: selection.url).ignoresSafeArea() }
        #endif
        .onDisappear { attempt?.cancel() }
    }
}

#if os(iOS)
private struct SeerrPlexAuthorizationView: UIViewControllerRepresentable {
    let url: URL
    func makeUIViewController(context: Context) -> SFSafariViewController { SFSafariViewController(url: url) }
    func updateUIViewController(_ controller: SFSafariViewController, context: Context) { }
}
#endif

// Kotlin exceptions carry the user-facing protocol error as their description.
func seerrGuestError(_ error: Error, fallback: String) -> String {
    let message = (error as NSError).localizedDescription
    return message.isEmpty || message.count > 180 ? fallback : message
}
