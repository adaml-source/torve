import SwiftUI
import shared

@MainActor final class AppleFamilyStore: ObservableObject {
    static let shared = AppleFamilyStore()
    let vm = AppleViewModels.shared.familySettings()
    @Published var state: FamilyControlsUiState
    private var collector: Closeable?
    private init() {
        state = vm.state.value as! FamilyControlsUiState
        collector = FlowCollectorHelper.shared.collect(flow: vm.state) { [weak self] value in
            DispatchQueue.main.async { if let value = value as? FamilyControlsUiState { self?.state = value } }
        }
    }
    var restrictedSettings: Bool { state.access.configuration.enabled && !state.access.parentAuthorized }
}

struct AppleFamilyGate<Content: View>: View {
    @ObservedObject private var store = AppleFamilyStore.shared
    @Environment(\.scenePhase) private var scenePhase
    @State private var settings = false
    @ViewBuilder let content: () -> Content
    var body: some View {
        Group {
            if !store.state.access.loaded { ProgressView("Loading profiles") }
            else if store.state.access.needsUnlock && !(store.state.access.parentAuthorized && store.vm.controls.needsAccountSignIn()) {
                ScrollView {
                    VStack(alignment: .leading, spacing: 24) {
                        AppleUILabel("Who's watching?", systemImage: "person.2").font(AppleTypography.title.bold())
                        Text("Adult profiles are protected by your parent PIN.").foregroundStyle(.secondary)
                        FamilyProfileChoices(store: store)
                        FamilyParentEntry(store: store)
                        Button("Family controls") { settings = true }
                    }.padding(32).frame(maxWidth: 900, alignment: .leading)
                }.background(Color.black.opacity(0.96)).foregroundStyle(.white)
            } else { content().id(store.vm.controls.contentSessionKey()) }
        }
        .sheet(isPresented: $settings) { NavigationStack { AppleFamilyControlsScreen() } }
        .onChange(of: scenePhase) { _, phase in
            if phase == .background { store.vm.controls.background() }
            if phase == .active { store.vm.controls.foreground(); store.vm.refresh() }
        }
        .onChange(of: store.state.access.needsUnlock) { _, locked in
            #if os(iOS)
            if locked { iOSPlaybackSession.shared.stop() }
            #endif
        }
        .onChange(of: store.vm.controls.contentSessionKey()) { _, _ in
            #if os(iOS)
            iOSPlaybackSession.shared.stop()
            #endif
        }
        .task {
            while !Task.isCancelled {
                store.vm.controls.updateSession()
                try? await Task.sleep(for: .seconds(15))
            }
        }
    }
}

struct AppleFamilySettingsGuard<Content: View>: View {
    @ObservedObject private var store = AppleFamilyStore.shared
    @ViewBuilder let content: () -> Content
    var body: some View {
        #if DEBUG && os(tvOS)
        if ProcessInfo.processInfo.arguments.contains(where: { $0.hasPrefix("--torve-tv-audit=") }),
           TVCatchupBackendIsolation.isConfigured(URLSessionConfiguration.default),
           AppleViewModels.shared.nativeFeatures().owner().contains("native-tvos-catchup-review") {
            // Visual template tests mount controls independently of the offline
            // fixture's family backend. Release and the owner's simulator keep
            // the normal guard; family gate states are audited separately.
            content()
        } else {
            guardedContent
        }
        #else
        guardedContent
        #endif
    }
    @ViewBuilder private var guardedContent: some View {
        if store.restrictedSettings { AppleFamilyControlsScreen() }
        else { content() }
    }
}

