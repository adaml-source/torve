import SwiftUI
import shared

@MainActor final class TVProfilesStore: ObservableObject {
    let vm = KoinViewModelFactory.profileViewModel()
    @Published var state: ProfileUiState
    private var collector: Closeable?
    init() {
        state = vm.state.value as! ProfileUiState
        collector = FlowCollectorHelper.shared.collect(flow: vm.state) { [weak self] value in
            DispatchQueue.main.async {
                if let value = value as? ProfileUiState { self?.state = value }
            }
        }
    }
    deinit { collector?.close() }
}

/// Every switch uses the shared PIN and Family checks before changing the owner.
struct TVProfilesScreen: View {
    var embedded = false
    let familySettings: () -> Void
    @StateObject private var profiles = TVProfilesStore()
    @ObservedObject private var family = AppleFamilyStore.shared
    @Environment(\.dismiss) private var dismiss
    @State private var pendingAdult: String?
    @State private var pin = ""
    @State private var name = ""
    @FocusState private var focus: String?
    @State private var lastProfileFocus: String?
    private var canManage: Bool { !family.restrictedSettings }

    var body: some View {
        VStack(alignment: .leading, spacing: 24) {
                if !embedded {
                    HStack {
                        Text("Who's watching?").font(AppleTypography.title)
                        Spacer()
                        Button("Done") { dismiss() }.accessibilityIdentifier("profiles.done")
                            .focused($focus, equals: "profiles.done")
                            .onMoveCommand { if $0 == .down { returnToProfiles() } }
                    }.focusSection()
                }
                ScrollView {
                HStack(alignment: .top, spacing: 28) {
                    TVSettingsGroup("Choose a profile") {
                        if profiles.state.isLoading && profiles.state.profiles.isEmpty { ProgressView("Loading profiles") }
                        ForEach(profiles.state.profiles, id: \.id) { profile in
                            Button { choose(profile) } label: {
                                HStack(spacing: 16) {
                                    Image(systemName: family.state.access.configuration.kids[profile.id] == nil ? "person.crop.circle" : "face.smiling")
                                    VStack(alignment: .leading, spacing: 4) {
                                        Text(profile.name)
                                        Text(summary(profile)).font(AppleTypography.caption).foregroundStyle(AppleAccessTheme.muted)
                                    }
                                    Spacer(minLength: 8)
                                    if profiles.state.activeProfile?.id == profile.id { Image(systemName: "checkmark.circle.fill") }
                                }
                            }.buttonStyle(TVSettingsButtonStyle(selected: profiles.state.activeProfile?.id == profile.id))
                                .focused($focus, equals: profile.id)
                                .onMoveCommand { direction in moveProfile(profile.id, direction) }
                                .disabled(profiles.state.isSavingProfile || family.state.busy)
                                .accessibilityIdentifier("profiles.select.\(profile.id)")
                            if canManage {
                                Button("Edit \(profile.name)") { profiles.vm.showEditDialog(profile: profile) }
                                    .accessibilityIdentifier("profiles.edit.\(profile.id)")
                                    .focused($focus, equals: "edit." + profile.id)
                                    .onMoveCommand { direction in moveProfile("edit." + profile.id, direction) }
                            }
                        }
                    }.frame(maxWidth: embedded ? 440 : 580).focusSection()
                    VStack(alignment: .leading, spacing: 24) {
                        if pendingAdult != nil {
                            TVSettingsGroup("Parent approval") {
                                Text("Enter your parent PIN to open this adult profile.").foregroundStyle(AppleAccessTheme.muted)
                                FamilyParentEntry(store: family)
                                Button("Cancel") { pendingAdult = nil; family.vm.cancelPin() }
                            }
                        } else if let id = profiles.state.pinPromptProfileId {
                            TVSettingsGroup("Enter profile PIN") {
                                TVSettingsField("4-digit PIN", text: $pin, secure: true)
                                    .accessibilityIdentifier("profiles.pin")
                                if let error = profiles.state.pinError { AppleUIText(error).foregroundStyle(.red) }
                                Button("Unlock profile") { profiles.vm.verifyPinAndSwitch(profileId: id, pin: pin); pin = "" }
                                    .disabled(pin.count != 4).accessibilityIdentifier("profiles.unlock")
                                Button("Cancel") { profiles.vm.dismissPinPrompt(); pin = "" }
                            }
                        } else if let profile = profiles.state.editingProfile, canManage {
                            TVProfileEditor(profile: profile, store: profiles).id(profile.id)
                        } else {
                            TVSettingsGroup("Profiles & parental controls") {
                                Text("Each profile keeps its own connections, watchlist and progress.").foregroundStyle(AppleAccessTheme.muted)
                                Text("Kids see only verified titles at their selected rating or lower, from sources you approve. Unrated and blocked titles stay hidden.")
                                    .foregroundStyle(AppleAccessTheme.muted).fixedSize(horizontal: false, vertical: true)
                                Button("Family controls & parent PIN", action: familySettings)
                                    .accessibilityIdentifier("profiles.family")
                                    .focused($focus, equals: "profiles.family")
                                    .onMoveCommand { direction in
                                        if direction == .left { returnToProfiles() }
                                        else if direction == .up && !embedded { focus = "profiles.done" }
                                    }
                            }
                            if canManage {
                                TVSettingsGroup("Add a profile") {
                                    TVSettingsField("Profile name", text: $name)
                                    Button("Add profile") { profiles.vm.createProfile(name: name, avatarIndex: 0); name = "" }
                                        .disabled(name.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty || profiles.state.isSavingProfile || profiles.state.profiles.count >= 8)
                                }
                            }
                        }
                        if let error = profiles.state.error { AppleUIText(error).foregroundStyle(.red).fixedSize(horizontal: false, vertical: true) }
                    }.frame(maxWidth: .infinity, alignment: .topLeading).focusSection()
                }
                }
            }.padding(embedded ? 0 : 48)
        .background(AppleAccessTheme.background)
        .buttonStyle(TVSettingsButtonStyle(expanded: false))
        .task {
            profiles.vm.loadProfiles()
            if !embedded { returnToProfiles() }
        }
        .onChange(of: focus) { _, value in
            if let value, profiles.state.profiles.contains(where: { value == $0.id || value == "edit." + $0.id }) { lastProfileFocus = value }
        }
        .onChange(of: family.state.access.parentAuthorized) { _, authorized in
            if authorized, let id = pendingAdult { pendingAdult = nil; profiles.vm.switchProfile(id: id) }
        }
        .onChange(of: pin) { _, value in pin = String(value.filter { $0.isASCII && $0.isNumber }.prefix(4)) }
        .onExitCommand(perform: exitAction)
    }
    private func returnToProfiles() {
        focus = lastProfileFocus ?? profiles.state.activeProfile?.id ?? profiles.state.profiles.first?.id
    }
    private func moveProfile(_ id: String, _ direction: MoveCommandDirection) {
        if direction == .up && id == profiles.state.profiles.first?.id && !embedded {
            DispatchQueue.main.async { focus = "profiles.done" }
        } else if direction == .right && pendingAdult == nil && profiles.state.pinPromptProfileId == nil && profiles.state.editingProfile == nil {
            lastProfileFocus = id
            DispatchQueue.main.async { focus = "profiles.family" }
        }
    }
    private var exitAction: (() -> Void)? {
        if embedded && pendingAdult == nil && profiles.state.pinPromptProfileId == nil && profiles.state.editingProfile == nil { return nil }
        return {
            if pendingAdult != nil { pendingAdult = nil; family.vm.cancelPin() }
            else if profiles.state.pinPromptProfileId != nil { profiles.vm.dismissPinPrompt(); pin = "" }
            else if let profile = profiles.state.editingProfile { profiles.vm.dismissEditDialog(); focus = profile.id }
            else { dismiss() }
        }
    }

