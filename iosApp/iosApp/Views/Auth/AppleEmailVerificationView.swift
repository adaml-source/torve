import SwiftUI

struct AppleEmailVerificationView: View {
    @ObservedObject private var store = StoreKitManager.shared
    @Environment(\.scenePhase) private var scenePhase
    @State private var checking = false
    @State private var checkInFlight = false
    @State private var sending = false
    @State private var signingOut = false
    @State private var status: String?
    @State private var resendAvailableAt = Date.distantPast
    private var busy: Bool { checking || sending || signingOut }

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 28) {
                TorveBrandmark().frame(width: 120, height: 36)
                VStack(alignment: .leading, spacing: 12) {
                    Image(systemName: "envelope.badge").font(.system(size: 30, weight: .light))
                        .foregroundStyle(.secondary).padding(.bottom, 4)
                    Text("Check your email").font(.title2.weight(.semibold))
                    Text("Confirm your email address to finish creating your Torve account.")
                        .foregroundStyle(.secondary).fixedSize(horizontal: false, vertical: true)
                    if let email = store.accountEmail {
                        Text(email).font(.callout.weight(.medium)).textSelection(.enabled)
                    }
                }
                VStack(alignment: .leading, spacing: 12) {
                    Button {
                        Task { await check(showPending: true) }
                    } label: {
                        HStack(spacing: 10) {
                            if checking { ProgressView() }
                            AppleUIText(checking ? "Checking…" : "I’ve confirmed my email")
                        }.frame(maxWidth: .infinity)
                    }.buttonStyle(AppleAccessButtonStyle(tone: .primary, expanded: true))
                        .disabled(busy).accessibilityIdentifier("auth.verification.check")
                    Button(sending ? "Sending…" : "Send another email") {
                        sending = true
                        Task {
                            let error = await store.resendVerificationEmail()
                            sending = false
                            status = error ?? "Email sent. Check your inbox and spam folder."
                            if error == nil { resendAvailableAt = Date().addingTimeInterval(60) }
                        }
                    }.buttonStyle(AppleAccessButtonStyle(tone: .quiet))
                        .disabled(busy || store.currentTime < resendAvailableAt)
                        .accessibilityIdentifier("auth.verification.resend")
                    if let status {
                        AppleUIText(status).font(.footnote).foregroundStyle(.secondary)
                            .fixedSize(horizontal: false, vertical: true)
                            .accessibilityIdentifier("auth.verification.status")
                    }
                }
                Text("After confirming, return to Torve. We’ll check again automatically.")
                    .font(.footnote).foregroundStyle(.secondary)
                Button(signingOut ? "Signing out…" : "Sign out") {
                    signingOut = true
                    Task {
                        await store.signOut()
                        signingOut = false
                        status = store.message
                    }
                }.buttonStyle(AppleAccessButtonStyle(tone: .quiet)).disabled(busy)
                    .accessibilityIdentifier("auth.verification.signOut")
            }.padding(28).padding(.top, 40).frame(maxWidth: 440, alignment: .leading)
                .frame(maxWidth: .infinity, alignment: .center)
        }
        .background(AppleAccessTheme.background.ignoresSafeArea())
        .accessibilityIdentifier("auth.verification")
        .onChange(of: scenePhase) { _, phase in
            if phase == .active { Task { await check(showPending: false) } }
        }
        .task(id: store.accountEmail) {
            while !Task.isCancelled && store.needsEmailVerification {
                do { try await Task.sleep(for: .seconds(15)) } catch { return }
                store.tick()
                await check(showPending: false)
            }
        }
    }

    @MainActor private func check(showPending: Bool) async {
        guard !busy, !checkInFlight else { return }
        checkInFlight = true
        checking = showPending
        defer { checkInFlight = false; checking = false }
        let verified = await store.checkEmailVerification()
        if !verified && showPending {
            status = "We couldn’t confirm your email yet. Open the link in your email, then try again."
        }
    }
}