struct FamilyParentEntry: View {
    @ObservedObject var store: AppleFamilyStore
    @State private var pin = ""
    #if DEBUG
    @State private var recovery = ProcessInfo.processInfo.arguments.contains("--torve-review-recovery")
    #else
    @State private var recovery = false
    #endif
    @State private var code = ""
    @State private var ownerEmail = ""
    @State private var ownerPassword = ""
    @State private var replacement = ""
    @State private var confirmation = ""
    var body: some View {
        VStack(alignment: .leading, spacing: 14) {
            if store.vm.controls.needsAccountSignIn() {
                Text("Sign in to the Torve account that enabled Family controls.").foregroundStyle(.secondary)
                TextField("Account owner email", text: $ownerEmail).appleTVTextEntry("Account owner email", text: $ownerEmail).textInputAutocapitalization(.never).autocorrectionDisabled()
                SecureField("Account password", text: $ownerPassword).appleTVTextEntry("Account password", text: $ownerPassword, secure: true)
                Button("Sign in to Family account") { store.vm.signInOwner(email: ownerEmail, password: ownerPassword); ownerPassword = "" }
                    .disabled(ownerEmail.isEmpty || ownerPassword.isEmpty || store.state.busy)
            }
            FamilyPinField(title: "Parent PIN", value: $pin)
                .accessibilityIdentifier("family.parent.pin")
            Button("Unlock") { store.vm.authorize(pin: pin); pin = "" }
                .disabled(pin.count < 4 || store.state.busy).accessibilityIdentifier("family.parent.unlock")
            Button(recovery ? "Cancel recovery" : "Forgot parent PIN?") { recovery.toggle() }
            if recovery {
                Text("Send a reset code to the verified account owner's email. It expires in 10 minutes.").foregroundStyle(.secondary)
                Button("Send recovery code") { store.vm.requestEmailRecovery() }.disabled(store.state.busy)
                if let destination = store.state.recoveryDestination {
                    AppleUIText("Code sent to \(destination)").font(AppleTypography.footnote)
                    FamilyPinField(title: "6-digit recovery code", value: $code)
                    FamilyPinField(title: "New parent PIN", value: $replacement)
                    FamilyPinField(title: "Confirm new PIN", value: $confirmation)
                    Button("Reset parent PIN") {
                        store.vm.confirmEmailRecovery(code: code, pin: replacement, confirmation: confirmation)
                        code = ""; replacement = ""; confirmation = ""
                    }.disabled(code.count != 6 || replacement.count < 4 || replacement != confirmation || store.state.busy)
                }
            }
            if let error = store.state.error { AppleUIText(error).foregroundStyle(.red).fixedSize(horizontal: false, vertical: true) }
        }
        #if os(tvOS)
        .buttonStyle(AppleAccessButtonStyle(expanded: false))
        #endif
    }
}

private struct FamilyProfileChoices: View {
    @ObservedObject var store: AppleFamilyStore
    var body: some View {
        ForEach(store.state.profiles, id: \.id) { profile in
            let kids = store.state.access.configuration.kids[profile.id]
            Button { store.vm.selectProfile(id: profile.id) } label: {
                HStack {
                    Label(profile.name, systemImage: kids == nil ? "lock" : "face.smiling")
                    Spacer()
                    AppleUIText(kids == nil ? "Adult" : "Kids · up to \(kids!.maximumAge)").foregroundStyle(.secondary)
                }.padding(.vertical, 10)
            }.accessibilityIdentifier("family.profile.\(profile.id)")
        }
    }
}

