import SwiftUI
import StoreKit
import shared
#if os(iOS)
import UIKit
#endif

struct AppleSubscriptionGate<Content: View>: View {
    @StateObject private var store = StoreKitManager.shared
    @Environment(\.scenePhase) private var scenePhase
    private let content: () -> Content

    init(@ViewBuilder content: @escaping () -> Content) { self.content = content }

    var body: some View {
        // Public catalogue navigation is available before sign-in or purchase.
        // Source setup and media playback own their feature-specific gates.
        Group {
            #if os(iOS)
            if store.needsEmailVerification {
                AppleEmailVerificationView()
            } else if store.isRestoringSession {
                ProgressView().frame(maxWidth: .infinity, maxHeight: .infinity)
                    .background(AppleAccessTheme.background.ignoresSafeArea())
            } else { content() }
            #else
            content()
            #endif
        }
        .task {
            AppleUsageReporter.shared.setVisible(scenePhase == .active)
            await store.loadProducts()
            await store.refresh()
            await AppleCloudBackupStore.shared.automaticIfNeeded()
            // Local lease expiry is checked even while the app stays open; network refresh is hourly.
            var minutes = 0
            while !Task.isCancelled {
                do { try await Task.sleep(for: .seconds(60)) } catch { return }
                store.tick()
                minutes += 1
                if minutes % 60 == 0 { await store.refresh(); await AppleCloudBackupStore.shared.automaticIfNeeded() }
            }
        }
        #if os(iOS)
        .onChange(of: store.hasAccess) { _, access in
            if !access { IOSDownloadService.shared.cancelAllDownloads() }
        }
        #endif
        .onChange(of: scenePhase) { _, phase in
            AppleUsageReporter.shared.setVisible(phase == .active)
            if phase == .active { store.tick(); Task {
                if store.needsEmailVerification { _ = await store.checkEmailVerification() }
                if store.accountVerified { Task {
                    _ = try? await AppleViewModels.shared.nativeFeatures().foreground()
                } }
                await store.refresh()
                await AppleCloudBackupStore.shared.automaticIfNeeded()
            } }
        }
        .task(id: store.access?.lease_expires_at_ms) {
            guard let expiry = store.access?.lease_expires_at_ms else { return }
            let remaining = expiry - Int64(Date().timeIntervalSince1970 * 1000)
            // Renew a verified allowance before it lapses; the old timer only
            // switched access off and left recovery to a later/manual refresh.
            if remaining > 60_000 {
                do { try await Task.sleep(for: .milliseconds(remaining - 60_000)) } catch { return }
            }
            guard !Task.isCancelled else { return }
            await store.refresh()
            let untilExpiry = expiry - Int64(Date().timeIntervalSince1970 * 1000)
            if untilExpiry > 0 {
                do { try await Task.sleep(for: .milliseconds(untilExpiry)) } catch { return }
            }
            guard !Task.isCancelled else { return }
            store.tick()
        }
    }
}

enum ApplePremiumFeatureKind {
    case sourceSetup, playback, download
    var title: String {
        switch self {
        case .sourceSetup: "Connect your sources"
        case .playback: "Ready to watch?"
        case .download: "Take your media with you"
        }
    }
    var message: String {
        switch self {
        case .sourceSetup: "Sign in and activate Torve Premium to set up your media services on this Apple device."
        case .playback: "Sign in and activate Torve Premium to play media from your connected sources."
        case .download: "Sign in and activate Torve Premium to download media from your connected sources."
        }
    }
}

@MainActor enum AppleFeatureAccess {
    static var allowed: Bool {
        #if DEBUG
        if ProcessInfo.processInfo.arguments.contains("--torve-functional-review") { return true }
        #endif
        return StoreKitManager.shared.hasAccess
    }
}

