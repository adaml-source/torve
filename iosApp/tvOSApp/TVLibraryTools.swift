import SwiftUI
import shared

/// A TV-sized hub keeps collections and services visible without a narrow settings list.
struct TVLibraryTools: View {
    @Environment(\.dismiss) private var dismiss
    @ObservedObject private var preferences = ApplePreferencesStore.shared
    private let columns = Array(repeating: GridItem(.flexible(), spacing: 24), count: 3)
    var body: some View {
        NavigationStack {
            ScrollView {
                VStack(alignment: .leading, spacing: 28) {
                    VStack(alignment: .leading, spacing: 10) {
                        Text("Library tools").font(AppleTypography.title)
                        Text("Your collections and connected services.").font(AppleTypography.body).foregroundStyle(AppleAccessTheme.muted)
                    }.padding(.bottom, 8)
                    LazyVGrid(columns: columns, spacing: 24) {
                        tool("favorites", "Favorites", "The titles you love", "heart") { AppleLibraryBrowserView(kind: "favorites") }
                        tool("viewing-history", "Viewing history", "Your most recently watched titles", "clock.arrow.circlepath") { AppleLibraryBrowserView(kind: "history") }
                        tool("storage", "Cloud storage", "WebDAV, Nextcloud and ownCloud", "externaldrive") { AppleStorageView() }
                        tool("cloud-files", "Provider downloads", "Browse downloads in your connected accounts", "cloud") { AppleLibraryBrowserView(kind: "cloud") }
                        tool("requests", "Requests", preferences.state.seerrConnected ? "Check requests and library availability" : "Connect your request service", "tray.and.arrow.down") { AppleLibraryBrowserView(kind: "requests") }
                        tool("trakt-lists", "Trakt lists", preferences.state.traktConnected ? "Your personal lists on Trakt" : "Connect Trakt to browse your lists", "list.bullet.rectangle") { TVTraktLists() }
                        tool("mdblist", "MDBList", "Search lists and add them to Home", "list.star") { AppleMdbListScreen() }
                        tool("saved-collections", "Saved collections", "Keep franchises together", "square.stack") { AppleSavedCollectionsScreen() }
                        tool("catalog-groups", "Catalog groups", "Organize your catalogue rows", "rectangle.3.group") { TVCatalogGroups() }
                        tool("watch-statistics", "Stats", "Your viewing activity", "chart.bar") { TVWatchStatistics() }
                        tool("mood-match", "Mood Match", "Pick a mood and we'll find the perfect watch.", "sparkles") { TVMoodMatcher() }
                    }
                    Text("More from your library").font(AppleTypography.body.weight(.semibold)).padding(.top, 8)
                    HStack(alignment: .top, spacing: 24) {
                        ForEach(TVLibraryService.configured(preferences.state)) { service in
                            tool("server-" + service.rawValue.lowercased(), service.rawValue, "Your media server", "externaldrive", compact: true) {
                                TVServerLibrary(service: service)
                            }
                        }
                        tool("household", "Profiles", "Manage your household", "person.2", compact: true) { TVSettingsPanel(initialSection: "Household") }
                        tool("receive-credentials", "Receive connections", "Set up from your phone", "iphone.and.arrow.forward", compact: true) { TVSettingsPanel(initialSection: "Receive credentials") }
                    }
                }.padding(TVLayout.pageInset)
            }.onExitCommand { dismiss() }
                .modifier(TVLibraryNavigationChrome(title: ""))
                .toolbar { Button("Done") { dismiss() }.accessibilityIdentifier("library.tools.done") }
        }.applePersonalBackground()
    }
    private func tool<Destination: View>(_ id: String, _ title: String, _ subtitle: String, _ icon: String,
                                         compact: Bool = false, @ViewBuilder destination: @escaping () -> Destination) -> some View {
        NavigationLink { destination() } label: {
            VStack(alignment: .leading, spacing: compact ? 14 : 18) {
                HStack {
                    Image(systemName: icon).font(.system(size: compact ? 28 : 32, weight: .medium)).foregroundStyle(AppleAccessTheme.action)
                    Spacer()
                    Image(systemName: "chevron.right").font(.system(size: 18, weight: .semibold)).foregroundStyle(AppleAccessTheme.muted)
                }
                VStack(alignment: .leading, spacing: 8) {
                    Text(LocalizedStringKey(title)).font(AppleTypography.title3).lineLimit(1)
                    Text(LocalizedStringKey(subtitle)).font(AppleTypography.caption).foregroundStyle(AppleAccessTheme.muted).lineLimit(2)
                }
            }.padding(28).frame(maxWidth: .infinity, minHeight: compact ? 160 : 184, alignment: .topLeading)
        }.buttonStyle(TVLibraryTileStyle()).accessibilityIdentifier("library.collection." + id)
    }
}