struct AppleFamilyControlsScreen: View {
    var embedded = false
    @ObservedObject private var store = AppleFamilyStore.shared
    @Environment(\.dismiss) private var dismiss
    @State private var pin = ""
    @State private var confirmation = ""
    @State private var name = ""
    @State private var titleQuery = ""
    @State private var confirmDisable = false
    private var vm: FamilyControlsViewModel { store.vm }
    private var isolatedEditorPreview: Bool {
        #if DEBUG && os(tvOS)
        TVConnectedFixture.enabled && ProcessInfo.processInfo.arguments.contains("--torve-tv-audit=family-editor")
        #else
        false
        #endif
    }
    var body: some View {
        Group {
            #if os(tvOS)
            if embedded { form }
            else { TVSettingsDetailPage(title: "Profiles & Family", close: { dismiss() }) { form } }
            #else
            if embedded { form }
            else { ScrollView { form.padding(24).frame(maxWidth: 1000, alignment: .leading) } }
            #endif
        }
            #if os(iOS)
            .textFieldStyle(.roundedBorder)
            #endif
            #if os(tvOS)
            .buttonStyle(AppleAccessButtonStyle(expanded: false))
            #else
            .buttonStyle(.bordered)
            #endif
            .tint(AppleAccessTheme.accent)
            .modifier(FamilyControlsPageChrome(embedded: embedded))
            .task { vm.refresh(); if isolatedEditorPreview { vm.setKids(value: true) } }
            .appleConfirmationDialog("Turn off Family controls?", isPresented: $confirmDisable, titleVisibility: .visible) {
                Button("Turn off", role: .destructive) { vm.disable() }; Button("Cancel", role: .cancel) {}
            } message: { Text("Family restrictions will turn off across your signed-in devices. Other content settings still apply.") }
    }
    private var form: some View {
            VStack(alignment: .leading, spacing: 24) {
                #if os(iOS)
                if !embedded { Text("Family controls").font(AppleTypography.title2.bold()) }
                #endif
                Text("Choose what each profile can watch. Age ratings come from your configured metadata providers. Rules sync to your Torve account across devices. Adult unlocks stay on this device.")
                    .foregroundStyle(.secondary).fixedSize(horizontal: false, vertical: true)
                if isolatedEditorPreview {
                    editor("default")
                } else if store.state.copyingConnections {
                    FamilyCopyConnections(store: store)
                } else if !store.state.access.configuration.enabled {
                    Button("Copy connections between profiles") { vm.beginCopyConnections() }
                    Label("Off", systemImage: "lock.open").font(AppleTypography.headline)
                    Text("Set a parent PIN, then choose Kids or Adult for each profile.")
                    FamilyPinField(title: "Create parent PIN · 4–6 digits", value: $pin)
                    FamilyPinField(title: "Confirm parent PIN", value: $confirmation)
                    Button("Enable Family controls") { vm.enable(pin: pin, confirmation: confirmation); pin = ""; confirmation = "" }
                        .disabled(pin.count < 4 || pin != confirmation || store.state.busy)
                        .accessibilityIdentifier("family.enable")
                } else if store.restrictedSettings {
                    Label("Parent access", systemImage: "lock.shield").font(AppleTypography.headline)
                    FamilyParentEntry(store: store)
                    FamilyProfileChoices(store: store)
                } else if let id = store.state.editingProfileId {
                    editor(id)
                } else {
                    Label("On · adult profiles locked", systemImage: "lock.shield").font(AppleTypography.headline)
                    ForEach(store.state.profiles, id: \.id) { profile in
                        Button { vm.beginEdit(id: profile.id) } label: {
                            HStack {
                                VStack(alignment: .leading, spacing: 5) {
                                    Text(profile.name).font(AppleTypography.headline)
                                    if let rules = store.state.access.configuration.kids[profile.id] {
                                        AppleUIText("Kids · up to \(rules.maximumAge) · \(rules.allowedSources.count) sources allowed").font(AppleTypography.subheadline).foregroundStyle(.secondary)
                                    } else { Text("Adult · PIN protected").font(AppleTypography.subheadline).foregroundStyle(.secondary) }
                                }
                                Spacer(); Image(systemName: "chevron.right")
                            }.padding(.vertical, 10)
                        }
                    }
                    Button("Copy connections between profiles") { vm.beginCopyConnections() }
                    Divider()
                    TextField("New child profile name", text: $name).appleTVTextEntry("New child profile name", text: $name)
                    Button("Add kids profile") { vm.createProfile(name: name); name = "" }.disabled(name.trimmingCharacters(in: .whitespaces).isEmpty)
                    FamilyPinField(title: "New parent PIN", value: $pin)
                    FamilyPinField(title: "Confirm new PIN", value: $confirmation)
                    Button("Change parent PIN") { vm.changePin(pin: pin, confirmation: confirmation); pin = ""; confirmation = "" }.disabled(pin.count < 4 || pin != confirmation)
                    Button("Lock adult profiles now") { vm.lock() }
                    Button("Turn off Family controls", role: .destructive) { confirmDisable = true }
                }
                if let syncError = store.state.access.syncError { AppleUIText(syncError).font(AppleTypography.footnote).foregroundStyle(.secondary) }
                if store.state.access.syncedAt != nil { Label("Family settings synced", systemImage: "checkmark.icloud").font(AppleTypography.footnote).foregroundStyle(.secondary) }
                Button("Refresh profiles & rules") { vm.refresh() }.disabled(store.state.busy)
                if store.state.busy { ProgressView() }
                if let error = store.state.error { AppleUIText(error).foregroundStyle(.red).fixedSize(horizontal: false, vertical: true) }
                if let notice = store.state.notice { AppleUIText(notice).foregroundStyle(.secondary) }
            }
    }
    @ViewBuilder private func editor(_ id: String) -> some View {
        AppleUIText(store.state.profiles.first { $0.id == id }?.name ?? "Profile").font(AppleTypography.title2.bold())
        #if os(tvOS)
        TVValuePicker(title: "Profile type", identifier: "family.profileType", selection: Binding(get: { store.state.draftKids }, set: { vm.setKids(value: $0) }), options: [(true, "Kids"), (false, "Adult · PIN protected")])
        #else
        Picker("Profile type", selection: Binding(get: { store.state.draftKids }, set: { vm.setKids(value: $0) })) {
            Text("Kids").tag(true); Text("Adult · PIN protected").tag(false)
        }.pickerStyle(.segmented)
        #endif
        if store.state.draftKids {
            #if os(tvOS)
            TVValuePicker(title: "Rating country", identifier: "family.ratingCountry", selection: Binding(get: { store.state.draftRules.ratingCountry }, set: { vm.setCountry(country: $0) }), options: [("US", "United States"), ("DE", "Germany · FSK"), ("GB", "United Kingdom"), ("FR", "France"), ("AU", "Australia")])
            TVValuePicker(title: "Maximum age", identifier: "family.maximumAge", selection: Binding(get: { Int(store.state.draftRules.maximumAge) }, set: { vm.setMaximumAge(age: Int32($0)) }), options: [0, 6, 7, 8, 10, 12, 13, 14, 15, 16, 17].map { ($0, $0 == 0 ? "All ages" : "Up to age \($0)") })
            #else
            Picker("Rating country", selection: Binding(get: { store.state.draftRules.ratingCountry }, set: { vm.setCountry(country: $0) })) {
                Text("United States").tag("US"); Text("Germany · FSK").tag("DE"); Text("United Kingdom").tag("GB"); Text("France").tag("FR"); Text("Australia").tag("AU")
            }
            Picker("Maximum age", selection: Binding(get: { Int(store.state.draftRules.maximumAge) }, set: { vm.setMaximumAge(age: Int32($0)) })) {
                ForEach([0, 6, 7, 8, 10, 12, 13, 14, 15, 16, 17], id: \.self) { age in AppleUIText(age == 0 ? "All ages" : "Up to age \(age)").tag(age) }
            }
            #endif
            Text("Titles without a verified age rating stay hidden.").font(AppleTypography.footnote).foregroundStyle(.secondary)
            Text("Verified age ratings determine access. Adult content and blocked titles stay hidden.").font(AppleTypography.footnote).foregroundStyle(.secondary)
            Divider(); Text("Allowed libraries & sources").font(AppleTypography.headline)
            Text("Saving makes checked connections available to this profile. Other personal data stays separate. Approve live channel groups only if their entire schedule is suitable.").font(AppleTypography.footnote).foregroundStyle(.secondary)
            ForEach(store.state.sources, id: \.key) { source in
                Toggle("\(source.title) · \(source.group)", isOn: Binding(get: { store.state.draftRules.allowedSources.contains(source.key) }, set: { _ in vm.toggleSource(key: source.key) }))
            }
            Divider(); Text("Blocked titles").font(AppleTypography.headline)
            HStack { TextField("Find a movie or show", text: $titleQuery).appleTVTextEntry("Find a movie or show", text: $titleQuery); Button("Find") { vm.searchTitles(query: titleQuery) }.disabled(titleQuery.count < 2) }
            ForEach(store.state.titleResults, id: \.appleGridID) { item in
                Button { vm.toggleBlocked(item: item) } label: { Label(item.title, systemImage: store.state.draftRules.blockedTitles.contains("\(item.type.name):\(item.id)") ? "checkmark.circle.fill" : "circle") }
            }
            ForEach(store.state.draftRules.blockedTitles.sorted(), id: \.self) { key in
                Button("Unblock \(store.state.blockedTitleLabels[key] ?? "Blocked title")") { vm.removeBlocked(key: key) }.font(AppleTypography.subheadline)
            }
            Button("Preview as child") { vm.preview() }.accessibilityIdentifier("family.preview")
            if store.state.previewReady {
                AppleUIText("Catalogue preview · \(store.state.previewItems.count) titles allowed").font(AppleTypography.headline)
                if store.state.previewItems.isEmpty { Text("No preview titles match these rules. Check the selected sources and age limit.").foregroundStyle(.secondary) }
                ScrollView(.horizontal, showsIndicators: false) {
                    HStack(alignment: .top, spacing: 14) {
                        ForEach(store.state.previewItems, id: \.appleGridID) { item in
                            VStack(alignment: .leading, spacing: 6) {
                                AppleMediaArtwork(candidates: [item.posterUrl].compactMap { $0 }, mediaID: item.id,
                                    mediaType: item.type == .series ? "tv" : "movie", landscape: false, preferSuppliedArtwork: true)
                                    .frame(width: 100, height: 150).clipShape(RoundedRectangle(cornerRadius: 8))
                                Text(item.title).font(AppleTypography.caption).lineLimit(2)
                            }.frame(width: 100)
                        }
                    }
                }
            }
        }
        HStack { Button("Cancel") { vm.cancelEdit() }; Spacer(); Button("Save profile rules") { vm.saveEditor() }.disabled(store.state.busy).accessibilityIdentifier("family.save") }
    }
}