struct ApplePremiumFeature<Content: View>: View {
    let feature: ApplePremiumFeatureKind
    private let content: () -> Content
    @ObservedObject private var store = StoreKitManager.shared
    @State private var showSubscription = false
    @Environment(\.dismiss) private var dismiss
    init(_ feature: ApplePremiumFeatureKind, @ViewBuilder content: @escaping () -> Content) {
        self.feature = feature; self.content = content
    }
    var body: some View {
        Group {
            if AppleFeatureAccess.allowed { content() }
            else if store.accountVerified && (store.isRestoringSession || store.isRefreshing) {
                ProgressView("Checking your subscription…")
                    .frame(maxWidth: .infinity, maxHeight: .infinity)
                    .background(AppleAccessTheme.background.ignoresSafeArea())
                    .accessibilityIdentifier("premium.checking")
            }
            else {
                VStack(spacing: 24) {
                    Image(systemName: "play.circle").font(.system(size: 48, weight: .light)).foregroundStyle(AppleAccessTheme.accent)
                    Text(feature.title).font(AppleTypography.title2.bold())
                    AppleUIText(feature.message).foregroundStyle(.secondary).multilineTextAlignment(.center).fixedSize(horizontal: false, vertical: true)
                    Button(store.accountID == nil ? "Sign in to continue" : "View subscription") { showSubscription = true }
                        .buttonStyle(AppleAccessButtonStyle(tone: .primary, expanded: true))
                    Button("Back to browsing") { dismiss() }.buttonStyle(AppleAccessButtonStyle(tone: .quiet))
                    Text("Explore movies, shows and trailers for free.").font(AppleTypography.footnote).foregroundStyle(.secondary)
                }.padding(28).frame(maxWidth: 440).frame(maxWidth: .infinity, maxHeight: .infinity)
                    .background(AppleAccessTheme.background.ignoresSafeArea())
                    .accessibilityIdentifier("premium.feature-gate")
            }
        }
        .appleSubscriptionPresentation(isPresented: $showSubscription)
        .onChange(of: store.hasAccess) { _, access in if access { showSubscription = false } }
    }
}

extension View {
    func applePremiumFeature(_ feature: ApplePremiumFeatureKind) -> some View {
        ApplePremiumFeature(feature) { self }
    }

    /// The TV welcome screen needs the entire display, including when opened from a feature gate.
    func appleSubscriptionPresentation(isPresented: Binding<Bool>, onDismiss: (() -> Void)? = nil) -> some View {
        modifier(AppleSubscriptionPresentation(isPresented: isPresented, onDismiss: onDismiss))
    }
}

private struct AppleSubscriptionPresentation: ViewModifier {
    @Binding var isPresented: Bool
    let onDismiss: (() -> Void)?

    func body(content: Content) -> some View {
        #if os(tvOS)
        content.fullScreenCover(isPresented: $isPresented, onDismiss: onDismiss) {
            AppleSubscriptionView()
                .overlay(alignment: .topTrailing) {
                    Button("Close") { isPresented = false }
                        .buttonStyle(AppleAccessButtonStyle(compact: true))
                        .accessibilityIdentifier("account.close")
                        .padding(.top, 44).padding(.trailing, 64)
                }
                .onExitCommand { isPresented = false }
        }
        #else
        content.sheet(isPresented: $isPresented, onDismiss: onDismiss) {
            NavigationStack {
                AppleSubscriptionView().toolbar {
                    ToolbarItem(placement: .topBarLeading) {
                        Button("Close", systemImage: "xmark") { isPresented = false }
                    }
                }
            }
        }
        #endif
    }
}

struct AppleSubscriptionView: View {
    @ObservedObject private var store = StoreKitManager.shared
    @State private var email = ""
    @State private var password = ""
    @State private var register = false
    @State private var removing: AppleSubscriptionDevice?
    @State private var showDeleteAccount = false
    #if os(tvOS)
    @State private var selectedPolicy: ApplePurchasePolicy?
    #endif
    @State private var showEmail = false
    @State private var managementError: String?
    @State private var restoreResult: String?
    @State private var showAccount = false
    private let amber = AppleAccessTheme.accent
    private enum Input: Hashable { case email, password }
    @FocusState private var inputFocus: Input?
    #if os(tvOS)
    private let maximumWidth: CGFloat = 1000
    #else
    private let maximumWidth: CGFloat = 680
    #endif