/// Focus uses an inset border, preserving text size and the grid's geometry.
struct TVLibraryTileStyle: ButtonStyle {
    @Environment(\.isFocused) private var focused
    func makeBody(configuration: Configuration) -> some View {
        configuration.label.foregroundStyle(AppleAccessTheme.text)
            .modifier(AppleGlassSurface(radius: 24, active: focused, interactive: false))
            .contentShape(RoundedRectangle(cornerRadius: 24)).opacity(configuration.isPressed ? 0.8 : 1).focusEffectDisabled()
    }
}
struct TVHouseholdSettings: View {
    var showsTitle = true
    private let vm = AppleViewModels.shared.resolve(name: "ProfileViewModel") as! ProfileViewModel
    @State private var state: ProfileUiState?
    @State private var collector: Closeable?
    @State private var name = ""
    @State private var pin = ""
    @State private var changePin = false
    @State private var rating = ""
    var body: some View {
        TVSettingsGroup("Profiles") {
            if let error = state?.error ?? state?.pinError { AppleUIText(error).foregroundStyle(.red) }
            if let id = state?.pinPromptProfileId {
                Text("Enter this profile’s PIN").font(AppleTypography.headline)
                TVSettingsField("PIN", text: $pin, secure: true)
                Button("Continue") { vm.verifyPinAndSwitch(profileId: id, pin: pin); pin = "" }
                Button("Cancel") { vm.dismissPinPrompt(); pin = "" }
            } else if let profile = state?.editingProfile {
                TVSettingsField("Name", text: $name)
                TVValuePicker(title: "Maximum content rating", identifier: "household.rating", selection: $rating, options: [("", "Unrestricted"), ("G", "G"), ("PG", "PG"), ("PG_13", "PG-13"), ("R", "R"), ("NC_17", "NC-17")])
                Toggle("Change or remove PIN", isOn: $changePin)
                if changePin { TVSettingsField("New PIN · blank removes the PIN", text: $pin, secure: true) }
                Button("Save profile") { AppleViewModels.shared.nativeFeatures().saveProfile(vm: vm, id: profile.id, name: name, rating: rating, pin: pin, changePin: changePin) }.disabled(state?.isSavingProfile == true)
                Button("Delete profile", role: .destructive) { vm.deleteProfile(id: profile.id) }.disabled(state?.profiles.count == 1)
                Button("Cancel") { vm.dismissEditDialog(); pin = "" }
            } else {
                ForEach(state?.profiles ?? [], id: \.id) { profile in
                    HStack(spacing: 24) {
                        Button { vm.switchProfile(id: profile.id) } label: { Label(profile.name, systemImage: profile.isActive ? "person.crop.circle.fill" : "person.crop.circle") }
                        if profile.pin != nil { Image(systemName: "lock") }
                        Spacer(); Button("Edit") { vm.requestProfileManagement(id: profile.id) }.buttonStyle(TVSettingsButtonStyle(expanded: false))
                    }.padding(12).modifier(AppleGlassSurface(radius: 20, interactive: false))
                }
                TVSettingsField("New profile name", text: $name)
                Button("Create profile") { vm.createProfile(name: name, avatarIndex: 0); name = "" }.disabled(name.trimmingCharacters(in: .whitespaces).isEmpty || state?.isSavingProfile == true)
            }
        }.applePageTitle(showsTitle ? "Household profiles" : "")
            .onAppear { collector = FlowCollectorHelper.shared.collect(flow: vm.state) { value in Task { @MainActor in state = value as? ProfileUiState } } }
            .onChange(of: state?.editingProfile?.id) { _, _ in if let profile = state?.editingProfile { name = profile.name; rating = profile.maxContentRating?.name ?? ""; changePin = false; pin = "" } }
            .onDisappear { collector?.close(); collector = nil; vm.dismissPinPrompt(); vm.dismissEditDialog() }
    }
}
struct TVCredentialReceiver: View {
    var showsTitle = true
    private let vm = AppleViewModels.shared.resolve(name: "SecretsTransferReceiverViewModel") as! SecretsTransferReceiverViewModel
    @State private var state: ReceiverState?
    @State private var collector: Closeable?
    @State private var envelope = ""
    @State private var message: String?
    @State private var startFailed = false
    var body: some View {
        VStack(alignment: .leading, spacing: 24) {
            if showsTitle { Text("Receive credentials").font(AppleTypography.title2) }
            Text("Scan this one-time code with Torve on your phone. Credentials are encrypted for this Apple TV.").foregroundStyle(.secondary)
            if let active = state as? ReceiverStateActive {
                TVSettingsGroup("Scan with your phone") {
                    HStack(spacing: 40) {
                        TVQRCode(value: active.sessionString).frame(width: 260, height: 260)
                        VStack(alignment: .leading, spacing: 16) {
                            Label("Ready to receive", systemImage: "iphone.and.arrow.forward").font(AppleTypography.title3.weight(.medium))
                            Text("Open Torve on your phone and scan this code to transfer your saved connections.")
                                .font(AppleTypography.body).foregroundStyle(AppleAccessTheme.muted)
                        }
                    }
                }
                TVSettingsGroup("Manual import") {
                TVSettingsField("Sealed transfer code", text: $envelope, secure: true)
                Button("Import sealed code") { vm.updateEnvelopeText(text: envelope); Task { let result = try? await vm.acceptEnvelopeJson(); message = result is TransferImportResultSuccess ? "Credentials imported." : "Could not import this code. Ask the sender for a fresh code."; envelope = "" } }.disabled(envelope.isEmpty || active.importing)
                }
            } else if state is ReceiverStateImported { Label("Credentials imported", systemImage: "checkmark.circle"); Button("Receive more") { Task { await begin(restart: true) } } }
            else if state is ReceiverStateExpired { Text("The code expired."); Button("Generate new code") { Task { await begin(restart: true) } } }
            else if startFailed { Button("Try again") { Task { await begin() } } }
            else { ProgressView("Preparing secure receive session") }
            if let message { AppleUIText(message).foregroundStyle(.secondary) }
        }.frame(maxWidth: .infinity, alignment: .leading).onAppear { collector = FlowCollectorHelper.shared.collect(flow: vm.state) { value in Task { @MainActor in state = value as? ReceiverState } } }
            .task { await begin() }.onDisappear { collector?.close(); collector = nil; vm.cancel() }
    }
    @MainActor private func begin(restart: Bool = false) async {
        startFailed = false; message = nil
        do { if restart { try await vm.restart() } else { try await vm.start() } }
        catch { if !Task.isCancelled { startFailed = true; message = "Could not prepare a secure transfer. Try again." } }
    }
}
struct TVTraktLists: View {
    private let vm = AppleViewModels.shared.resolve(name: "TraktListsViewModel") as! TraktListsViewModel
    @State private var state: TraktListsState?
    @State private var collector: Closeable?
    @State private var name = ""
    @State private var editing: TraktPersonalList?
    @State private var playbackDetail: MediaItem?
    @State private var pendingDelete: TraktPersonalList?
    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 24) {
                if let error = state?.error {
                    AppleUIText(error).foregroundStyle(.red)
                    Button("Try again") { vm.load(forTitle: nil) }.disabled(state?.loading == true || state?.busy == true)
                }
                if state == nil || state?.loading == true || state?.busy == true { ProgressView("Loading lists…") }
                if state?.connected == false {
                    TVServiceCard(title: "Your Trakt lists", message: "Connect Trakt to browse and manage your personal lists.", icon: "list.bullet.rectangle") {
                        NavigationLink("Connect Trakt") { TVSettingsPanel(initialSection: "Trakt") }
                    }
                } else if let selected = state?.selected {
                    Button("All lists") { vm.closeList() }
                    Text(selected.name).font(AppleTypography.title.bold())
                    if state?.loading == false && state?.busy == false && state?.error == nil && (state?.items.isEmpty ?? true) {
                        Text("No titles in this list yet.").foregroundStyle(AppleAccessTheme.muted)
                    }
                    ForEach(state?.items ?? [], id: \.id) { item in Button(item.title) { playbackDetail = item } }
                } else {
                    if state?.connected == true && state?.loading == false && state?.busy == false && state?.error == nil && (state?.lists.isEmpty ?? true) {
                        Text("Create a list to keep your titles together.").foregroundStyle(AppleAccessTheme.muted)
                    }
                    ForEach(state?.lists ?? [], id: \.name) { list in
                        HStack(spacing: TVLayout.contentGap) { Button(list.name) { vm.browse(list: list) }; Spacer(); Button("Rename") { editing = list; name = list.name }; Button("Delete", role: .destructive) { pendingDelete = list } }.disabled(state?.busy == true)
                    }
                    TextField(editing == nil ? "New list name" : "List name", text: $name).appleTVTextEntry(editing == nil ? "New list name" : "List name", text: $name)
                    Button(editing == nil ? "Create list" : "Save name") { if let editing { vm.rename(list: editing, name: name, onSaved: {}); self.editing = nil } else { vm.create(name: name, onSaved: {}) }; name = "" }.disabled(name.trimmingCharacters(in: .whitespaces).isEmpty || state?.connected != true || state?.busy == true)
                    if editing != nil { Button("Cancel rename") { editing = nil; name = "" } }
                }
            }.padding(32)
        }.modifier(TVLibraryNavigationChrome(title: "Trakt lists")).onAppear { vm.load(forTitle: nil); collector = FlowCollectorHelper.shared.collect(flow: vm.state) { value in Task { @MainActor in state = value as? TraktListsState } } }.onDisappear { collector?.close(); collector = nil }
            .sheet(isPresented: Binding(get: { playbackDetail != nil }, set: { if !$0 { playbackDetail = nil } })) { if let item = playbackDetail { TVStandaloneDetail(item: item) } }
            .appleConfirmationDialog("Delete this Trakt list?", isPresented: Binding(get: { pendingDelete != nil }, set: { if !$0 { pendingDelete = nil } }), titleVisibility: .visible) {
                if let list = pendingDelete { Button("Delete list", role: .destructive) { pendingDelete = nil; vm.delete(list: list, onSaved: {}) } }
                Button("Cancel", role: .cancel) { pendingDelete = nil }
            }
    }
}
struct TVCatalogGroups: View {
    @ObservedObject private var preview = TVFocusPreviewStore.shared
    private let repo = AppleViewModels.shared.resolve(name: "CatalogGroupRepository") as! CatalogGroupRepository
    private let home = AppleViewModels.shared.resolve(name: "HomeViewModel") as! HomeViewModel
    @State private var groups: [CatalogGroup] = []
    @State private var shelves: [CatalogShelf] = []
    @State private var collectors: [Closeable] = []
    @State private var selected: CatalogGroup?
    @State private var sourceIDs = Set<String>()
    @State private var name = ""
    @State private var message: String?
    var body: some View {
        ScrollView { VStack(alignment: .leading, spacing: 24) {
            if let message { AppleUIText(message).foregroundStyle(.red) }
            ForEach(groups, id: \.id) { group in
                HStack(spacing: 24) { Button(group.name) { selected = group }; Spacer(); Button("Delete", role: .destructive) { Task { do { try await repo.delete(id: group.id) } catch { message = "Could not delete the group." } } } }
            }
            if let selected {
                Text(selected.name).font(AppleTypography.title2.bold())
                ForEach(shelves.filter { selected.catalogIds.contains("catalog:\($0.id)") }, id: \.id) { shelf in
                    Text(shelf.title).font(AppleTypography.headline)
                    if preview.enabled("page:library") { TVLibraryFocusPreview(items: shelf.items) }
                    else { ScrollView(.horizontal) { HStack(spacing: 32) { ForEach(shelf.items, id: \.id) { item in TVMediaLink(item: item) } }.padding(24) } }
                }
            }
            TextField("New group name", text: $name).appleTVTextEntry("New group name", text: $name)
            ForEach(shelves, id: \.id) { shelf in Toggle(shelf.title, isOn: Binding(get: { sourceIDs.contains("catalog:\(shelf.id)") }, set: { value in if value { sourceIDs.insert("catalog:\(shelf.id)") } else { sourceIDs.remove("catalog:\(shelf.id)") } })) }
            Button("Create group") { Task { do { try await repo.save(group: CatalogGroup(id: UUID().uuidString, name: name, catalogIds: Array(sourceIDs), pinned: true, presentation: .posters)); name = ""; sourceIDs = [] } catch { message = "Could not save the group." } } }.disabled(name.isEmpty || sourceIDs.isEmpty)
        }.padding(32) }.modifier(TVLibraryNavigationChrome(title: "Catalog groups")).onAppear {
            collectors = [FlowCollectorHelper.shared.collect(flow: repo.groups) { value in Task { @MainActor in groups = value as? [CatalogGroup] ?? [] } }, FlowCollectorHelper.shared.collect(flow: home.state) { value in Task { @MainActor in if let state = value as? HomeUiState { shelves = state.shelves } } }]
        }.onDisappear { collectors.forEach { $0.close() }; collectors = [] }
    }
}
struct TVJellyfinLibrary: View {
    var body: some View { TVServerLibrary(service: .jellyfin) }
}
private struct TVMediaLink: View {
    let item: MediaItem
    @State private var detail = false
    var body: some View { AppleMediaCard(title: item.title, artwork: item.posterUrl, releaseYear: item.year?.intValue, width: 220,
        mediaID: item.tmdbId.map { String($0.int32Value) } ?? item.id, mediaType: item.type == .series ? "tv" : "movie") { detail = true }.sheet(isPresented: $detail) { TVStandaloneDetail(item: item) } }
}
private struct TVLibraryFocusPreview: View {
    let items: [MediaItem]
    @State private var selected: MediaItem?
    var body: some View {
        TVFocusPreviewRows(rows: items.map { TVRow.preview(item: $0) }, availability: { row in items.first { $0.appleGridID == row.id } }) { row in selected = items.first { $0.appleGridID == row.id } }
            .sheet(isPresented: Binding(get: { selected != nil }, set: { if !$0 { selected = nil } })) {
                if let selected { TVStandaloneDetail(item: selected) }
            }
    }
}
private struct TVStandaloneDetail: View {
    let item: MediaItem
    @State private var show = false
    var body: some View { TelevisionRoot(initialItem: item) }
}