private struct FamilyControlsPageChrome: ViewModifier {
    let embedded: Bool
    @Environment(\.dismiss) private var dismiss
    @ViewBuilder func body(content: Content) -> some View {
        #if os(tvOS)
        content
        #else
        if embedded { content }
        else {
            content.applePageTitle("Profiles & Family")
                #if os(iOS)
                .navigationBarTitleDisplayMode(.inline)
                #endif
                .toolbar { ToolbarItem(placement: .cancellationAction) { Button("Done") { dismiss() } } }
        }
        #endif
    }
}

private struct FamilyPinField: View {
    let title: String
    @Binding var value: String
    var body: some View {
        SecureField(LocalizedStringKey(title), text: $value).appleTVTextEntry(title, text: $value, secure: true)
            .textContentType(.password)
            #if os(iOS)
            .textFieldStyle(.roundedBorder).keyboardType(.numberPad)
            #endif
            .onChange(of: value) { _, next in
                let digits = String(next.filter { $0.isNumber && $0.isASCII }.prefix(6))
                if digits != next { value = digits }
            }
    }
}

private struct FamilyCopyConnections: View {
    @ObservedObject var store: AppleFamilyStore
    private var vm: FamilyControlsViewModel { store.vm }
    var body: some View {
        VStack(alignment: .leading, spacing: 16) {
            Text("Copy connections").font(AppleTypography.title2.bold())
            Text("Choose which connections to share. Profile history, watchlist and favorites stay separate in Torve. Sharing a Trakt account also shares that account's Trakt activity.").font(AppleTypography.footnote).foregroundStyle(.secondary)
            #if os(tvOS)
            TVValuePicker(title: "From profile", identifier: "family.copyFrom", selection: Binding(get: { store.state.copySourceId ?? "" }, set: { vm.setCopySource(id: $0) }), options: store.state.profiles.map { ($0.id, $0.name) })
            TVValuePicker(title: "To profile", identifier: "family.copyTo", selection: Binding(get: { store.state.copyTargetId ?? "" }, set: { vm.setCopyTarget(id: $0) }), options: store.state.profiles.filter { $0.id != store.state.copySourceId }.map { ($0.id, $0.name) })
            #else
            HStack {
                Text("From profile").foregroundStyle(.secondary)
                Spacer()
                Picker("From profile", selection: Binding(get: { store.state.copySourceId ?? "" }, set: { vm.setCopySource(id: $0) })) {
                ForEach(store.state.profiles, id: \.id) { Text($0.name).tag($0.id) }
            }
            }.labelsHidden()
            HStack {
                Text("To profile").foregroundStyle(.secondary)
                Spacer()
                Picker("To profile", selection: Binding(get: { store.state.copyTargetId ?? "" }, set: { vm.setCopyTarget(id: $0) })) {
                ForEach(store.state.profiles.filter { $0.id != store.state.copySourceId }, id: \.id) { Text($0.name).tag($0.id) }
            }
            }.labelsHidden()
            #endif
            if store.state.copyServices.isEmpty { Text("No connections found for this profile.").foregroundStyle(.secondary) }
            ForEach(store.state.copyServices, id: \.self) { service in
                Toggle(vm.connectionName(key: service), isOn: Binding(get: { store.state.selectedCopyServices.contains(service) }, set: { _ in vm.toggleCopyService(key: service) }))
            }
            Toggle("Sync copied connections through my account", isOn: Binding(get: { store.state.copySync }, set: { vm.setCopySync(value: $0) }))
            Text("Selected credentials are encrypted on Torve's backend and restored on your other devices. Turn this off to copy only on this device.").font(AppleTypography.footnote).foregroundStyle(.secondary)
            Toggle("Replace existing destination connections", isOn: Binding(get: { store.state.copyReplace }, set: { vm.setCopyReplace(value: $0) }))
            HStack {
                Button("Cancel") { vm.cancelCopyConnections() }
                Spacer()
                Button("Copy selected connections") { vm.doCopyConnections() }
                    .disabled(store.state.selectedCopyServices.isEmpty || store.state.copySourceId == store.state.copyTargetId || store.state.copyTargetId == nil || store.state.busy)
            }
        }
    }
}