    var body: some View {
        GeometryReader { geometry in
            ScrollView {
                Group {
                    if store.accountID == nil {
                        #if os(tvOS)
                        TVWelcomeScreen(useEmail: { showEmail = true }, terms: { selectedPolicy = .terms }, privacy: { selectedPolicy = .privacy })
                            .frame(height: geometry.size.height)
                        #else
                        AppleAccountEntry(email: { create in register = create; showEmail = true })
                            .frame(height: geometry.size.height)
                        #endif
                    } else {
                        VStack(alignment: .leading, spacing: 32) {
                            VStack(alignment: .leading, spacing: 8) {
                                Text("Torve Premium").font(AppleTypography.title2.weight(.semibold))
                                AppleUIText(store.access?.subscription_active == true ? "Your plan is active" : "Browse free. Upgrade when you’re ready to watch.")
                                    .font(AppleAccessTheme.noteFont).foregroundStyle(.secondary)
                            }
                            #if os(tvOS)
                            AppleAccessPanel { subscription }
                            AppleAccessPanel { premiumBenefits }
                            #else
                            AppleAccessPanel { premiumBenefits }
                            AppleAccessPanel { subscription }
                            #endif
                            AppleAccessPanel { AppleCloudBackupPanel() }
                            Button("Account and devices") { showAccount = true }
                            progressStatus
                            statusMessage
                        }.frame(maxWidth: maximumWidth, alignment: .leading)
                    }
                }
                .frame(maxWidth: .infinity, minHeight: max(0, geometry.size.height - 80),
                       alignment: geometry.size.width >= 1000 ? .center : .top)
                .padding(.horizontal, store.accountID == nil ? 0 : 24)
                .padding(.vertical, store.accountID == nil ? 0 : 40)
            }
        }
        .background { if store.accountID == nil { AppleWelcomeBackdrop() } else { AppleAccessTheme.background.ignoresSafeArea() } }
        .preferredColorScheme(store.accountID == nil ? .dark : nil)
        .foregroundStyle(AppleAccessTheme.text)
        .tint(amber)
        .buttonStyle(AppleAccessButtonStyle())
        .task { await store.loadProducts(); await store.refresh() }
        .appleAlert("Restore Purchases", isPresented: Binding(get: { restoreResult != nil }, set: { if !$0 { restoreResult = nil } })) {
            Button("OK", role: .cancel) { restoreResult = nil }
        } message: { Text(restoreResult ?? "") }
        .appleConfirmationDialog("Remove this Apple device?", isPresented: Binding(get: { removing != nil }, set: { if !$0 { removing = nil } }), titleVisibility: .visible) {
            if let device = removing {
                Button("Remove \(device.display_name)", role: .destructive) {
                    removing = nil
                    Task { await store.removeDevice(device) }
                }
            }
            Button("Cancel", role: .cancel) { removing = nil }
        } message: { Text("This removes its access. That device may retain offline access for up to 24 hours after its last verification.") }
        .appleConfirmationDialog("Permanently delete your Torve account?", isPresented: $showDeleteAccount, titleVisibility: .visible) {
            Button("Delete account", role: .destructive) { Task { await store.deleteAccount() } }
            Button("Cancel", role: .cancel) {}
        } message: {
            Text("This removes your account and associated Torve data. It does not cancel Apple's subscription. Cancel in Apple subscription settings first if you no longer want to be billed. A purchase linked to this deleted account cannot be restored to a new Torve account automatically.")
        }
        #if os(tvOS)
        .sheet(item: $selectedPolicy) { policy in AppleTVPurchasePolicy(policy: policy) }
        #endif
        .sheet(isPresented: $showAccount) {
            ScrollView {
                VStack(alignment: .leading, spacing: 24) {
                    Text("Account and devices").font(AppleTypography.title2.weight(.semibold))
                    AppleAccessPanel { devices }
                    account
                    Button("Done") { showAccount = false }
                }.padding(28).frame(maxWidth: maximumWidth).frame(maxWidth: .infinity)
            }.background(AppleAccessTheme.background).buttonStyle(AppleAccessButtonStyle())
        }
        .fullScreenCover(isPresented: $showEmail, onDismiss: { password = "" }) {
            #if os(iOS)
            ScrollView {
                VStack(alignment: .leading, spacing: 12) {
                    Button { showEmail = false } label: { Label("Back", systemImage: "chevron.left").frame(minHeight: 44) }
                        .buttonStyle(.plain).foregroundStyle(amber).disabled(store.isPurchasing)
                    signIn
                }.padding(20).frame(maxWidth: 500).frame(maxWidth: .infinity)
            }.background(AppleWelcomeBackdrop().overlay(.black.opacity(0.48))).preferredColorScheme(.dark)
            #else
            VStack(alignment: .leading, spacing: 32) {
                HStack { TorveBrandmark().frame(width: 180, height: 52); Spacer(); Button("Back") { showEmail = false }.accessibilityIdentifier("auth.back") }
                signIn
            }.padding(56).frame(maxWidth: 760).frame(maxWidth: .infinity, maxHeight: .infinity).background(AppleWelcomeBackdrop()).preferredColorScheme(.dark)
            .onExitCommand { showEmail = false }
            #endif
        }
        .onChange(of: store.accountID) { _, value in if value != nil { showEmail = false } }
        .appleAlert("Subscription settings", isPresented: Binding(get: { managementError != nil }, set: { if !$0 { managementError = nil } })) {
            Button("OK") { managementError = nil }
        } message: { Text(managementError ?? "") }
    }