/// The iPhone history/progress artwork treatment, sized for couch viewing and remote focus.
struct TVViewingLibraryCard: View {
    let title: String
    let mediaID: String
    let mediaType: String
    let poster: String?
    let backdrop: String?
    let season: Int
    let episode: Int
    var progress: Double? = nil
    var watchedAt: Int64? = nil
    var status = ""
    let open: () -> Void

    var body: some View {
        Button(action: open) {
            HStack(spacing: 24) {
                AppleMediaArtwork(candidates: [poster].compactMap { $0 }, mediaID: mediaID, mediaType: mediaType,
                    landscape: false, preferSuppliedArtwork: true)
                    .frame(width: 100, height: 150).clipped().clipShape(RoundedRectangle(cornerRadius: 10)).accessibilityHidden(true)
                VStack(alignment: .leading, spacing: 14) {
                    Text(title).font(AppleTypography.title3).lineLimit(2)
                    if season > 0 && episode > 0 { Text(String(format: "S%02dE%02d", season, episode)).font(AppleTypography.body.weight(.semibold)).foregroundStyle(AppleAccessTheme.accent) }
                    if let progress { ProgressView(value: min(1, max(0, progress))).tint(AppleAccessTheme.accent).accessibilityLabel("Playback position") }
                    if let watchedAt {
                        let date = Date(timeIntervalSince1970: Double(watchedAt) / 1000)
                        AppleUIText("Last watched \(date.formatted(.relative(presentation: .named)))").font(AppleTypography.body).foregroundStyle(.white.opacity(0.85))
                    } else if !status.isEmpty { AppleUIText(status).font(AppleTypography.body).foregroundStyle(.white.opacity(0.85)) }
                }.frame(maxWidth: .infinity, alignment: .leading)
                Image(systemName: "chevron.right").font(.system(size: 20, weight: .semibold)).foregroundStyle(.white.opacity(0.8))
            }.padding(24).frame(maxWidth: .infinity, minHeight: 198, alignment: .leading).foregroundStyle(.white)
                .background {
                    GeometryReader { geometry in
                        AppleMediaArtwork(candidates: [backdrop, poster].compactMap { $0 }, mediaID: mediaID, mediaType: mediaType,
                            landscape: true, preferSuppliedArtwork: true)
                            .frame(width: geometry.size.width, height: geometry.size.height).clipped()
                            .overlay { LinearGradient(colors: [.black.opacity(0.8), .black.opacity(0.6), .black.opacity(0.45)], startPoint: .leading, endPoint: .trailing) }
                    }.accessibilityHidden(true)
                }
                .clipShape(RoundedRectangle(cornerRadius: 22))
                .overlay { RoundedRectangle(cornerRadius: 22).strokeBorder(.white.opacity(0.08), lineWidth: 1) }
                .contentShape(RoundedRectangle(cornerRadius: 22))
        }.buttonStyle(TVRowContentButtonStyle()).accessibilityElement(children: .combine)
    }
}
