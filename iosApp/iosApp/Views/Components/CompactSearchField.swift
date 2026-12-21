import SwiftUI

struct CompactSearchField: View {
    let prompt: String
    @Binding var text: String
    let identifier: String
    var onSubmit: () -> Void = {}
    var aiEnabled: Bool? = nil
    var onAiToggle: () -> Void = {}
    var inline = false
    var requestFocus = false
    @FocusState private var editing: Bool

    var body: some View {
        HStack(spacing: 8) {
            Image(systemName: "magnifyingglass").foregroundStyle(.secondary).accessibilityHidden(true)
            TextField(LocalizedStringKey(prompt), text: $text)
                .textInputAutocapitalization(.never)
                .autocorrectionDisabled()
                .submitLabel(.search)
                .focused($editing)
                .task {
                    guard requestFocus else { return }
                    await Task.yield()
                    editing = true
                }
                .accessibilityIdentifier(identifier)
                .onSubmit { editing = false; onSubmit() }
            if let aiEnabled {
                Button(action: onAiToggle) {
                    Text("AI").font(.subheadline.weight(.semibold))
                        .frame(minWidth: 44, minHeight: 44)
                        .foregroundStyle(aiEnabled ? Color.black : Color.primary)
                        .background(aiEnabled ? AppleAccessTheme.accent : Color.primary.opacity(0.06), in: RoundedRectangle(cornerRadius: 9))
                }.buttonStyle(.plain)
                    .accessibilityLabel("AI search")
                    .accessibilityValue(aiEnabled ? "On" : "Off")
                    .accessibilityAddTraits(aiEnabled ? .isSelected : [])
                    .accessibilityIdentifier("search.ai.toggle")
            }
            if !text.isEmpty {
                Button { text = "" } label: { Image(systemName: "xmark.circle.fill") }
                    .foregroundStyle(.secondary)
                    .frame(minWidth: 32, minHeight: 44)
                    .accessibilityLabel("Clear search")
                    .accessibilityIdentifier(identifier + ".clear")
            }
        }
        .padding(.horizontal, 12)
        .frame(minHeight: 44)
        .background(SVColor.surfaceVariant, in: RoundedRectangle(cornerRadius: 12))
        .overlay(RoundedRectangle(cornerRadius: 12).stroke(editing ? AppleAccessTheme.action : Color.primary.opacity(0.1),
                                                            lineWidth: editing ? 1.5 : 1))
        .padding(.horizontal, inline ? 0 : 16)
        .padding(.vertical, inline ? 0 : 8)
    }
}

/// Keep the same query binding while changing search scope or opening a detail.
struct PhoneSearchToolbar<Scope: View, Tools: View>: View {
    @Binding var query: String
    let prompt: String
    let identifier: String
    var onSubmit: () -> Void = {}
    var aiEnabled: Bool? = nil
    var onAiToggle: () -> Void = {}
    @ViewBuilder var scope: (_ compact: Bool) -> Scope
    @ViewBuilder var tools: () -> Tools
    @State private var open = false
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @Environment(\.dynamicTypeSize) private var typeSize

    var body: some View {
        let expanded = open || !query.isEmpty || aiEnabled == true
        HStack(spacing: 4) {
            if expanded {
                Button {
                    if aiEnabled == true { onAiToggle() }
                    query = ""
                    open = false
                } label: {
                    Image(systemName: "chevron.backward").frame(width: 44, height: 44).contentShape(Rectangle())
                }.accessibilityLabel("Close search").accessibilityIdentifier("search.collapse")
                CompactSearchField(prompt: prompt, text: $query, identifier: identifier, onSubmit: onSubmit,
                    aiEnabled: aiEnabled, onAiToggle: onAiToggle, inline: true, requestFocus: open)
                    .transition(.move(edge: .leading).combined(with: .opacity))
                scope(true)
            } else {
                Button { open = true } label: {
                    Image(systemName: "magnifyingglass").font(.title3.weight(.semibold))
                        .frame(width: 44, height: 44).contentShape(Rectangle())
                }.accessibilityLabel("Search").accessibilityIdentifier("search.expand")
                scope(typeSize.isAccessibilitySize)
                tools()
            }
        }
        .buttonStyle(.plain)
        .padding(.horizontal, 10).padding(.vertical, 4)
        .frame(maxWidth: 760)
        .animation(reduceMotion ? nil : .easeInOut(duration: 0.18), value: expanded)
    }
}