    private var signIn: some View {
        Group {
            VStack(alignment: .leading, spacing: 24) {
                VStack(alignment: .leading, spacing: 8) {
                    AppleUIText(register ? "Create your account" : "Sign in to Torve")
                        .font(AppleAccessTheme.panelTitleFont)
                }
                VStack(alignment: .leading, spacing: 16) {
                    VStack(alignment: .leading, spacing: 8) {
                        Text("Email").font(AppleAccessTheme.noteFont).foregroundStyle(AppleAccessTheme.muted)
                        TextField("Email", text: $email, prompt: Text("you@example.com").foregroundStyle(fieldText(for: .email).opacity(0.65))).appleTVTextEntry("Email", text: $email)
                            .textContentType(.emailAddress).autocorrectionDisabled()
                            .accessibilityIdentifier("auth.email")
                            #if os(iOS)
                            .keyboardType(.emailAddress).textInputAutocapitalization(.never)
                            #endif
                            .textFieldStyle(.plain).font(AppleAccessTheme.controlFont)
                            .foregroundStyle(fieldText(for: .email))
                            .focused($inputFocus, equals: .email)
                            .padding(.horizontal, fieldInset).frame(minHeight: AppleAccessTheme.controlHeight)
                            .background(fieldBackground(for: .email), in: RoundedRectangle(cornerRadius: 12))
                            .overlay(RoundedRectangle(cornerRadius: 12).strokeBorder(fieldBorder, lineWidth: 1))
                            .disabled(store.isPurchasing)
                    }
                    VStack(alignment: .leading, spacing: 8) {
                        Text("Password").font(AppleAccessTheme.noteFont).foregroundStyle(AppleAccessTheme.muted)
                        SecureField("Password", text: $password, prompt: Text("Your password").foregroundStyle(fieldText(for: .password).opacity(0.65))).appleTVTextEntry("Password", text: $password, secure: true)
                            .textContentType(register ? .newPassword : .password)
                            .accessibilityIdentifier("auth.password")
                            .textFieldStyle(.plain).font(AppleAccessTheme.controlFont)
                            .foregroundStyle(fieldText(for: .password))
                            .focused($inputFocus, equals: .password)
                            .padding(.horizontal, fieldInset).frame(minHeight: AppleAccessTheme.controlHeight)
                            .background(fieldBackground(for: .password), in: RoundedRectangle(cornerRadius: 12))
                            .overlay(RoundedRectangle(cornerRadius: 12).strokeBorder(fieldBorder, lineWidth: 1))
                            .disabled(store.isPurchasing)
                    }
                }
                Button {
                    inputFocus = nil
                    Task {
                        await store.authenticate(email: email, password: password, register: register)
                        if store.accountID != nil { UserDefaults.standard.set("email", forKey: "torve.auth.lastMethod") }
                        password = ""
                    }
                } label: {
                    HStack(spacing: 12) {
                        if store.isPurchasing { ProgressView() }
                        AppleUIText(store.isPurchasing ? "Please wait…" : register ? "Create account" : "Sign in")
                        Spacer(minLength: 8)
                        Image(systemName: "arrow.right")
                    }
                }
                .buttonStyle(AppleAccessButtonStyle(tone: .primary, expanded: true))
                .disabled(store.isPurchasing || email.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty || password.isEmpty)
                HStack(spacing: 8) {
                    AppleUIText(register ? "Have an account?" : "New to Torve?")
                        .font(AppleAccessTheme.noteFont).foregroundStyle(AppleAccessTheme.muted)
                    Button(register ? "Sign in" : "Create account") { password = ""; register.toggle(); inputFocus = .email }
                        .buttonStyle(AppleAccessButtonStyle(tone: .quiet)).disabled(store.isPurchasing)
                }
                #if os(iOS)
                if !register {
                    Link("Forgot Password?", destination: URL(string: "https://www.torve.app/reset-password")!)
                        .foregroundStyle(amber).frame(minHeight: 44)
                }
                #endif
                statusMessage
                Divider().overlay(AppleAccessTheme.border)
                policyActions
            }
        }
    }

