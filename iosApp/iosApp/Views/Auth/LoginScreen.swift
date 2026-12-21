import SwiftUI
import shared

struct LoginScreen: View {
    @Environment(AppRouter.self) private var router

    @State private var showingForm = false
    @FocusState private var passwordFocus: Bool
    @State private var isRegisterMode = false
    @State private var email = ""
    @State private var password = ""
    @State private var displayName = ""
    @State private var error: String?
    @State private var isLoading = false

    private let authClient: AuthClient = {
        return AppleViewModels.shared.auth()
    }()

    var body: some View {
        Group {
            if showingForm {
                ScrollView {
                    VStack(alignment: .leading, spacing: 16) {
                        Button { password = ""; error = nil; showingForm = false } label: {
                            Label("Back", systemImage: "chevron.left").frame(minHeight: 44)
                        }.disabled(isLoading)
                        AppleUIText(isRegisterMode ? "Create account" : "Sign in")
                            .font(.largeTitle.bold()).foregroundStyle(.white)
                        if isRegisterMode {
                            TextField("Display Name", text: $displayName).textContentType(.nickname)
                                .textInputAutocapitalization(.words).autocorrectionDisabled().modifier(AccountField())
                        }
                        TextField("Email", text: $email)
                            .keyboardType(.emailAddress).textContentType(.username)
                            .textInputAutocapitalization(.never).autocorrectionDisabled()
                            .submitLabel(.next).onSubmit { passwordFocus = true }.modifier(AccountField())
                            .onChange(of: email) { _, _ in error = nil }.accessibilityIdentifier("auth.email")
                        SecureField("Password", text: $password)
                            .textContentType(isRegisterMode ? .newPassword : .password)
                            .focused($passwordFocus).submitLabel(.go).onSubmit(performAuth).modifier(AccountField())
                            .onChange(of: password) { _, value in if !value.isEmpty { error = nil } }
                            .accessibilityIdentifier("auth.password")
                        if !isRegisterMode {
                            Link("Forgot Password?", destination: URL(string: "https://www.torve.app/reset-password")!)
                                .font(.subheadline).frame(minHeight: 44)
                        }
                        if let error { AppleUIText(error).font(.callout).foregroundStyle(.white) }
                        Button(action: performAuth) {
                            Group {
                                if isLoading { ProgressView().tint(.black) }
                                else { AppleUIText(isRegisterMode ? "Create account" : "Sign in").font(.headline) }
                            }.frame(maxWidth: .infinity, minHeight: 54).foregroundStyle(.black)
                                .background(AppleAccessTheme.accent, in: Capsule())
                        }.disabled(!canSubmit).opacity(canSubmit ? 1 : 0.6)
                        Button(isRegisterMode ? "Sign in" : "Create account") {
                            password = ""; error = nil; isRegisterMode.toggle()
                        }.frame(minHeight: 44).disabled(isLoading)
                    }.padding(24).frame(maxWidth: 480).frame(maxWidth: .infinity)
                }.background(AppleWelcomeBackdrop().overlay(.black.opacity(0.46)))
            } else {
                AppleAccountEntry(email: { register in isRegisterMode = register; showingForm = true },
                    guest: { router.popToRoot() }, authenticated: { router.popToRoot() })
            }
        }.preferredColorScheme(.dark).tint(AppleAccessTheme.accent).navigationBarTitleDisplayMode(.inline)
    }

    // MARK: - Helpers

    private var canSubmit: Bool {
        !isLoading && !email.isEmpty && !password.isEmpty
    }

    private func performAuth() {
        guard canSubmit else { return }
        isLoading = true
        error = nil

        Task { @MainActor in
            defer { isLoading = false; password = "" }
            do {
                let result: AuthResult
                if isRegisterMode {
                    let name = displayName.trimmingCharacters(in: .whitespacesAndNewlines)
                    result = try await authClient.register(
                        email: email.trimmingCharacters(in: .whitespacesAndNewlines),
                        password: password,
                        displayName: name.isEmpty ? nil : name
                    )
                } else {
                    result = try await authClient.login(email: email.trimmingCharacters(in: .whitespacesAndNewlines), password: password)
                }
                if result.success {
                    UserDefaults.standard.set("email", forKey: "torve.auth.lastMethod")
                    router.popToRoot()
                } else {
                    self.error = result.error ?? "An unknown error occurred"
                }
            } catch {
                self.error = "Could not connect. Check your connection and try again."
            }
        }
    }
}

private struct AccountField: ViewModifier {
    func body(content: Content) -> some View {
        content.textFieldStyle(.plain).padding(.horizontal, 16).frame(minHeight: 54)
            .background(.white.opacity(0.13), in: RoundedRectangle(cornerRadius: 14))
    }
}
