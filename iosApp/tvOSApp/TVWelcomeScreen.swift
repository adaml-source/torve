import SwiftUI
import shared
import CoreImage.CIFilterBuiltins

/// The remote's first action is a phone handoff. Account fields belong on a separate screen.
struct TVWelcomeScreen: View {
    let useEmail: () -> Void
    let terms: () -> Void
    let privacy: () -> Void
    @State private var showCode = false
    @State private var methods: [String] = []
    @State private var provider: String?
    @AppStorage("torve.auth.lastMethod") private var lastMethod = ""
    @FocusState private var focus: String?
    var body: some View {
        ZStack {
            AppleWelcomeBackdrop()
            HStack {
                Spacer()
                VStack(alignment: .leading, spacing: 24) {
                    TorveBrandmark().frame(width: 284, height: 80).padding(.bottom, 42)
                    ForEach(methods, id: \.self) { method in
                        Button { provider = method; showCode = true } label: {
                            IdentityLabel(provider: method).padding(.vertical, 6)
                        }.buttonStyle(.card).focused($focus, equals: method)
                    }
                    Button { provider = nil; showCode = true } label: {
                        welcomeAction("Continue on your phone", note: "Scan a QR code with Torve", symbol: "qrcode.viewfinder", recent: lastMethod == "phone")
                    }.buttonStyle(TVWelcomeActionStyle(primary: true)).focused($focus, equals: "phone").accessibilityIdentifier("welcome.phone")
                    Button(action: useEmail) {
                        welcomeAction("Continue with email", note: "Sign in or create an account", symbol: "envelope", recent: lastMethod == "email")
                    }.buttonStyle(TVWelcomeActionStyle()).focused($focus, equals: "email").accessibilityIdentifier("welcome.email")
                    HStack(spacing: 24) {
                        Button("Privacy", action: privacy).focused($focus, equals: "privacy")
                        Button("Terms", action: terms).focused($focus, equals: "terms")
                    }.buttonStyle(AppleAccessButtonStyle(tone: .quiet)).foregroundStyle(.white.opacity(0.8))
                }.frame(width: 660)
            }.padding(.horizontal, 152).frame(maxWidth: 1920)
        }.preferredColorScheme(.dark)
            .onAppear { focus = "phone" }
            .task { methods = await offeredAccountMethods() }
            .fullScreenCover(isPresented: $showCode, onDismiss: { focus = provider ?? "phone" }) { TVPhoneSignInScreen(provider: provider) }
    }
    private func welcomeAction(_ title: LocalizedStringKey, note: LocalizedStringKey, symbol: String, recent: Bool) -> some View {
        HStack(spacing: 24) {
            Image(systemName: symbol).font(.system(size: 30, weight: .light)).frame(width: 42)
            VStack(alignment: .leading, spacing: 10) { Text(title).font(AppleTypography.body.weight(.medium)); Text(note).font(AppleTypography.caption).opacity(0.6) }.frame(maxWidth: .infinity, alignment: .leading)
            if recent { Text("Last used").font(.caption2.weight(.medium)) }
            Image(systemName: "chevron.right").font(.system(size: 18, weight: .semibold)).opacity(0.6)
        }.padding(.horizontal, 30).padding(.vertical, 28).frame(minHeight: 124)
    }
}
private struct TVWelcomeActionStyle: ButtonStyle {
    var primary = false
    @Environment(\.isFocused) private var focused
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    func makeBody(configuration: Configuration) -> some View {
        let active = focused || configuration.isPressed
        return configuration.label.foregroundStyle(.white)
            .modifier(AppleGlassSurface(radius: 36, prominent: primary, active: active))
            .scaleEffect(active && !reduceMotion ? 1.025 : 1)
            .animation(reduceMotion ? nil : .easeOut(duration: 0.2), value: active)
            .focusEffectDisabled()
    }
}
@MainActor private final class TVPhoneSignInStore: ObservableObject {
    let vm = AppleViewModels.shared.resolve(name: "TvPairingSignInViewModel") as! TvPairingSignInViewModel
    @Published var code: String?
    @Published var payload: String?
    @Published var expired = false
    @Published var error: String?
    @Published var signedIn = false
    private var collector: Closeable?
    init() {
        collector = FlowCollectorHelper.shared.collect(flow: vm.state) { [weak self] value in
            Task { @MainActor in
                guard let self else { return }
                self.code = (value as? TvPairingSignInViewModelStateActive)?.code
                self.payload = (value as? TvPairingSignInViewModelStateActive)?.qrPayload
                self.expired = value is TvPairingSignInViewModelStateExpired
                self.error = value is TvPairingSignInViewModelStateError ? "Phone sign-in is unavailable. Try again or use email sign-in." : nil
                self.signedIn = value is TvPairingSignInViewModelStateSignedIn
            }
        }
    }
    func start() async { try? await vm.start() }
    func renew() async { try? await vm.restart() }
    func stop() { vm.cancel() }
    deinit { collector?.close() }
}
private struct TVPhoneSignInScreen: View {
    let provider: String?
    @StateObject private var store = TVPhoneSignInStore()
    @Environment(\.dismiss) private var dismiss
    @Environment(\.locale) private var locale
    private func directions(_ keys: [String]) -> Text {
        let language = locale.language.languageCode?.identifier ?? "en"
        return Text(verbatim: keys.map { appleLocalizedString($0, language: language) }.joined(separator: " → "))
    }
    var body: some View {
        ZStack {
            AppleWelcomeBackdrop()
            HStack(alignment: .center, spacing: 100) {
                VStack(alignment: .leading, spacing: 28) {
                    TorveBrandmark().frame(width: 190, height: 56).padding(.bottom, 20)
                    Text("Continue on\nyour phone.").font(.system(size: 58, weight: .semibold)).tracking(-1)
                    if let provider {
                        Text(provider == "apple" ? "Scan with your camera, then continue with Apple." : "Scan with your camera, then continue with Google.")
                        Text("Confirm the code matches this TV.").foregroundStyle(.secondary)
                    } else {
                        VStack(alignment: .leading, spacing: 8) {
                            Text(verbatim: "Torve · iPhone / iPad").bold()
                            directions(["Settings", "Libraries & extensions", "Live TV & devices", "TV companion", "Sign in a TV"])
                            Text(verbatim: "Torve · Android").bold().padding(.top, 12)
                            directions(["Settings", "Devices & TV", "Sign in a TV with this phone"])
                        }.font(AppleTypography.caption)
                        Text("Scan the QR code or enter the code, then confirm on your phone.")
                            .font(AppleTypography.body)
                    }
                    Button("Back") { dismiss() }.buttonStyle(AppleAccessButtonStyle(tone: .quiet))
                }.frame(width: 650, alignment: .leading)
                VStack(spacing: 28) {
                    if let payload = (provider.map { store.vm.browserAddress(provider: $0) } ?? store.payload), let image = qrImage(payload) {
                        Image(uiImage: image).interpolation(.none).resizable().scaledToFit().frame(width: 280, height: 280).padding(24).background(.white, in: RoundedRectangle(cornerRadius: 24))
                        Text(store.code ?? "").font(.system(size: 48, weight: .medium, design: .monospaced)).tracking(5).accessibilityLabel("Sign-in code \(store.code ?? "")")
                        Label("Waiting for your phone", systemImage: "iphone").font(AppleTypography.caption).foregroundStyle(.white.opacity(0.55))
                    } else if store.expired || store.error != nil {
                        Image(systemName: store.expired ? "clock" : "wifi.exclamationmark").font(.system(size: 56, weight: .light)).foregroundStyle(.white.opacity(0.6))
                        AppleUIText(store.error ?? "This code has expired.").font(AppleTypography.body).multilineTextAlignment(.center)
                        Button("Get a new code") { Task { await store.renew() } }.buttonStyle(AppleAccessButtonStyle(tone: .primary))
                    } else { ProgressView().tint(.white); Text("Preparing your sign-in code…").font(AppleTypography.body).foregroundStyle(.white.opacity(0.6)) }
                }.frame(width: 410, height: 490)
            }.padding(80).foregroundStyle(.white)
        }.preferredColorScheme(.dark).task { await store.start() }.onDisappear { store.stop() }
            .onChange(of: store.signedIn) { _, value in if value { UserDefaults.standard.set(provider ?? "phone", forKey: "torve.auth.lastMethod"); dismiss() } }
    }
    private func qrImage(_ value: String) -> UIImage? {
        let filter = CIFilter.qrCodeGenerator(); filter.message = Data(value.utf8); filter.correctionLevel = "M"
        guard let output = filter.outputImage, let image = CIContext().createCGImage(output.transformed(by: CGAffineTransform(scaleX: 8, y: 8)), from: output.extent.applying(CGAffineTransform(scaleX: 8, y: 8))) else { return nil }
        return UIImage(cgImage: image)
    }
}