    private func fieldText(for input: Input) -> Color {
        #if os(tvOS)
        return inputFocus == input ? .black : AppleAccessTheme.text
        #else
        return AppleAccessTheme.text
        #endif
    }

    private func fieldBackground(for input: Input) -> Color {
        #if os(tvOS)
        return .clear
        #else
        return Color.white.opacity(0.04)
        #endif
    }

    private var fieldInset: CGFloat {
        #if os(tvOS)
        return 0
        #else
        return 16
        #endif
    }

    private var fieldBorder: Color {
        #if os(tvOS)
        return .clear
        #else
        return AppleAccessTheme.border
        #endif
    }

    @ViewBuilder private var statusMessage: some View {
        if let message = store.message {
            AppleUILabel(message, systemImage: "exclamationmark.circle")
                .font(AppleAccessTheme.noteFont).foregroundStyle(AppleAccessTheme.text)
                .fixedSize(horizontal: false, vertical: true)
                .accessibilityLabel(message)
        }
    }

    @ViewBuilder private var progressStatus: some View {
        if store.isRefreshing || store.isPurchasing {
            HStack(spacing: 12) { ProgressView(); Text("Checking access…") }
                .font(AppleAccessTheme.noteFont).foregroundStyle(AppleAccessTheme.muted)
                .accessibilityElement(children: .combine)
        }
    }

    private var policyActions: some View {
        ViewThatFits(in: .horizontal) {
            HStack(spacing: 16) { policyButtons }
            VStack(alignment: .leading, spacing: 8) { policyButtons }
        }.buttonStyle(AppleAccessButtonStyle(tone: .quiet))
    }

    @ViewBuilder private var policyButtons: some View {
        policyButton(.terms)
        policyButton(.privacy)
    }

    @ViewBuilder private func policyButton(_ policy: ApplePurchasePolicy) -> some View {
        #if os(tvOS)
        Button { selectedPolicy = policy } label: { AppleUIText(policy.title) }
            .accessibilityIdentifier("premium.policy.\(policy.rawValue)")
        #else
        Link(destination: policy.url) { AppleUIText(policy.title) }
            .accessibilityIdentifier("premium.policy.\(policy.rawValue)")
        #endif
    }

    private var subscription: some View {
        VStack(alignment: .leading, spacing: 16) {
            AppleUIText(store.access?.subscription_active == true ? "Your subscription" : "Choose your plan").font(AppleTypography.headline)
            Text("Billed and managed through the App Store.").font(AppleAccessTheme.noteFont).foregroundStyle(.secondary)
            if store.access?.subscription_active == true {
                Label("Subscription active", systemImage: "checkmark.seal.fill").font(AppleTypography.headline)
                if let expiry = store.access?.expires_at_ms {
                    AppleUIText("Current paid period ends \(Date(timeIntervalSince1970: Double(expiry) / 1000).formatted(date: .abbreviated, time: .omitted))")
                        .foregroundStyle(.secondary)
                }
                if !store.hasAccess {
                    Button("Activate this device") { Task { await store.useOnThisDevice() } }
                        .buttonStyle(AppleAccessButtonStyle(tone: .primary, expanded: true)).disabled(store.isPurchasing || store.isRefreshing)
                }
            } else {
                if let product = store.product {
                    Text(verbatim: product.displayName).font(AppleTypography.headline)
                    AppleUIText("\(product.displayPrice) / month").font(AppleTypography.title2.bold())
                    Text("Monthly · iPhone, iPad and Apple TV").font(AppleAccessTheme.noteFont).foregroundStyle(.secondary)
                    Text("Automatically renews monthly. Cancel in Apple subscription settings. Access continues until your paid period ends.")
                        .foregroundStyle(.secondary)
                        .fixedSize(horizontal: false, vertical: true)
                    Button("Subscribe for \(product.displayPrice) per month") { Task { await store.subscribe() } }
                        .buttonStyle(AppleAccessButtonStyle(tone: .primary, expanded: true))
                        .disabled(!store.checkoutReady || store.isPurchasing || store.isRefreshing)
                } else {
                    AppleUIText(store.productMessage ?? "Loading App Store pricing…")
                        .font(AppleAccessTheme.noteFont).foregroundStyle(AppleAccessTheme.muted)
                }
            }
            policyActions
            ViewThatFits(in: .horizontal) {
                HStack(spacing: 16) { purchaseActions }
                VStack(alignment: .leading, spacing: 12) { purchaseActions }
            }
            #if os(iOS)
            Button("Manage or cancel subscription") {
                Task {
                    guard let scene = UIApplication.shared.connectedScenes.first(where: { $0.activationState == .foregroundActive }) as? UIWindowScene else { return }
                    do { try await AppStore.showManageSubscriptions(in: scene) }
                    catch { managementError = error.localizedDescription }
                }
            }.frame(minHeight: 48)
            #else
            Text("Manage or cancel on Apple TV: Settings → Users and Accounts → your account → Subscriptions.")
                .foregroundStyle(.secondary)
            #endif
        }
    }

