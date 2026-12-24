import SwiftUI
import UIKit
import shared

/// A single focus surface. tvOS TextField paints its own enlarged editing plate,
/// which cannot be aligned with a second, separately drawn glass outline.
/// Use native text entry on selection and keep the page control's bounds fixed.
struct TVTextEntryControl: View {
    let title: String
    @Binding var text: String
    var secure = false
    var search = false
    var liveSearch = false
    var commit: ((String) -> Void)? = nil
    @Environment(\.isEnabled) private var enabled

    var body: some View {
        Button(action: edit) {
            HStack(spacing: 16) {
                if search { Image(systemName: "magnifyingglass").accessibilityHidden(true) }
                Text(text.isEmpty ? appleLocalizedString(title, language: ApplePreferencesStore.shared.state.appLanguage.code)
                     : secure ? String(repeating: "•", count: min(12, text.count)) : text)
                    .foregroundStyle(text.isEmpty ? AppleAccessTheme.muted : AppleAccessTheme.text)
                    .lineLimit(1).truncationMode(.tail)
                    .frame(maxWidth: .infinity, alignment: .leading)
            }
        }.buttonStyle(TVTextEntryStyle())
            .accessibilityLabel(LocalizedStringKey(title))
            .accessibilityValue(secure ? (text.isEmpty ? "Empty" : "Value entered") : text)
    }

    private func edit() {
        guard enabled,
              let scene = UIApplication.shared.connectedScenes.compactMap({ $0 as? UIWindowScene })
                .first(where: { $0.activationState == .foregroundActive }),
              var controller = scene.windows.first(where: \.isKeyWindow)?.rootViewController else { return }
        while let presented = controller.presentedViewController { controller = presented }
        guard !(controller is UIAlertController) else { return }
        let language = ApplePreferencesStore.shared.state.appLanguage.code
        let owner = AppleViewModels.shared.nativeFeatures().owner()
        let alert = UIAlertController(title: appleLocalizedString(title, language: language), message: nil, preferredStyle: .alert)
        let original = text
        let editor = TVNativeEntrySession(alert: alert) { value in
            guard owner == AppleViewModels.shared.nativeFeatures().owner() else { return }
            text = value
            commit?(value)
        }
        alert.addTextField { field in
            field.text = text; field.isSecureTextEntry = secure
            field.placeholder = appleLocalizedString(title, language: language)
            field.autocapitalizationType = .none; field.autocorrectionType = .no
            field.returnKeyType = search ? .search : .done
            field.accessibilityIdentifier = "textEntry.input"
            field.delegate = editor
            if liveSearch && !secure {
                field.addAction(UIAction { [weak field] _ in
                    guard owner == AppleViewModels.shared.nativeFeatures().owner(), let field else { return }
                    text = field.text ?? ""
                }, for: .editingChanged)
            }
        }
        alert.addAction(UIAlertAction(title: appleLocalizedString("Cancel", language: language), style: .cancel) { _ in
            if liveSearch && !secure && owner == AppleViewModels.shared.nativeFeatures().owner() { text = original }
        })
        let apply = UIAlertAction(title: appleLocalizedString(search ? "Search" : "Done", language: language), style: .default) { _ in editor.apply() }
        alert.addAction(apply); alert.preferredAction = apply
        controller.present(alert, animated: true) { alert.textFields?.first?.becomeFirstResponder() }
    }
}

/// The native keyboard's Search/Done key and the alert action commit through the
/// same path. Keep the delegate alive through the action without retaining alert.
private final class TVNativeEntrySession: NSObject, UITextFieldDelegate {
    weak var alert: UIAlertController?
    private var finished = false
    private let commit: (String) -> Void
    init(alert: UIAlertController, commit: @escaping (String) -> Void) { self.alert = alert; self.commit = commit }
    func textFieldShouldReturn(_ textField: UITextField) -> Bool { apply(); return false }
    func textFieldDidEndEditing(_ textField: UITextField, reason: UITextField.DidEndEditingReason) {
        if reason == .committed { apply() }
    }
    func apply() {
        guard !finished, let alert else { return }
        finished = true
        let value = alert.textFields?.first?.text ?? ""
        // The TV keyboard is presented above the alert. Dismissing the alert
        // itself can close just that keyboard, leaving an inert alert behind.
        // Dismiss from the alert's presenter to close the entire entry surface.
        if alert.isBeingDismissed {
            DispatchQueue.main.asyncAfter(deadline: .now() + 0.4) { [commit] in commit(value) }
        } else if let presenter = alert.presentingViewController {
            presenter.dismiss(animated: true) { [commit] in commit(value) }
        } else {
            alert.dismiss(animated: true) { [commit] in commit(value) }
        }
    }
}

private struct TVTextEntryStyle: ButtonStyle {
    @Environment(\.isFocused) private var focused
    @Environment(\.isEnabled) private var enabled
    func makeBody(configuration: Configuration) -> some View {
        configuration.label.font(TVLayout.controlFont)
            .padding(.horizontal, 20)
            .frame(maxWidth: .infinity, minHeight: TVLayout.controlHeight, maxHeight: TVLayout.controlHeight)
            .modifier(AppleGlassSurface(radius: TVLayout.controlHeight / 2,
                active: focused || configuration.isPressed, interactive: false))
            .opacity(enabled ? 1 : 0.42).focusEffectDisabled()
    }
}