    private func choose(_ profile: UserProfile) {
        profiles.vm.dismissEditDialog(); profiles.vm.dismissPinPrompt(); pin = ""; pendingAdult = nil
        if family.state.access.configuration.enabled && family.state.access.configuration.kids[profile.id] == nil && !family.state.access.parentAuthorized {
            pendingAdult = profile.id
        } else { profiles.vm.switchProfile(id: profile.id) }
    }
    private func summary(_ profile: UserProfile) -> String {
        if let rules = family.state.access.configuration.kids[profile.id] { return rules.maximumAge == 0 ? "Kids · All ages" : "Kids · Up to age \(rules.maximumAge)" }
        let rating = profile.maxContentRating.map { "Up to \($0.label)" } ?? "Adult"
        return rating + (profile.pin != nil || family.state.access.configuration.enabled ? " · PIN protected" : "")
    }
}

private struct TVProfileEditor: View {
    let profile: UserProfile
    @ObservedObject var store: TVProfilesStore
    @State private var name: String
    @State private var rating: String
    @State private var newPin = ""
    @State private var changePin = false
    private let ratings: [(String, ContentRating?)] = [("No rating limit", nil), ("G", .g), ("PG", .pg), ("PG-13", .pg13), ("R", .r)]
    init(profile: UserProfile, store: TVProfilesStore) {
        self.profile = profile; self.store = store
        _name = State(initialValue: profile.name)
        _rating = State(initialValue: profile.maxContentRating == .nc17 ? "No rating limit" : profile.maxContentRating?.label ?? "No rating limit")
    }
    var body: some View {
        TVSettingsGroup("Edit profile") {
            TVSettingsField("Profile name", text: $name)
            TVChoicePicker(title: "Maximum rating", identifier: "profiles.rating", selection: $rating,
                options: ratings.map { TVChoiceOption(id: $0.0, label: $0.0) }, settingsRow: true)
            Text("Only this rating or lower is shown. Titles without a verified rating stay hidden.")
                .font(AppleTypography.caption).foregroundStyle(AppleAccessTheme.muted)
            Toggle("Change profile PIN", isOn: $changePin).toggleStyle(TVSettingsToggleStyle())
            if changePin {
                TVSettingsField("New 4-digit PIN · leave empty to remove", text: $newPin, secure: true)
                    .onChange(of: newPin) { _, value in newPin = String(value.filter { $0.isASCII && $0.isNumber }.prefix(4)) }
            }
            Button("Save profile") {
                store.vm.saveProfile(id: profile.id, name: name, rating: ratings.first { $0.0 == rating }?.1,
                    newPin: newPin.isEmpty ? nil : newPin, changePin: changePin)
            }.disabled(name.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty || store.state.isSavingProfile || (changePin && !newPin.isEmpty && newPin.count != 4))
                .accessibilityIdentifier("profiles.save")
            Button("Cancel") { store.vm.dismissEditDialog() }
        }
    }
}