    private var premiumBenefits: some View {
        VStack(alignment: .leading, spacing: 18) {
            Text("Included with Premium").font(AppleTypography.headline)
            benefit("Playback", "Watch media from your connected services.", icon: "play.circle")
            #if os(iOS)
            benefit("Offline downloads", "Save supported media on iPhone and iPad for offline viewing.", icon: "arrow.down.circle")
            #endif
            benefit("Cloud backup", "Keep 10 saved versions of your library and preferences, with a preview before restoring.", icon: "cloud")
            benefit("Across Apple devices", "One plan for your iPhone, iPad and Apple TV. No device limit.", icon: "ipad.and.iphone")
            Divider()
            Text("Included with your Torve account").font(AppleTypography.subheadline.weight(.semibold))
            benefit("Your library, together", "Sync profiles, watchlists, history, progress and supported settings. Browsing and trailers stay free.", icon: "arrow.triangle.2.circlepath")
            Text("Media and subscriptions to connected services are provided separately.")
                .font(AppleAccessTheme.noteFont).foregroundStyle(.secondary)
        }
    }

    private func benefit(_ title: String, _ detail: String, icon: String) -> some View {
        HStack(alignment: .top, spacing: 24) {
            Image(systemName: icon).font(.system(size: 28)).foregroundStyle(amber)
                .frame(width: 44, height: 38).accessibilityHidden(true)
            VStack(alignment: .leading, spacing: 4) {
                Text(title).font(AppleTypography.body.weight(.semibold))
                AppleUIText(detail).font(AppleAccessTheme.noteFont).foregroundStyle(.secondary).fixedSize(horizontal: false, vertical: true)
            }
        }.frame(maxWidth: .infinity, alignment: .leading).accessibilityElement(children: .combine)
    }

    @ViewBuilder private var purchaseActions: some View {
        Button("Restore purchases") { Task {
            await store.restorePurchases()
            restoreResult = store.message ?? (store.hasAccess ? "Premium is active on this device." : "Could not restore Premium. Please try again.")
        } }
            .frame(minHeight: 48).disabled(store.isPurchasing || store.isRefreshing)
        Button("Refresh access") { Task { await store.loadProducts(); await store.refresh() } }
            .frame(minHeight: 48).disabled(store.isPurchasing || store.isRefreshing)
    }

    private var devices: some View {
        VStack(alignment: .leading, spacing: 16) {
            AppleUIText("Apple devices · \(store.access?.devices.count ?? 0)").font(AppleTypography.headline)
            Text("Your subscription works across your iPhone, iPad and Apple TV devices. There is no device limit.")
                .foregroundStyle(.secondary)
            ForEach(store.access?.devices ?? []) { device in
                HStack(spacing: 16) {
                    Image(systemName: device.platform == "tvos" ? "appletv" : device.platform == "ipados" ? "ipad" : "iphone")
                    VStack(alignment: .leading, spacing: 6) {
                        Text(device.display_name)
                        if device.current { Text("This device").font(AppleTypography.footnote).foregroundStyle(.secondary) }
                    }
                    Spacer(minLength: 12)
                    Button("Remove") { removing = device }.frame(minHeight: 48).disabled(store.isPurchasing)
                }
                .padding(16).background(.white.opacity(0.06), in: RoundedRectangle(cornerRadius: 12))
            }
        }
    }

    private var account: some View {
        VStack(alignment: .leading, spacing: 12) {
            AppleUIText(store.accountEmail ?? "Torve account").font(AppleTypography.headline)
            Button("Sign out") { Task { await store.signOut() } }.accessibilityIdentifier("account.signout").frame(minHeight: 48).disabled(store.isPurchasing)
            Button("Delete Torve account", role: .destructive) { showDeleteAccount = true }.frame(minHeight: 48).disabled(store.isPurchasing)
        }
    }
}

