import SwiftUI
import shared

@MainActor
func offeredAccountMethods() async -> [String] {
    #if DEBUG && targetEnvironment(simulator)
    if ProcessInfo.processInfo.arguments.contains("--torve-social-preview") { return ["apple", "google"] }
    #endif
    return (try? await AppleViewModels.shared.auth().signInProviders()) ?? []
}

struct IdentityLabel: View {
    let provider: String
    @AppStorage("torve.auth.lastMethod") private var recent = ""
    var body: some View {
        HStack(spacing: 10) {
            if provider == "apple" {
                Image(systemName: "apple.logo").font(.title3)
            } else if let file = Bundle.main.path(forResource: "signin_google", ofType: "png"),
                      let image = UIImage(contentsOfFile: file) {
                Image(uiImage: image).renderingMode(.original).resizable().scaledToFit()
                    #if os(tvOS)
                    .frame(width: 32, height: 32)
                    #else
                    .frame(width: 21, height: 21)
                    #endif
            }
            Text(provider == "apple" ? "Continue with Apple" : "Continue with Google")
                .font(.headline)
        }.padding(.horizontal, 12).frame(maxWidth: .infinity, minHeight: 54)
            .foregroundStyle(.black).background(.white, in: Capsule())
            .overlay(alignment: .topTrailing) {
                if recent == provider {
                    Text("Last used").font(.caption2.weight(.medium)).padding(.horizontal, 10).padding(.vertical, 4)
                        .foregroundStyle(.white).background(.black, in: Capsule()).offset(y: -14)
                }
            }
    }
}


struct AppleWelcomeBackdrop: View {
    var body: some View {
        GeometryReader { area in
            let size = area.size
            let portrait = size.height > size.width
            let width = max(size.width, size.height * (portrait ? 1.05 : 1.78))
            ZStack(alignment: .topLeading) {
                Color(red: 0.016, green: 0.021, blue: 0.034)
                if let path = Bundle.main.path(forResource: "torve_horizon", ofType: "png"),
                   let picture = UIImage(contentsOfFile: path) {
                    Image(uiImage: picture).renderingMode(.original).resizable()
                    .frame(width: width, height: width * 941 / 1672)
                    .mask(LinearGradient(stops: [.init(color: .black, location: 0.63),
                        .init(color: .clear, location: 1)], startPoint: .top, endPoint: .bottom))
                    .offset(x: portrait ? size.width * 0.62 - width * 0.39 : 0)
                }
                LinearGradient(colors: [.clear, .black.opacity(0.5)], startPoint: .center, endPoint: .bottom)
            }.frame(width: size.width, height: size.height, alignment: .topLeading).clipped()
        }.ignoresSafeArea().allowsHitTesting(false).accessibilityHidden(true)
    }
}

#if os(iOS)
struct AppleAccountEntry: View {
    var email: (Bool) -> Void
    var guest: (() -> Void)? = nil
    var authenticated: () -> Void = {}
    @State private var methods: [String] = []
    @State private var identity: String?
    @State private var waiting = false
    @State private var issue = false
    @State private var pairing = AppleViewModels.shared.resolve(name: "TvPairingSignInViewModel") as! TvPairingSignInViewModel
    @State private var collector: Closeable?
    @Environment(\.openURL) private var openURL

    var body: some View {
        GeometryReader { area in
            let wide = area.size.width > area.size.height && area.size.width >= 680
            ScrollView {
                VStack(spacing: 12) {
                    Spacer(minLength: wide ? 12 : area.size.height * 0.31)
                    TorveBrandmark().frame(width: 174, height: 54).padding(.bottom, 22)
                    if waiting {
                        ProgressView().tint(.white)
                        Text("Confirm the matching code in your browser, then return to Torve.").multilineTextAlignment(.center)
                        if let code = (pairing.state.value as? TvPairingSignInViewModelStateActive)?.code {
                            Text(code).font(.title.monospaced().bold()).tracking(4)
                        }
                        Button("Cancel") { stop() }.frame(minHeight: 44)
                    } else {
                    if issue { Text("Sign-in didn’t finish. Try again or use email.").font(.callout) }
                    ForEach(methods, id: \.self) { method in
                        Button { identity = method; waiting = true; issue = false } label: {
                            IdentityLabel(provider: method)
                        }.accessibilityIdentifier("auth.\(method)")
                    }
                    Button { email(false) } label: {
                        Label("Continue with email", systemImage: "envelope.fill")
                            .font(.headline).frame(maxWidth: .infinity, minHeight: 54)
                            .foregroundStyle(.black).background(AppleAccessTheme.accent, in: Capsule())
                    }.accessibilityIdentifier("auth.continue")
                    Button { email(true) } label: {
                        Text("Create account").font(.headline).frame(maxWidth: .infinity, minHeight: 54)
                            .foregroundStyle(.white).background(.white.opacity(0.14), in: Capsule())
                    }.accessibilityIdentifier("auth.create")
                    if let guest {
                        Button("Continue as Guest", action: guest).font(.subheadline.weight(.medium))
                            .frame(minHeight: 44).foregroundStyle(.white)
                    }
                    }
                    HStack(spacing: 26) {
                        Link("Privacy Policy", destination: URL(string: "https://www.torve.app/privacy.html")!)
                        Link("Terms of Use", destination: URL(string: "https://www.apple.com/legal/internet-services/itunes/dev/stdeula/")!)
                    }.font(.footnote).foregroundStyle(.white.opacity(0.72)).frame(minHeight: 44)
                }
                .buttonStyle(.plain).padding(.horizontal, 24).padding(.bottom, 16)
                .frame(maxWidth: 480, minHeight: area.size.height)
                .frame(maxWidth: .infinity, alignment: wide ? .trailing : .center)
            }
        }.background(AppleWelcomeBackdrop()).preferredColorScheme(.dark)
            .task { methods = await offeredAccountMethods() }
            .task(id: identity) {
                guard let provider = identity else { return }
                #if DEBUG && targetEnvironment(simulator)
                if ProcessInfo.processInfo.arguments.contains("--torve-social-preview") {
                    stop(); issue = true; return
                }
                #endif
                try? await pairing.start()
                guard !Task.isCancelled, waiting, provider == identity,
                      let address = pairing.browserAddress(provider: provider), let url = URL(string: address) else {
                    if !Task.isCancelled { stop(); issue = true }
                    return
                }
                collector = FlowCollectorHelper.shared.collect(flow: pairing.state) { value in
                    Task { @MainActor in
                        guard waiting, identity == provider else { return }
                        if value is TvPairingSignInViewModelStateSignedIn {
                            UserDefaults.standard.set(provider, forKey: "torve.auth.lastMethod")
                            stop()
                            await StoreKitManager.shared.refresh()
                            authenticated()
                        } else if value is TvPairingSignInViewModelStateExpired || value is TvPairingSignInViewModelStateError {
                            stop(); issue = true
                        }
                    }
                }
                openURL(url) { success in if !success && identity == provider { stop(); issue = true } }
            }
            .onDisappear { stop() }
    }

    private func stop() {
        collector?.close(); collector = nil; pairing.cancel()
        waiting = false; identity = nil
    }
}
#endif