#if DEBUG
/// Runs only in a newly created simulator. Screens remain production components.
struct TVStatusReview: View {
    @State private var ready = false
    @State private var failure: String?
    private var mode: String { ProcessInfo.processInfo.arguments.first { $0.hasPrefix("--status-screen=") }?.components(separatedBy: "=").last ?? "profiles" }
    var body: some View {
        Group {
            if ready {
                if mode == "settings" { TVSettingsPanel(initialSection: "Playback") }
                else if mode == "playback" { ApplePlayerView(url: "http://127.0.0.1:18174/playback.mp4", title: "Original playback verification") }
                else { TVProfilesScreen { } }
            } else if let failure { Text(failure) }
            else { ProgressView("Preparing isolated profiles") }
        }.preferredColorScheme(.dark).task {
            guard !ready else { return }
            let vm = KoinViewModelFactory.profileViewModel()
            func state() -> ProfileUiState { vm.state.value as! ProfileUiState }
            func wait(_ condition: () -> Bool) async throws {
                for _ in 0..<150 {
                    if condition() { return }
                    try await Task.sleep(for: .milliseconds(100))
                }
                throw CocoaError(.validationMissingMandatoryProperty)
            }
            do {
                // This helper must never seed a signed-in or already-used account.
                guard try await AppleViewModels.shared.auth().getCurrentUser() == nil else { throw CocoaError(.validationMissingMandatoryProperty) }
                try await AppleViewModels.shared.familyControls().initialize()
                vm.loadProfiles(); try await wait { state().activeProfile != nil }
                guard state().profiles.count == 1, let parent = state().activeProfile else { throw CocoaError(.validationMissingMandatoryProperty) }
                vm.updateProfileName(id: parent.id, name: "Parent")
                try await wait { state().profiles.first?.name == "Parent" }
                vm.setProfilePin(id: parent.id, pin: "2468")
                try await wait { state().profiles.first?.pin != nil }
                vm.createProfile(name: "Kids", avatarIndex: 6)
                try await wait { state().profiles.count == 2 }
                guard let child = state().profiles.first(where: { $0.id != parent.id }) else { throw CocoaError(.validationMissingMandatoryProperty) }
                vm.setContentRating(id: child.id, rating: .g)
                try await wait { state().profiles.first(where: { $0.id == child.id })?.maxContentRating == .g }
                vm.switchProfile(id: child.id); try await wait { state().activeProfile?.id == child.id }
                vm.switchProfile(id: parent.id); try await wait { state().pinPromptProfileId == parent.id }
                guard state().activeProfile?.id == child.id else { throw CocoaError(.validationMissingMandatoryProperty) }
                vm.verifyPinAndSwitch(profileId: parent.id, pin: "0000")
                try await wait { state().pinError != nil }
                guard state().activeProfile?.id == child.id else { throw CocoaError(.validationMissingMandatoryProperty) }
                vm.verifyPinAndSwitch(profileId: parent.id, pin: "2468")
                try await wait { state().activeProfile?.id == parent.id && state().pinPromptProfileId == nil }
                if mode == "pin" { vm.switchProfile(id: child.id); try await wait { state().activeProfile?.id == child.id }; vm.switchProfile(id: parent.id); try await wait { state().pinPromptProfileId != nil } }
                Self.save(["passed": true, "productionProfileViewModel": true, "gProfileSelectable": true,
                    "adultSwitchRequiresPin": true, "wrongPinRetainsChild": true, "correctPinSwitches": true,
                    "kind": "Native production view model actions; remote interaction requires desktop session"])
                ready = true
            } catch { failure = "Isolated profile check failed"; Self.save(["passed": false, "error": "Isolated profile check failed"]) }
        }
    }
    static func save(_ report: [String: Any]) {
        if let data = try? JSONSerialization.data(withJSONObject: report, options: [.sortedKeys]) {
            try? data.write(to: FileManager.default.urls(for: .documentDirectory, in: .userDomainMask)[0].appendingPathComponent("tvos-profiles.json"), options: .atomic)
        }
    }
}
#endif