// tvOS presents the source documents in the app because there is no system browser.
private enum ApplePurchasePolicy: String, Identifiable {
    case terms, privacy

    var id: Self { self }
    var title: String { self == .terms ? "Terms of Use" : "Privacy Policy" }
    var url: URL {
        switch self {
        case .terms: URL(string: "https://www.apple.com/legal/internet-services/itunes/dev/stdeula/")!
        case .privacy: URL(string: "https://www.torve.app/privacy.html")!
        }
    }
}

#if os(tvOS)
private struct AppleTVPurchasePolicy: View {
    let policy: ApplePurchasePolicy
    @Environment(\.dismiss) private var dismiss
    @FocusState private var focus: String?
    @State private var document: String?
    @State private var failed = false
    @State private var attempt = 0

    var body: some View {
        VStack(alignment: .leading, spacing: 22) {
            HStack {
                AppleUIText(policy.title).font(AppleTypography.title2.weight(.semibold))
                Spacer()
                Button { dismiss() } label: { AppleUIText("Done") }
                    .focused($focus, equals: "policy.done")
                    .accessibilityIdentifier("premium.policy.done")
            }
            if let document {
                ScrollView {
                    AppleTVReadableText(text: document, identifier: "premium.policy.document",
                                        prefix: "policy.text", upTarget: "policy.done", focus: $focus)
                }
            } else if failed {
                AppleUIText("Could not load the full document.")
                Text(verbatim: policy.url.absoluteString).font(AppleAccessTheme.noteFont).foregroundStyle(.secondary)
                Button { attempt += 1 } label: { AppleUIText("Try again") }
            } else {
                ProgressView()
            }
            Spacer(minLength: 0)
        }
        .frame(maxWidth: 1100, maxHeight: .infinity, alignment: .topLeading)
        .padding(48).frame(maxWidth: .infinity)
        .background(AppleAccessTheme.background.ignoresSafeArea())
        .foregroundStyle(AppleAccessTheme.text)
        .tint(AppleAccessTheme.accent)
        .buttonStyle(AppleAccessButtonStyle(tone: .quiet))
        .onExitCommand { dismiss() }
        .task(id: attempt) { await loadDocument() }
    }

    private func loadDocument() async {
        failed = false
        do {
            let request = URLRequest(url: policy.url, timeoutInterval: 15)
            let (data, response) = try await URLSession.shared.data(for: request)
            guard let http = response as? HTTPURLResponse, http.statusCode == 200,
                  http.url?.host == policy.url.host,
                  let html = String(data: data, encoding: .utf8),
                  let text = documentText(from: html) else {
                throw URLError(.cannotParseResponse)
            }
            document = text
        } catch {
            guard !Task.isCancelled else { return }
            failed = true
        }
    }

    private func documentText(from html: String) -> String? {
        let tag = policy == .terms ? "main" : "article"
        guard let range = html.range(of: "(?is)<\(tag)\\b[^>]*>.*?</\(tag)>", options: .regularExpression) else { return nil }
        let body = String(html[range])
        // These two pages publish the agreement and privacy policy as headings and paragraphs.
        guard let blocks = try? NSRegularExpression(pattern: #"(?is)<(h[1-3]|p|li)\b[^>]*>(.*?)(?=</?(?:h[1-3]|p|li|div|section|article|main)\b|$)"#) else { return nil }
        let paragraphs = blocks.matches(in: body, range: NSRange(body.startIndex..., in: body)).compactMap { match -> String? in
            guard let range = Range(match.range(at: 2), in: body) else { return nil }
            return String(body[range])
                .replacingOccurrences(of: #"(?i)<br\s*/?>"#, with: "\u{2029}", options: .regularExpression)
                .replacingOccurrences(of: "<[^>]+>", with: "", options: .regularExpression)
                .replacingOccurrences(of: #"[ \t\r\n]+"#, with: " ", options: .regularExpression)
                .replacingOccurrences(of: "\u{2029}", with: "\n\n")
                .trimmingCharacters(in: .whitespacesAndNewlines)
        }.filter { !$0.isEmpty }
        return paragraphs.count < 2 ? nil : paragraphs.joined(separator: "\n\n")
    }
}
#endif
