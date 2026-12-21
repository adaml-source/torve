import SwiftUI
import shared

/// TV controls expose the same source-organization settings without swipe-only actions.
struct TVSourceFiltersSettings: View {
    @ObservedObject private var preferences = ApplePreferencesStore.shared
    @State private var editor: TVSourceRuleKind?
    @State private var resetting = false
    @State private var returnFocus = "sourceFilters.pattern.add"
    @FocusState private var focusedAction: String?
    private var state: SettingsUiState { preferences.state }
    private var vm: SettingsViewModel { preferences.vm }

    var body: some View {
        VStack(alignment: .leading, spacing: 24) {
            TVSettingsGroup("Regex Patterns") {
                Text("Regex patterns filter streams. Toggle individual patterns to enable or disable them.")
                    .font(AppleTypography.caption).foregroundStyle(AppleAccessTheme.muted)
                if state.regexPatterns.isEmpty { Text("No custom patterns configured").foregroundStyle(AppleAccessTheme.muted) }
                ForEach(Array(state.regexPatterns.enumerated()), id: \.offset) { index, rule in
                    VStack(alignment: .leading, spacing: 12) {
                        Toggle(isOn: Binding(get: { rule.enabled }, set: { _ in vm.toggleRegexPattern(index: Int32(index)) })) {
                            VStack(alignment: .leading, spacing: 8) {
                                Text(rule.label.isEmpty ? rule.pattern : rule.label)
                                Text(rule.pattern).font(.system(size: 23, design: .monospaced))
                                    .foregroundStyle(AppleAccessTheme.muted).lineLimit(2)
                            }
                        }.accessibilityIdentifier("sourceFilters.pattern.\(index).enabled")
                        Button("Delete", role: .destructive) { vm.removeRegexPattern(index: Int32(index)) }
                            .accessibilityIdentifier("sourceFilters.pattern.\(index).remove")
                    }
                }
                Button("Add Pattern") { returnFocus = "sourceFilters.pattern.add"; editor = .pattern }
                    .focused($focusedAction, equals: "sourceFilters.pattern.add")
                    .accessibilityIdentifier("sourceFilters.pattern.add")
            }
            TVSettingsGroup("Stream Groups") {
                Text("Stream groups organize search results by matching regex patterns. Lower priority numbers appear first.")
                    .font(AppleTypography.caption).foregroundStyle(AppleAccessTheme.muted)
                if state.streamGroups.isEmpty { Text("No stream groups configured").foregroundStyle(AppleAccessTheme.muted) }
                ForEach(state.streamGroups.enumerated().sorted { $0.element.priority < $1.element.priority }, id: \.offset) { index, group in
                    VStack(alignment: .leading, spacing: 12) {
                        Toggle(isOn: Binding(get: { group.enabled }, set: { _ in vm.toggleStreamGroup(index: Int32(index)) })) {
                            VStack(alignment: .leading, spacing: 8) {
                                Text(group.name)
                                Text(group.matchPattern).font(.system(size: 23, design: .monospaced))
                                    .foregroundStyle(AppleAccessTheme.muted).lineLimit(2)
                                HStack { Text("Priority"); Text(String(group.priority)) }.font(AppleTypography.caption).foregroundStyle(AppleAccessTheme.muted)
                            }
                        }.accessibilityIdentifier("sourceFilters.group.\(index).enabled")
                        Button("Delete", role: .destructive) { vm.removeStreamGroup(index: Int32(index)) }
                            .accessibilityIdentifier("sourceFilters.group.\(index).remove")
                    }
                }
                Button("Add Group") { returnFocus = "sourceFilters.group.add"; editor = .group }
                    .focused($focusedAction, equals: "sourceFilters.group.add")
                    .accessibilityIdentifier("sourceFilters.group.add")
                Button("Reset to Defaults", role: .destructive) { resetting = true }
                    .accessibilityIdentifier("sourceFilters.group.reset")
            }
        }
        .fullScreenCover(item: $editor, onDismiss: { focusedAction = returnFocus }) { kind in
            TVSourceRuleEditor(kind: kind, close: { editor = nil }) { name, pattern, priority in
                if kind == .pattern { vm.addRegexPattern(label: name, pattern: pattern) }
                else { vm.addStreamGroup(name: name, matchPattern: pattern, priority: priority) }
                editor = nil
            }
        }
        .appleConfirmationDialog("Reset stream groups to defaults?", isPresented: $resetting, titleVisibility: .visible) {
            Button("Reset", role: .destructive) { vm.resetStreamGroups() }
            Button("Cancel", role: .cancel) {}
        }
    }
}

private enum TVSourceRuleKind: String, Identifiable {
    case pattern, group
    var id: String { rawValue }
    var title: String { self == .pattern ? "Add Pattern" : "Add Group" }
}

private struct TVSourceRuleEditor: View {
    let kind: TVSourceRuleKind
    let close: () -> Void
    let save: (String, String, Int32) -> Void
    @State private var name = ""
    @State private var pattern = ""
    @State private var priority = "99"
    private var validPattern: Bool { !pattern.isEmpty && (try? NSRegularExpression(pattern: pattern)) != nil }
    private var validPriority: Int32? { Int32(priority.trimmingCharacters(in: .whitespacesAndNewlines)) }
    private var canSave: Bool {
        validPattern && (kind == .pattern || (!name.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty && validPriority != nil))
    }
    var body: some View {
        TVSettingsDetailPage(title: kind.title, close: close) {
            TVSettingsGroup(kind == .pattern ? "Regex Patterns" : "Stream Groups") {
                TVSettingsField("Name", text: $name).accessibilityIdentifier("sourceFilters.editor.name")
                TVSettingsField("Pattern", text: $pattern).accessibilityIdentifier("sourceFilters.editor.pattern")
                if !pattern.isEmpty && !validPattern {
                    Text("Invalid regular expression").foregroundStyle(AppleAccessTheme.muted)
                        .accessibilityIdentifier("sourceFilters.editor.error")
                }
                if kind == .group {
                    TVSettingsField("Priority", text: $priority).accessibilityIdentifier("sourceFilters.editor.priority")
                }
                Button("Save") { save(name.trimmingCharacters(in: .whitespacesAndNewlines), pattern, validPriority ?? 99) }
                    .disabled(!canSave).accessibilityIdentifier("sourceFilters.editor.save")
            }
        }
    }
}
