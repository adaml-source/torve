import UIKit
import shared

/// Every AI request names its recipient and data before any provider network call.
@MainActor final class AppleAISharingPermission: NSObject, AppleAiConsentPresenter {
    private struct Request {
        let provider: String
        let owner: String
        let reply: AppleAiConsentReply
    }
    private static let shared = AppleAISharingPermission()
    private var requests: [Request] = []
    private var presenting = false

    static func install() {
        AppleAiConsent.shared.presenter = shared
    }

    nonisolated func request(provider: String, reply: AppleAiConsentReply) {
        Task { @MainActor in
            Self.shared.requests.append(Request(provider: provider,
                owner: AppleViewModels.shared.nativeFeatures().owner(), reply: reply))
            Self.shared.presentNext()
        }
    }

    private func presentNext() {
        guard !presenting, !requests.isEmpty else { return }
        let request = requests.removeFirst()
        let providers = ["CLAUDE": ("Anthropic Claude", "api.anthropic.com"),
                         "CHATGPT": ("OpenAI", "api.openai.com"),
                         "GEMINI": ("Google Gemini", "generativelanguage.googleapis.com"),
                         "PERPLEXITY": ("Perplexity", "api.perplexity.ai"),
                         "DEEPSEEK": ("DeepSeek", "api.deepseek.com")]
        guard let provider = providers[request.provider],
              request.owner == AppleViewModels.shared.nativeFeatures().owner(),
              let scene = UIApplication.shared.connectedScenes.compactMap({ $0 as? UIWindowScene })
                .first(where: { $0.activationState == .foregroundActive }),
              var controller = scene.windows.first(where: \.isKeyWindow)?.rootViewController else {
            request.reply.complete(allowed: false)
            presentNext()
            return
        }
        while let presented = controller.presentedViewController { controller = presented }
        // Do not stack a sharing prompt on an unrelated confirmation.
        guard !(controller is UIAlertController) else {
            request.reply.complete(allowed: false)
            presentNext()
            return
        }
        presenting = true
        let alert = UIAlertController(title: "Share text with \(provider.0)?",
            message: "Torve will send the search or custom-section text you entered to \(provider.0) (\(provider.1)), using your saved API key. The provider also receives your network address and applies its own privacy and retention terms. Avoid including private information in your text. Allow this request?",
            preferredStyle: .alert)
        let finish: (Bool) -> Void = { [weak self] allowed in
            let sameOwner = request.owner == AppleViewModels.shared.nativeFeatures().owner()
            request.reply.complete(allowed: allowed && sameOwner)
            self?.presenting = false
            DispatchQueue.main.async { self?.presentNext() }
        }
        alert.addAction(UIAlertAction(title: "Cancel", style: .cancel) { _ in finish(false) })
        alert.addAction(UIAlertAction(title: "Allow this request", style: .default) { _ in finish(true) })
        controller.present(alert, animated: true)
    }
}
