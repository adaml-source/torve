import SwiftUI
import shared
import CoreImage.CIFilterBuiltins

/// Shared TV form components keep every service page aligned and focus-safe.
struct TVSettingsGroup<Content: View>: View {
    let title: String
    private let content: Content
    init(_ title: String, @ViewBuilder content: () -> Content) { self.title = title; self.content = content() }
    var body: some View {
        VStack(alignment: .leading, spacing: 20) {
            Text(LocalizedStringKey(title)).font(AppleTypography.title3)
            content
        }.frame(maxWidth: .infinity, alignment: .leading).padding(.vertical, 8)
    }
}

struct TVSettingsField: View {
    let title: String
    @Binding var text: String
    var secure = false
    init(_ title: String, text: Binding<String>, secure: Bool = false) { self.title = title; _text = text; self.secure = secure }
    var body: some View {
        VStack(alignment: .leading, spacing: 10) {
            Text(LocalizedStringKey(title)).font(AppleTypography.caption).foregroundStyle(AppleAccessTheme.muted)
            TVTextEntryControl(title: title, text: $text, secure: secure)
        }
    }
}

struct TVSettingsButtonStyle: ButtonStyle {
    var selected = false
    var expanded = true
    var horizontalPadding: CGFloat = 20
    var verticalPadding: CGFloat = 14
    @Environment(\.isFocused) private var focused
    @Environment(\.isEnabled) private var enabled
    func makeBody(configuration: Configuration) -> some View {
        configuration.label.font(TVLayout.controlFont)
            .foregroundStyle(focused ? AppleAccessTheme.accent : enabled ? AppleAccessTheme.text : AppleAccessTheme.muted)
            .padding(.horizontal, horizontalPadding).padding(.vertical, verticalPadding)
            .frame(maxWidth: expanded ? .infinity : nil, minHeight: TVLayout.controlHeight, alignment: .leading)
            .background(focused ? AppleAccessTheme.accent.opacity(0.13) : selected ? AppleAccessTheme.text.opacity(0.07) : .clear,in:RoundedRectangle(cornerRadius:12))
            .overlay(RoundedRectangle(cornerRadius:12).strokeBorder(focused ? AppleAccessTheme.accent : .clear,lineWidth:3))
            .overlay(alignment:.bottom) { if !focused && expanded { Divider().padding(.horizontal,16) } }
            .opacity(configuration.isPressed ? 0.8 : 1).focusEffectDisabled()
    }
}

/// A single glass row can contain independently focusable details and actions.
/// Only the selected target receives an inset outline; no nested buttons or scaling.
struct TVRowContentButtonStyle: ButtonStyle {
    @Environment(\.isFocused) private var focused
    func makeBody(configuration: Configuration) -> some View {
        configuration.label.foregroundStyle(AppleAccessTheme.text)
            .background(focused ? AppleAccessTheme.accent.opacity(0.10) : .clear, in: RoundedRectangle(cornerRadius: 14))
            .overlay(RoundedRectangle(cornerRadius: 14).strokeBorder(focused ? AppleAccessTheme.accent : .clear, lineWidth: 2))
            .contentShape(RoundedRectangle(cornerRadius: 14))
            .opacity(configuration.isPressed ? 0.78 : 1).focusEffectDisabled()
    }
}

/// Consistent service setup and empty-state composition for the TV reading distance.
struct TVServiceCard<Actions: View>: View {
    let title: String
    let message: String
    let icon: String
    @ViewBuilder let actions: () -> Actions
    var body: some View {
        VStack(alignment: .leading, spacing: 20) {
            Image(systemName: icon).font(.system(size: 34)).foregroundStyle(AppleAccessTheme.accent)
            Text(LocalizedStringKey(title)).font(AppleTypography.title2)
            AppleUIText(message).font(AppleTypography.body).foregroundStyle(AppleAccessTheme.muted)
                .fixedSize(horizontal: false, vertical: true)
            actions().buttonStyle(TVSettingsButtonStyle(expanded: false))
        }.padding(32).frame(maxWidth: 900, alignment: .leading)
            .modifier(AppleGlassSurface(radius: 24, interactive: false))
    }
}

struct TVLibraryNavigationChrome: ViewModifier {
    let title: String
    @Environment(\.colorScheme) private var colorScheme
    func body(content: Content) -> some View {
        content.navigationTitle("")
            .toolbar {
                if !title.isEmpty { ToolbarItem(placement: .principal) {
                    Text(LocalizedStringKey(title)).font(AppleTypography.title).foregroundStyle(AppleAccessTheme.text)
                } }
            }
            .toolbarBackground(AppleAccessTheme.background, for: .navigationBar)
            .toolbarBackground(.visible, for: .navigationBar)
            .toolbarColorScheme(colorScheme, for: .navigationBar)
            .background(AppleAccessTheme.background)
    }
}

struct TVSettingsToggleStyle: ToggleStyle {
    func makeBody(configuration: Configuration) -> some View {
        Button { configuration.isOn.toggle() } label: {
            HStack(spacing: 24) {
                configuration.label
                Spacer(minLength: 24)
                AppleUIText(configuration.isOn ? "On" : "Off").font(AppleTypography.caption).foregroundStyle(AppleAccessTheme.muted)
                Capsule().fill(configuration.isOn ? AppleAccessTheme.accent : AppleAccessTheme.border)
                    .frame(width: 64, height: 36)
                    .overlay(alignment: configuration.isOn ? .trailing : .leading) {
                        Circle().fill(configuration.isOn ? Color.black : AppleAccessTheme.text)
                            .frame(width: 28, height: 28).padding(4)
                    }.animation(.easeOut(duration: 0.15), value: configuration.isOn)
                    .accessibilityHidden(true)
            }
        }.buttonStyle(TVSettingsButtonStyle()).accessibilityValue(configuration.isOn ? "On" : "Off")
    }
}

struct TVSettingsPanel: View {
    let initialSection: String
    var requestedSection: Binding<String>? = nil
    var initialProvider: String = "REAL_DEBRID"
    var addPlaylist: (() -> Void)? = nil
    var embedded = false
    var contentFocused: (() -> Void)? = nil
    var close: (() -> Void)? = nil
    @ObservedObject private var preferences = ApplePreferencesStore.shared
    @StateObject private var channels = TVChannelSettingsStore()
    @ObservedObject private var health = TVProviderHealthStore.shared
    @State private var showRows = false
    @Environment(\.dismiss) private var dismiss
    @State private var selection = ""
    @State private var opened = false
    @State private var previousSections: [String] = []
    @State private var server = ""
    @State private var key = ""
    @State private var personalTmdbKey = ""
    @State private var personalTmdbConfigured = false
    @State private var personalTmdbBusy = false
    @State private var personalTmdbError: String?
    @State private var debrid = "REAL_DEBRID"
    @State private var installURL = ""
    @State private var showPlaylistSetup = false
    @FocusState private var navigationFocus: String?
    @ObservedObject private var accountStore = StoreKitManager.shared
    @State private var showAccount = false
    @State private var confirmSignOut = false
    var warningPreview = false
    @State private var section = "Account"
    @State private var lastRows: [String:String] = [:]
    @State private var serviceID = ""
    @State private var returnService = ""
    @AppStorage("tv.live.previews") private var livePreviews = true
    @AppStorage("tv.live.muted") private var liveMuted = false
    @Namespace private var formFocus
    @Environment(\.resetFocus) private var resetFocus
    private let sectionGroups: [(String,String,[String])] = [
        ("Account","person",["Account","Profiles","Profiles & Family","Household","Backup & Sync","Receive credentials"]),
        ("Sources","externaldrive",["Media servers","Content sources","Connections","OpenSubtitles","Sports Replays","Advanced sources"]),
        ("Live TV","play.tv",["Channels","Programme guide","Channel groups","Channel previews"]),
        ("Playback","play.circle",["Playback","Source filters","Audio & subtitles","Next episode & skips"]),
        ("Home & display","rectangle.3.group",["Appearance","Home layout","Previews & trailers","Poster appearance","Ratings"]),
        ("Library & sync","books.vertical",["Watch history & progress","Saved collections","MDBList","Backup & Sync","Hide watched titles","Streaming Services","Watch statistics"]),
        ("Help & app","questionmark.circle",["Connection tests","App features","AI","Diagnostics","Support","About Torve"])
    ]
    private let branches = ["Media servers":["Plex","Jellyfin","Emby"], "Advanced sources":["Usenet","NzbDAV","Seerr","Library downloads & *Arr"], "Watch history & progress":["Trakt","SIMKL"]]
    private var sections: [String] { sectionGroups.flatMap { $0.2 } + branches.values.flatMap { $0 } }
    private var vm: SettingsViewModel { preferences.vm }
    private var state: SettingsUiState { preferences.state }
    private var attention: Bool { warningPreview && health.firstIssue != nil }
    private var group: String { attention ? "Help & app" : section }
    private var rows: [String] { branches[selection] ?? sectionGroups.first { $0.0 == group }?.2 ?? [] }
    private var listing: Bool { selection.isEmpty || branches[selection] != nil }
    private var title: String {
        if attention { return health.issues.count == 1 ? "One connection needs attention" : "Connections need attention" }
        if selection == "Service" { return currentService?.label ?? "Connection details" }
        return selection.isEmpty ? section : label(selection)
    }
    private func label(_ name: String) -> String {
        ["Account":"Sign in & devices","Connections":"Playback services","Content sources":"Extensions",
         "Library downloads & *Arr":"Requests & automation","Channels":"Playlists","AI":"AI Search",
         "Appearance":"Theme & language","Playback":"Video & quality","Ratings":"Ratings & badges",
         "Source filters":"Choose a source","Backup & Sync":"Cloud backup","Streaming Services":"Streaming services"][name] ?? name
    }
    private func value(_ name: String) -> String {
        switch name {
        case "Account": return accountStore.accountID == nil ? "Guest" : "Signed in"
        case "Media servers": return state.serverLibraryConfigured ? "Configured" : "Set up"
        case "Playback": return state.maxQuality.label
        case "Source filters": return state.autoPlayEnabled ? state.autoSourceMode.label : "Manual"
        case "Previews & trailers": return TVFocusPreviewStore.shared.trailers ? "On" : "Off"
        case "Channel previews": return !livePreviews ? "Off" : liveMuted ? "Muted" : "Sound on"
        case "Connection tests": return health.firstIssue?.label ?? "View status"
        case "Watch history & progress": return "Trakt, SIMKL"
        case "Connections": return state.debridConnected ? "Connected" : "Set up"
        case "Jellyfin": return !state.optionalAppFeatures.jellyfin ? "Off" : state.jellyfinConfigured ? "Configured" : "Set up"
        case "Plex": return state.plexConnected || !state.plexServers.isEmpty ? "Configured" : "Set up"
        case "Emby": return state.embyServers.isEmpty ? "Set up" : "Configured"
        case "Trakt": return state.traktConnected ? "Connected" : "Not connected"
        case "SIMKL": return state.simklConnected ? "Connected" : "Not connected"
        case "Next episode & skips": return state.nextEpisodeMode.label
        case "Advanced sources": return "Usenet, NzbDAV & requests"
        case "About Torve": return Bundle.main.object(forInfoDictionaryKey:"CFBundleShortVersionString") as? String ?? ""
        default: return ""
        }
    }
    private let appearanceLanguages: [(AppLanguage, String)] = [
        (.english, "English"), (.german, "Deutsch"), (.spanish, "Español"),
        (.french, "Français"), (.italian, "Italiano"), (.portuguese, "Português"), (.turkish, "Türkçe")
    ]
    private var currentService: ProviderHealthEntry? { health.entries.first { $0.providerKey == serviceID } }
    private func sectionFor(_ page:String) -> String {
        let parent = branches.first(where: { $0.value.contains(page) })?.key ?? page
        return sectionGroups.first { $0.2.contains(parent) }?.0 ?? "Help & app"
    }
    private func open(_ name: String) {
        if name == "Hide watched titles" { vm.setHideWatched(enabled: !state.hideWatched); return }
        if selection == name { return }
        if listing { lastRows[selection.isEmpty ? section : selection] = name }
        previousSections.append(selection)
        selection = name
    }
    private func jump(_ name: String) {
        navigationFocus = nil
        previousSections.removeAll()
        selection = canonicalSection(name)
        section = sectionFor(selection)
        if let parent = branches.first(where: { $0.value.contains(selection) })?.key {
            previousSections.append(parent)
            lastRows[parent] = selection
            lastRows[section] = parent
        } else { lastRows[section] = selection }
    }
    private func back() {
        if let previous = previousSections.popLast() { selection = previous; return }
        if !selection.isEmpty && embedded { selection = ""; return }
        if !embedded { dismiss(); return }
        if navigationFocus?.hasPrefix("row.") == true { navigationFocus = "group." + section }
        else { close?() }
    }
    private var categoryList: some View {
        VStack(alignment: .leading, spacing: 6) {
            HStack {
                Text("Settings").font(.system(size: 37, weight: .semibold))
                Spacer()
                if !embedded { Button("Done") { dismiss() }.buttonStyle(TVSettingsButtonStyle(expanded:false)).accessibilityIdentifier("settings.done") }
            }.frame(height: 74).padding(.bottom,12)
            ForEach(sectionGroups, id:\.0) { item in
                let active = group == item.0
                Button {
                    if !listing || !selection.isEmpty { selection = ""; previousSections.removeAll() }
                    section = item.0
                    DispatchQueue.main.async { navigationFocus = "row." + (lastRows[item.0] ?? item.2[0]) }
                } label: {
                    HStack(spacing: 17) {
                        RoundedRectangle(cornerRadius: 3).fill(active ? AppleAccessTheme.accent : .clear).frame(width:5,height:46)
                        Image(systemName:item.1).font(.system(size:27)).frame(width:34)
                        Text(LocalizedStringKey(item.0)).font(.system(size:27,weight:.medium)).lineLimit(1).minimumScaleFactor(0.7)
                        Spacer(minLength: 4)
                    }.frame(height:78).foregroundStyle(active ? AppleAccessTheme.accent : AppleAccessTheme.text)
                        .background(active ? AppleAccessTheme.accent.opacity(0.12) : .clear,in:RoundedRectangle(cornerRadius:12))
                        .overlay(RoundedRectangle(cornerRadius:12).strokeBorder(navigationFocus == "group." + item.0 ? AppleAccessTheme.accent : .clear,lineWidth:3))
                }.buttonStyle(TVHeaderButtonStyle()).focusEffectDisabled().focused($navigationFocus,equals:"group." + item.0)
                    // A direct route can only land in its own category. Restore the
                    // other choices once the remote actually navigates the rail.
                    .disabled(!selection.isEmpty && !active && navigationFocus?.hasPrefix("group.") != true)
                    .accessibilityIdentifier("settings.group." + item.0)
                    .onMoveCommand { direction in
                        if direction == .right {
                            if !selection.isEmpty { resetFocus(in: formFocus) }
                            else { navigationFocus = "row." + (lastRows[item.0] ?? item.2[0]) }
                        }
                        if direction == .up && item.0 == "Account" && embedded { close?() }
                    }
            }
            Spacer(minLength:0)
        }.frame(width:344).focusSection()
    }
    private func entry(_ id:String, _ name:String, _ detail:String, alert:Bool = false, action:@escaping ()->Void) -> some View {
        Button(action:action) {
            HStack(spacing:18) {
                Text(LocalizedStringKey(name)).lineLimit(2).minimumScaleFactor(0.75)
                Spacer(minLength:12)
                if name == "Hide watched titles" {
                    Image(systemName:state.hideWatched ? "checkmark.circle.fill":"circle").foregroundStyle(AppleAccessTheme.accent)
                } else {
                    if !detail.isEmpty { Text(LocalizedStringKey(detail)).font(.system(size:24))
                        .foregroundStyle(alert ? Color(red:1,green:0.43,blue:0.42) : AppleAccessTheme.muted).lineLimit(1).minimumScaleFactor(0.7) }
                    Image(systemName:"chevron.right").font(.system(size:20)).foregroundStyle(AppleAccessTheme.muted)
                }
            }
        }.buttonStyle(TVSettingsButtonStyle(selected:attention && id == "Connection tests"))
            .focused($navigationFocus,equals:"row."+id).accessibilityIdentifier("settings.section."+id)
            .onMoveCommand { dir in if dir == .left { navigationFocus = "group." + section } }
    }
    private var trail: String {
        let path = attention ? ["Settings","Help & app","Connection tests"] : ["Settings"] + (selection.isEmpty ? [] : [section]) + previousSections.filter { !$0.isEmpty }.map(label)
        return path.map { appleLocalizedString($0, language:state.appLanguage.code) }.joined(separator:"  /  ")
    }
    private var detailPanel: some View {
        VStack(alignment:.leading,spacing:10) {
            HStack {
                Text(verbatim:trail).lineLimit(1).truncationMode(.middle)
                Spacer()
                if !health.issues.isEmpty { Text(health.issues.count == 1 ? "1 issue" : "\(health.issues.count) issues").foregroundStyle(Color.red) }
                else { Label("This Apple TV",systemImage:"appletv") }
            }.font(.system(size:22)).foregroundStyle(AppleAccessTheme.muted)
            Text(LocalizedStringKey(title)).font(.system(size:45,weight:.semibold)).lineLimit(1).minimumScaleFactor(0.65)
                .accessibilityIdentifier("settings.page.title")
            Divider().padding(.vertical,7)
            ScrollViewReader { proxy in
                ScrollView {
                    VStack(alignment:.leading,spacing:listing ? 0 : 14) {
                        if listing {
                            ForEach(rows,id:\.self) { name in
                                entry(name,label(name),value(name),alert:name=="Connection tests" && health.firstIssue != nil) { open(name) }
                            }
                        } else { settingsContent }
                    }.frame(maxWidth:.infinity,alignment:.leading).padding(5)
                        .buttonStyle(TVSettingsButtonStyle()).toggleStyle(TVSettingsToggleStyle())
                }.id(selection + "|" + group).focusSection().focusScope(formFocus)
                .task(id:selection) {
                    if warningPreview { return }
                    await Task.yield()
                    guard !Task.isCancelled else { return }
                    if listing {
                        if navigationFocus?.hasPrefix("group.") != true || !selection.isEmpty {
                            let key = selection.isEmpty ? section : selection
                            navigationFocus = "row." + (lastRows[key] ?? rows.first ?? "")
                        }
                    } else if selection == "Connection tests" || selection == "Not set up" {
                        let groupRows = selection == "Connection tests" ? health.visible : health.unused
                        let first = groupRows.first { $0.providerKey == returnService } ?? groupRows.first
                        navigationFocus = "row." + (first?.providerKey ?? "Media servers")
                        if health.entries.contains(where:{ $0.status == .unknown }) && !health.running { health.coordinator.runAll() }
                    } else { resetFocus(in: formFocus) }
                    #if DEBUG
                    if ProcessInfo.processInfo.arguments.contains("--german-proof-settings-audio") {
                        try? await Task.sleep(for:.seconds(1)); proxy.scrollTo("playback.audio",anchor:.top)
                    }
                    #endif
                }
            }
        }.frame(maxWidth:.infinity,maxHeight:.infinity,alignment:.topLeading)
    }
    private var hint: String {
        if attention { return "Press Down to browse all settings." }
        switch selection {
        case "Connection tests": return "Select a service to retry or edit its connection."
        case "App features": return "Turning a feature off keeps its saved connections."
        case "Playback": return "Automatic 4K requires both a 4K limit and permission."
        case "AI": return "Title search and spelling suggestions work without an AI key."
        case "Channel previews": return "Preview sound is on unless you choose to mute it."
        case "Backup & Sync": return "Backups are separate from watch history and playback progress."
        default: return ""
        }
    }
    var body: some View {
        AppleFamilySettingsGuard {
            NavigationStack {
                VStack(spacing:16) {
                    HStack(alignment:.top,spacing:34) { categoryList; Divider(); detailPanel }
                    Divider()
                    HStack(spacing:36) {
                        Label(LocalizedStringKey(attention ? "Open tests" : "Select"),systemImage:"circle.circle")
                        Label("Return",systemImage:"chevron.backward.square")
                        Spacer()
                        Text(LocalizedStringKey(hint)).lineLimit(2)
                    }.font(.system(size:21)).foregroundStyle(AppleAccessTheme.muted).frame(minHeight:46)
                }.padding(.horizontal,embedded ? 12 : TVLayout.pageInset).padding(.vertical,embedded ? 6 : TVLayout.pageInset)
                    .frame(maxWidth:.infinity,maxHeight:.infinity,alignment:.topLeading)
                    .background(AppleAccessTheme.background).navigationTitle("")
                    .allowsHitTesting(!warningPreview)
                    .onAppear {
                        if !opened {
                            opened = true; debrid = initialProvider
                            if !embedded || !initialSection.isEmpty { jump(requestedSection?.wrappedValue ?? initialSection) }
                            if selection.isEmpty && !warningPreview { navigationFocus = "group." + section }
                            #if DEBUG && targetEnvironment(simulator)
                            if let request=ProcessInfo.processInfo.arguments.first(where:{$0.hasPrefix("--review-search-settings=")}) {
                                let target=String(request.dropFirst("--review-search-settings=".count))
                                if let match=sectionGroups.first(where:{$0.0==target}) { section=match.0;selection="";navigationFocus="group."+section }
                            }
                            #endif
                            server = savedServer(for:selection)
                        }
                        vm.refreshSettings()
                    }
                    .onChange(of:requestedSection?.wrappedValue) { _, value in if let value { jump(value) } }
                    .onChange(of:state.jellyfinServerUrl) { _, value in if selection == "Jellyfin" && server.isEmpty { server = value } }
                    .onChange(of:state.seerrServerUrl) { _, value in if selection == "Seerr" && server.isEmpty { server = value } }
                    .onChange(of:selection) { _, page in key = ""; server = savedServer(for:page) }
                    .onChange(of:navigationFocus) { previous, value in
                        guard !warningPreview, let value else { return }
                        if value.hasPrefix("group.") {
                            guard selection.isEmpty || previous?.hasPrefix("group.") == true else { return }
                            let name = String(value.dropFirst(6))
                            if name != section || selection.isEmpty {
                                section = name; selection = ""; previousSections.removeAll()
                            }
                        }
                        contentFocused?()
                    }
                    .onExitCommand { back() }
                    .appleSubscriptionPresentation(isPresented:$showAccount)
                    .confirmationDialog("Sign out of Torve?",isPresented:$confirmSignOut,titleVisibility:.visible) {
                        Button("Sign out",role:.destructive) { Task { await accountStore.signOut() } }
                        Button("Cancel",role:.cancel) {}
                    } message: { Text("Signing out does not cancel your App Store subscription.") }
                    .fullScreenCover(isPresented:$showPlaylistSetup) {
                        TVPlaylistSetup { showPlaylistSetup = false; channels.vm.loadPlaylists(recoverEmptyCatalog:true) }
                    }
            }
        }
    }

    @ViewBuilder private var connectionList: some View {
        let unused = selection == "Not set up"
        let list = unused ? health.unused : health.visible
        if list.isEmpty && !unused {
            Text(health.running ? "Checking…" : "Connect a service to test it here.").foregroundStyle(AppleAccessTheme.muted)
        }
        ForEach(list,id:\.providerKey) { item in
            entry(item.providerKey,item.label,health.detail(item),alert:health.warning(item)) {
                serviceID = item.providerKey
                returnService = serviceID
                if item.category == .debrid {
                    debrid = String(item.providerKey.dropFirst("debrid:".count)).uppercased()
                }
                open(unused ? health.destination(item) : "Service")
            }
        }
        if !unused {
            if !list.isEmpty {
                Button(health.running ? "Checking…" : "Test configured connections") { health.coordinator.runAll() }
                    .disabled(health.running).accessibilityIdentifier("connections.test-all")
            }
            entry("Media servers","Media servers","Plex, Jellyfin, Emby") { open("Media servers") }
            if !health.unused.isEmpty { entry("unused","Not set up","Show services") { open("Not set up") } }
        }
    }
    @ViewBuilder private var serviceActions: some View {
        if let item = currentService {
            Button {
                health.coordinator.runCheck(providerKey:item.providerKey)
            } label: {
                HStack { Text("Retry connection"); Spacer(); Text(LocalizedStringKey(health.detail(item))).foregroundStyle(AppleAccessTheme.muted) }
            }.disabled(health.checking.contains(item.providerKey)).accessibilityIdentifier("connection.test." + item.providerKey)
            let destination = health.destination(item)
            entry("edit","Edit connection",label(destination)) { open(destination) }
            if health.warning(item), let message = item.message {
                AppleUIText(message).foregroundStyle(AppleAccessTheme.muted).font(AppleTypography.caption)
            }
        }
        Button("Open connection tests") { back() }
    }
    @ViewBuilder private var newControls: some View {
        switch selection {
        case "Connection tests","Not set up": connectionList
        case "Saved collections": NavigationLink("Saved collections") { AppleSavedCollectionsScreen() }
        case "Watch statistics": NavigationLink("Watch statistics") { TVWatchStatistics() }
        case "Service": serviceActions
        case "Channel previews":
            Toggle("Channel previews",isOn:$livePreviews)
            if livePreviews { Toggle("Mute previews",isOn:$liveMuted) }
        case "Previews & trailers": TVFocusPreviewSettings()
        case "Home layout": Button("Arrange Home rows") { showRows = true }.fullScreenCover(isPresented:$showRows) { TVHomeRowsEditor() }
        case "Poster appearance": TVAppearanceCustomization()
        case "Next episode & skips": TVEpisodeRules()
        case "Audio & subtitles": TVPlaybackSettings(audioOnly:true)
        case "App features":
            Toggle("Jellyfin library",isOn:Binding(get:{state.optionalAppFeatures.jellyfin},set:{vm.setOptionalAppFeature(feature:.jellyfin,enabled:$0)}))
            Toggle("Live channels",isOn:Binding(get:{state.optionalAppFeatures.channels},set:{vm.setOptionalAppFeature(feature:.channels,enabled:$0)}))
            Toggle("Library automation",isOn:Binding(get:{state.optionalAppFeatures.arrStack},set:{vm.setOptionalAppFeature(feature:.arrStack,enabled:$0)}))
        case "Support","About Torve":
            if selection == "About Torve" {
                let info = Bundle.main.infoDictionary
                let version = info?["CFBundleShortVersionString"] as? String ?? ""
                let build = info?["CFBundleVersion"] as? String ?? ""
                Text(verbatim:"Torve  \(version) (\(build))").foregroundStyle(AppleAccessTheme.muted)
            }
            entry("tests","Connection tests",value("Connection tests")) { open("Connection tests") }
            entry("diagnostics","Diagnostics","") { open("Diagnostics") }
            HStack(spacing:32) {
                TVQRCode(value:"mailto:support@torve.app").frame(width:210,height:210)
                Text(verbatim:"support@torve.app")
            }
        default: EmptyView()
        }
    }

    private func canonicalSection(_ section: String) -> String {
        let value = ["Panda & Usenet", "Usenet & NZB indexers"].contains(section) ? "Usenet" : section
        return sections.contains(value) || branches.keys.contains(value) ? value : "Connections"
    }
    private func savedServer(for section: String) -> String {
        switch section { case "Jellyfin": state.jellyfinServerUrl; case "Seerr": state.seerrServerUrl; default: "" }
    }
    @ViewBuilder private var settingsContent: some View {
        if ["Connections", "Jellyfin", "Plex", "Emby", "Seerr", "Library downloads & *Arr", "OpenSubtitles", "Channels", "Channel groups", "Programme guide", "NzbDAV", "Content sources", "Usenet", "Receive credentials"].contains(selection) {
            ApplePremiumFeature(.sourceSetup) { configuredSettingsContent }
        } else { configuredSettingsContent }
    }
    @ViewBuilder private var configuredSettingsContent: some View {
        switch selection {
        case "Account":
            TVSettingsGroup("Torve account") {
                AppleUIText(accountStore.accountEmail ?? "Torve account").foregroundStyle(AppleAccessTheme.muted)
                Button("Account & subscription") { showAccount = true }.accessibilityIdentifier("settings.account.subscription")
                if accountStore.accountID != nil {
                    Button("Sign out") { confirmSignOut = true }
                        .disabled(accountStore.isPurchasing).accessibilityIdentifier("settings.account.signout")
                }
            }
            TVSettingsGroup("Leaving Torve") {
                Text("On Apple TV, press and hold Back on your remote to return to the Home Screen.")
                    .foregroundStyle(AppleAccessTheme.muted).fixedSize(horizontal: false, vertical: true)
            }
        case "Sports Replays": AppleWebReplaySettings()
        case "Streaming Services": TVStreamingServicesSettings()
        case "Profiles": TVProfilesScreen(embedded: true) { previousSections.append(selection); selection = "Profiles & Family" }
        case "Profiles & Family": AppleFamilyControlsScreen(embedded: true)
        case "Backup & Sync":
            AppleCloudBackupPanel()
        case "Connections":
            Text("Choose a streaming service, then enter its API key. Saving verifies the key before storing the connection.").foregroundStyle(AppleAccessTheme.muted)
            TVSettingsGroup("Add a streaming service") {
            TVChoicePicker(title: "Provider", identifier: "settings.streamProvider", selection: $debrid,
                options: [TVChoiceOption(id: "REAL_DEBRID", label: "Real-Debrid"), TVChoiceOption(id: "ALL_DEBRID", label: "AllDebrid")], settingsRow: true)
            TVSettingsField("API key", text: $key, secure: true)
            Button("Save") { AppleViewModels.shared.nativeFeatures().connectStreamProvider(name: debrid, key: key) }.disabled(key.isEmpty || state.debridLoading)
            if let error = state.debridError { AppleUIText(error).foregroundStyle(.red) }
            if state.debridLoading { ProgressView("Saving…") }
            else if state.debridConnected && state.debridProvider.name == debrid { Label("Connection saved", systemImage: "checkmark.circle").foregroundStyle(AppleAccessTheme.muted) }
            }
            Button("Manage your extensions and playback services") { open("Content sources") }
            Button("Connection tests") { open("Connection tests") }
        case "Trakt":
            tracking(trakt: true)
        case "SIMKL":
            tracking(trakt: false)
        case "Jellyfin":
            TVSettingsGroup("Jellyfin playback servers") {
                AppleJellyfinServerSettings().id(state.personalDataUserId)
            }
            TVSettingsGroup("Jellyfin browsing and account connection") {
            TVSettingsField("Server URL", text: $server); TVSettingsField("New API key", text: $key, secure: true)
            Button("Save") { vm.setJellyfinServerUrl(url: server); vm.updateJellyfinApiKeyInput(key: key); vm.saveAndTestJellyfinConnection(storageMode: .account) }.disabled(server.isEmpty || key.isEmpty)
            if let status = state.jellyfinStatusMessage { AppleUIText(status).foregroundStyle(.secondary) }
            ForEach(state.jellyfinProfiles, id: \.id) { profile in Button(profile.name) { vm.selectJellyfinProfile(userId: profile.id) } }
            if state.jellyfinConnected { NavigationLink("Browse library") { TVJellyfinLibrary() } }
            }
        case "Plex":
            TVSettingsGroup("Plex servers") { ApplePlexServerSettings().id(state.personalDataUserId) }
        case "MDBList":
            NavigationLink("Manage MDBList lists") { AppleMdbListScreen() }
            Text("Search your lists and choose which appear on Home.").foregroundStyle(.secondary)
        case "Emby":
            TVSettingsGroup("Emby servers") { AppleEmbyConnectionFields().id(state.personalDataUserId) }
        case "Seerr":
            TVSeerrRequestSites().id(state.personalDataUserId)
            Text("Your Seerr server manages requests through Sonarr and Radarr. Availability checks run only when this connection is configured.").foregroundStyle(.secondary)
            TVSettingsGroup("Request server") {
            TVSettingsField("Server URL", text: $server); TVSettingsField("New API key", text: $key, secure: true)
            Button("Save") { vm.setSeerrServerUrl(url: server); vm.updateSeerrApiKeyInput(apiKey: key); vm.saveAndTestSeerrConnection(storageMode: .account) }.disabled(server.isEmpty || key.isEmpty || state.seerrLoading)
            if let status = state.seerrStatusMessage { AppleUIText(status).foregroundStyle(.secondary) }
            if state.seerrConnected { Button("Disconnect Seerr") { vm.disconnectSeerr() } }
            }
        case "OpenSubtitles":
            TVSettingsGroup("Subtitle service") {
                AppleOpenSubtitlesSettings(state: state, model: vm).id(state.personalDataUserId)
            }
        case "AI":
            TVSettingsGroup("Search assistant") {
            TVChoicePicker(title: "Provider", identifier: "settings.aiProvider", selection: Binding(get: { state.aiProvider.name }, set: { AppleViewModels.shared.nativeFeatures().setAiProvider(name: $0) }),
                options: ["CLAUDE", "CHATGPT", "GEMINI", "PERPLEXITY", "DEEPSEEK"].map { TVChoiceOption(id: $0, label: $0.capitalized) }, settingsRow: true)
            TVSettingsField("New API key", text: $key, secure: true)
            Button("Save API key") { vm.setActiveAiApiKey(key: key); key = "" }.disabled(key.isEmpty)
            }
            TVSettingsGroup("TMDB for AI Search") {
                AppleUIText(personalTmdbConfigured ? "Personal TMDB key configured" : "Add your personal TMDB v3 key.")
                    .foregroundStyle(.secondary)
                TVSettingsField("TMDB API key (v3)", text: $personalTmdbKey, secure: true)
                Button("Save TMDB key") { changePersonalTmdbKey(remove: false) }
                    .disabled(personalTmdbBusy || personalTmdbKey.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty)
                if personalTmdbConfigured {
                    Button("Remove TMDB key", role: .destructive) { changePersonalTmdbKey(remove: true) }
                        .disabled(personalTmdbBusy)
                }
                if let personalTmdbError { AppleUIText(personalTmdbError).foregroundStyle(.red) }
            }
            .task(id: state.personalDataUserId) {
                personalTmdbKey = ""
                personalTmdbError = nil
                personalTmdbConfigured = (try? await AppleViewModels.shared.nativeFeatures().hasPersonalTmdbKey()) == true
            }
        case "Programme guide":
            TVSettingsGroup("EPG sources") {
                AppleEpgSourcesSettings(model: channels.vm, state: channels.state)
            }
            .task { channels.vm.loadSavedEpgSources() }
        case "Channels":
            TVSettingsGroup("Playlists") {
                Button("Add playlist") {
                    if let addPlaylist { addPlaylist() } else { showPlaylistSetup = true }
                }.accessibilityIdentifier("settings.channels.add")
                ForEach(channels.state.playlists, id: \.id) { playlist in
                    TVPlaylistSettings(store: channels, playlist: playlist)
                }
                if channels.state.selectedPlaylistId != nil {
                    Button("Refresh playlist & guide") { channels.vm.refreshPlaylist() }
                        .disabled(channels.state.isLoadingChannels)
                }
            }
            Button("Programme guide") { open("Programme guide") }
            Button("Channel groups") { open("Channel groups") }
        case "Channel groups":
            TVCountryCategories(store: channels)
            if !channels.state.hiddenChannels.isEmpty { Button("Show hidden channels") { channels.state.hiddenChannels.forEach { channels.vm.toggleHiddenChannel(channelId: $0) } } }
            if let error = channels.state.error { AppleUIText(error).foregroundStyle(.red) }
        case "Content sources":
            TVAddonSettings { previousSections.append(selection); selection = "Usenet" }
        case "Usenet":
            TVUsenetSettings().id(state.personalDataUserId)
        case "Source filters":
            TVSourceFiltersSettings().id(state.personalDataUserId)
        case "Library downloads & *Arr":
            TVAutomationSettings().id(state.personalDataUserId)
        case "Ratings":
            TVRatingSettings()
        case "Diagnostics":
            Button("Connection tests") { open("Connection tests") }
            TVDiagnosticsSettings()
        case "NzbDAV":
            TVNzbdavSettings()
        case "Playback":
            TVPlaybackSettings()
        case "Appearance":
            TVSettingsGroup("Display & language") {
            TVValuePicker(title: "Theme", identifier: "appearance.theme", selection: Binding(get: { state.themeMode }, set: { vm.setThemeMode(mode: $0) }), options: [(ThemeMode.system, "System"), (.dark, "Dark"), (.light, "Light")])
            TVChoicePicker(title: "Language", identifier: "settings.language",
                selection: Binding(get: { state.appLanguage.code }, set: { code in
                    if let language = appearanceLanguages.first(where: { $0.0.code == code })?.0 { vm.setAppLanguage(language: language) }
                }), options: appearanceLanguages.map { TVChoiceOption(id: $0.0.code, label: languageFlag($0.0.code) + " " + $0.1) }, requestInitialFocus: false, settingsRow: true)
            }
        case "Household":
            TVHouseholdSettings(showsTitle: false)
        case "Receive credentials":
            TVCredentialReceiver(showsTitle: false)
        default: newControls
        }
    }
    private func changePersonalTmdbKey(remove: Bool) {
        personalTmdbBusy = true
        personalTmdbError = nil
        let value = personalTmdbKey
        Task {
            defer { personalTmdbBusy = false }
            do {
                let features = AppleViewModels.shared.nativeFeatures()
                if remove { try await features.removePersonalTmdbKey() }
                else { try await features.savePersonalTmdbKey(value: value) }
                personalTmdbConfigured = !remove
                personalTmdbKey = ""
            } catch {
                personalTmdbError = remove ? "Could not remove the TMDB key." : "Enter a valid 32-character TMDB v3 key."
            }
        }
    }

    private func languageFlag(_ code: String) -> String {
        ["en": "🇬🇧", "de": "🇩🇪", "es": "🇪🇸", "fr": "🇫🇷", "it": "🇮🇹", "pt": "🇵🇹", "tr": "🇹🇷"][code] ?? "🌐"
    }
    @ViewBuilder private func tracking(trakt: Bool) -> some View {
        TVSettingsGroup("Account connection") {
        if trakt {
            if let code = state.traktDeviceCode { TVQRCode(value: code.verificationUrl).frame(width: 240, height: 240); Text(code.verificationUrl); Text(code.userCode).font(AppleTypography.title.monospaced()) }
            Button(state.traktConnected ? "Reauthorize Trakt" : "Authorize Trakt") { vm.startTraktDeviceAuth() }
            if state.traktConnected { Button("Sync Trakt only") { vm.syncTraktNow() }.disabled(state.traktSyncing); Button("Disconnect Trakt") { vm.disconnectTrakt() } }
            if state.traktSyncing { ProgressView("Syncing Trakt") }
            if let error = state.traktError { AppleUIText(error).foregroundStyle(.red) }
        } else {
            if let code = state.simklDeviceCode { TVQRCode(value: code.verificationUrl).frame(width: 240, height: 240); Text(code.verificationUrl); Text(code.userCode).font(AppleTypography.title.monospaced()) }
            Button(state.simklConnected ? "Reauthorize SIMKL" : "Authorize SIMKL") { vm.startSimklDeviceAuth() }
            if state.simklConnected { Button("Disconnect SIMKL") { vm.disconnectSimkl() } }
            if let error = state.simklError { AppleUIText(error).foregroundStyle(.red) }
        }
        }
    }
}

private struct TVPlaybackSettings: View {
    var audioOnly = false
    @ObservedObject private var preferences = ApplePreferencesStore.shared
    @State private var editingSize = false
    private var state: SettingsUiState { preferences.state }
    private var vm: SettingsViewModel { preferences.vm }
    var body: some View {
        if !audioOnly {
        TVSettingsGroup("Watch Now") {
            NavigationLink { WatchNowSettings() } label: {
                Label("Watch Now priority", systemImage: "list.number")
            }.accessibilityIdentifier("playback.priority")
        }
        TVSettingsGroup("Display matching") {
            Toggle("Match video frame rate", isOn: Binding(
                get: { preferences.frameRateMatchingEnabled(owner: AppleViewModels.shared.nativeFeatures().owner()) },
                set: { preferences.setFrameRateMatchingEnabled($0, owner: AppleViewModels.shared.nativeFeatures().owner()) }))
                .toggleStyle(TVSettingsToggleStyle())
                .accessibilityIdentifier("playback.matchFrameRate")
            Text("Also enable Settings → Video and Audio → Match Content → Match Frame Rate on Apple TV. Your TV chooses a supported refresh rate; the screen may briefly go black while it changes. If compatibility playback cannot read a video's colour metadata, use the Apple player for matching.")
                .font(AppleTypography.caption).foregroundStyle(AppleAccessTheme.muted)
                .fixedSize(horizontal: false, vertical: true)
        }
        TVSettingsGroup("Automatic playback") {
            Toggle("Choose a source automatically", isOn: Binding(get: { state.autoPlayEnabled }, set: { vm.setAutoPlayEnabled(enabled: $0) }))
            Toggle("Exclude season packs", isOn: Binding(get: { state.excludeSeasonPacks }, set: { vm.setExcludeSeasonPacks(enabled: $0) })).accessibilityIdentifier("settings.excludeSeasonPacks")

            Toggle("Cached streams only", isOn: Binding(get: { state.cachedOnly }, set: { vm.setCachedOnly(enabled: $0) }))
            Toggle("Deduplicate Results", isOn: Binding(get: { state.dedupeResults }, set: { vm.setDedupeResultsEnabled(enabled: $0) }))
                .accessibilityIdentifier("playback.deduplicate")
        }
        TVSettingsGroup("Source limits") {
            Toggle("Allow automatic 4K",isOn:Binding(get:{state.allow4kAuto},set:{vm.setAllow4kAuto(enabled:$0)}))
            TVChoicePicker(title: "Maximum quality", identifier: "playback.maximumQuality",
                selection: Binding(get: { state.maxQuality.name }, set: { AppleViewModels.shared.nativeFeatures().quality(maximum: true, name: $0) }),
                options: [TVChoiceOption(id: "REMUX_4K", label: "4K Remux"), TVChoiceOption(id: "UHD_4K", label: "4K"),
                          TVChoiceOption(id: "FHD_1080P", label: "1080p"), TVChoiceOption(id: "HD_720P", label: "720p"),
                          TVChoiceOption(id: "SD_480P", label: "480p"), TVChoiceOption(id: "UNKNOWN", label: "Unknown")], settingsRow: true)
            TVChoicePicker(title: "Min Quality", identifier: "playback.minimumQuality",
                selection: Binding(get: { state.minQuality.name }, set: { AppleViewModels.shared.nativeFeatures().quality(maximum: false, name: $0) }),
                options: [TVChoiceOption(id: "UNKNOWN", label: "No preference"), TVChoiceOption(id: "SD_480P", label: "480p"),
                          TVChoiceOption(id: "HD_720P", label: "720p"), TVChoiceOption(id: "FHD_1080P", label: "1080p"),
                          TVChoiceOption(id: "UHD_4K", label: "4K"), TVChoiceOption(id: "REMUX_4K", label: "4K Remux")], settingsRow: true)
            Button { editingSize = true } label: {
                HStack(spacing: 24) {
                    Text("Maximum file size")
                    Spacer()
                    Text(TVFileSizeLimit.label(megabytes: state.maxFileSizeMb?.int32Value))
                        .font(AppleTypography.body).foregroundStyle(AppleAccessTheme.muted)
                    Image(systemName: "chevron.right").font(.system(size: 18)).foregroundStyle(AppleAccessTheme.muted)
                }
            }.accessibilityIdentifier("playback.maximumFileSize")
            Text("Filters sources by the total size of one video file. A 10 GB limit hides files larger than 10 GB; it does not set your internet speed or buffer size.")
                .font(AppleTypography.caption).foregroundStyle(AppleAccessTheme.muted).fixedSize(horizontal: false, vertical: true)
        }
        TVSettingsGroup("Codec Preference") {
            TVChoicePicker(title: "Codec", identifier: "playback.codec",
                selection: Binding(get: { state.codecPreference.name }, set: { value in
                    vm.setCodecPreference(pref: value == "HEVC_PREFERRED" ? .hevcPreferred : value == "H264_ONLY" ? .h264Only : .any)
                }), options: [TVChoiceOption(id: "ANY", label: "Any"), TVChoiceOption(id: "HEVC_PREFERRED", label: "HEVC Preferred"),
                              TVChoiceOption(id: "H264_ONLY", label: "H.264 Only")], settingsRow: true)
        }
        TVSettingsGroup("HDR Mode") {
            TVChoicePicker(title: "HDR", identifier: "playback.hdr",
                selection: Binding(get: { state.hdrMode.name }, set: { value in
                    vm.setHdrMode(mode: value == "PREFER_HDR" ? .preferHdr : value == "SDR_ONLY" ? .sdrOnly : .auto_)
                }), options: [TVChoiceOption(id: "AUTO", label: "Automatic"), TVChoiceOption(id: "PREFER_HDR", label: "Prefer HDR"),
                              TVChoiceOption(id: "SDR_ONLY", label: "SDR Only")], settingsRow: true)
        }
        }
        if audioOnly {
        TVSettingsGroup("Audio language") {
            TVPlaybackLanguageSettings(settingsRows: true)
            Toggle("Scan source audio", isOn: Binding(
                get: { preferences.sourceAudioScanningEnabled(owner: AppleViewModels.shared.nativeFeatures().owner()) },
                set: { preferences.setSourceAudioScanningEnabled($0, owner: AppleViewModels.shared.nativeFeatures().owner()) }))
                .accessibilityIdentifier("playback.scanSourceAudio")
            Text("Checks audio tracks in small batches of cached or ready sources. Turn scanning off to use provider language hints without background checks.")
                .font(AppleTypography.caption).foregroundStyle(AppleAccessTheme.muted)
        }.id("playback.audio")
        TVSettingsGroup("Subtitle language") {
            Toggle("Keep subtitles above controls",isOn:Binding(get:{state.keepSubtitlesAboveControls},set:{vm.setKeepSubtitlesAboveControls(enabled:$0)}))
            TVChoicePicker(title: "Preferred subtitles", identifier: "playback.subtitleLanguage",
                selection: Binding(get: { state.preferredSubtitleLanguage.uppercased() }, set: { vm.setPreferredSubtitleLanguage(language: $0.lowercased()) }),
                options: [TVChoiceOption(id: "", label: "No preference")] + SourceLanguages.shared.allOptions().map { TVChoiceOption(id: $0.code, label: $0.label) }, settingsRow: true)
        }
        }
        Color.clear.frame(height:1).fullScreenCover(isPresented: $editingSize) {
            TVFileSizeLimitEditor(megabytes: state.maxFileSizeMb?.int32Value) { value in
                vm.setMaxFileSizeMb(sizeMb: value.map { KotlinInt(int: $0) })
            }
        }
    }
}

enum TVFileSizeLimit {
    static func megabytes(from text: String) -> Int32? {
        let value = text.trimmingCharacters(in: .whitespacesAndNewlines).replacingOccurrences(of: ",", with: ".")
        guard let gb = Double(value), gb.isFinite, gb > 0 else { return nil }
        let mb = (gb * 1024).rounded()
        guard mb >= 1, mb <= Double(Int32.max) else { return nil }
        return Int32(mb)
    }
    static func gigabytes(megabytes: Int32?) -> String {
        guard let megabytes, megabytes > 0 else { return "" }
        return String(format: "%.10f", Double(megabytes) / 1024).replacingOccurrences(of: "0+$", with: "", options: .regularExpression).replacingOccurrences(of: "\\.$", with: "", options: .regularExpression)
    }
    static func label(megabytes: Int32?) -> String {
        if let megabytes, megabytes <= 0 { return "Invalid limit" }
        let value = gigabytes(megabytes: megabytes)
        return value.isEmpty ? "No limit" : value + " GB"
    }
}

private struct TVFileSizeLimitEditor: View {
    let onSave: (Int32?) -> Void
    @State private var text: String
    @Environment(\.dismiss) private var dismiss
    init(megabytes: Int32?, onSave: @escaping (Int32?) -> Void) {
        self.onSave = onSave; _text = State(initialValue: TVFileSizeLimit.gigabytes(megabytes: megabytes))
    }
    private var valid: Bool { text.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty || TVFileSizeLimit.megabytes(from: text) != nil }
    var body: some View {
        VStack(alignment: .leading, spacing: 28) {
            HStack { Text("Maximum file size").font(AppleTypography.title2); Spacer(); Button("Cancel") { dismiss() }.buttonStyle(TVSettingsButtonStyle(expanded: false)) }
            Text("This is the complete video file, not the amount buffered at once. Choose No limit to keep all reported file sizes available.")
                .font(AppleTypography.body).foregroundStyle(AppleAccessTheme.muted)
            LazyVGrid(columns: [GridItem(.flexible()), GridItem(.flexible())], spacing: 16) {
                Button("No limit") { onSave(nil); dismiss() }
                ForEach([5, 10, 20, 50, 100], id: \.self) { gb in Button("\(gb) GB") { onSave(Int32(gb * 1024)); dismiss() } }
            }
            Text("Custom limit in GB").font(AppleTypography.body.weight(.semibold))
            TextField("For example, 10", text: $text).appleTVTextEntry("For example, 10", text: $text)
                .accessibilityIdentifier("playback.fileSize.custom")
            if !valid { Text("Enter a positive file size, or leave blank for no limit.").font(AppleTypography.caption).foregroundStyle(.red) }
            Button("Save limit") { onSave(TVFileSizeLimit.megabytes(from: text)); dismiss() }.disabled(!valid)
                .accessibilityIdentifier("playback.fileSize.save")
        }.padding(48).frame(width: 1100).frame(maxWidth: .infinity, maxHeight: .infinity)
            .background(AppleAccessTheme.background).buttonStyle(TVSettingsButtonStyle())
            .onExitCommand { dismiss() }
    }
}

@MainActor final class TVChannelSettingsStore: ObservableObject {
    let vm = AppleViewModels.shared.resolve(name: "ChannelsViewModel") as! ChannelsViewModel
    @Published var state: ChannelsUiState
    private var collector: Closeable?
    init() { state = vm.state.value as! ChannelsUiState; collector = FlowCollectorHelper.shared.collect(flow: vm.state) { [weak self] value in Task { @MainActor in if let value = value as? ChannelsUiState { self?.state = value } } } }
    deinit { collector?.close() }
}

private struct TVPlaylistSettings: View {
    @ObservedObject var store: TVChannelSettingsStore
    let playlist: ChannelPlaylist
    @State private var editing = false
    @State private var confirmRemoval = false

    var body: some View {
        VStack(alignment: .leading, spacing: 16) {
            Text(playlist.name).font(AppleTypography.headline)
            HStack {
                Button("Select playlist") { store.vm.selectPlaylist(playlistId: playlist.id) }
                    .disabled(store.state.selectedPlaylistId == playlist.id)
                Button("Edit playlist") { editing = true }.accessibilityIdentifier("settings.channels.edit")
                Button("Remove playlist", role: .destructive) { confirmRemoval = true }
            }
            ApplePlaylistGuideSettings(model: store.vm, state: store.state, playlist: playlist)
        }
        .fullScreenCover(isPresented: $editing) {
            TVPlaylistSourceEditor(model: store.vm, playlist: playlist) { editing = false }
                .applePremiumFeature(.sourceSetup)
        }
        .confirmationDialog("Remove this playlist?", isPresented: $confirmRemoval, titleVisibility: .visible) {
            Button("Remove playlist", role: .destructive) { store.vm.removePlaylist(playlistId: playlist.id) }
        }
    }
}

private struct TVPlaylistSourceEditor: View {
    let model: ChannelsViewModel
    let close: () -> Void
    @State private var draft: ApplePlaylistSourceDraft
    @State private var saving = false
    @State private var error: String?

    init(model: ChannelsViewModel, playlist: ChannelPlaylist, close: @escaping () -> Void) {
        self.model = model
        self.close = close
        _draft = State(initialValue: ApplePlaylistSourceDraft(playlist))
    }

    var body: some View {
        TVSettingsGroup("Edit playlist") {
            VStack(alignment: .leading, spacing: 20) {
                TVSettingsField("Playlist name", text: $draft.name)
                TVSettingsField(draft.isXtream ? "Server URL" : "Playlist URL", text: $draft.address)
                if draft.isXtream {
                    TVSettingsField("Username", text: $draft.username)
                    TVSettingsField("New password (optional)", text: $draft.password, secure: true)
                }
            }.disabled(saving)
            if let error { AppleUIText(error).foregroundStyle(.red) }
            HStack(spacing: 24) {
                Button("Cancel", action: close).disabled(saving)
                Button("Save") { Task { await save() } }.disabled(saving || !draft.canSave)
                if saving { ProgressView() }
            }
        }
        .padding(48).frame(width: 940).frame(maxWidth: .infinity, maxHeight: .infinity)
        .background(AppleAccessTheme.background).buttonStyle(TVSettingsButtonStyle(expanded: false))
        .onExitCommand { if !saving { close() } }
    }

    @MainActor private func save() async {
        guard !saving else { return }
        saving = true
        defer { saving = false }
        do {
            error = try await draft.save(using: model)
            if error == nil { close() }
        } catch { self.error = "Could not save playlist changes. Try again." }
    }
}

private struct TVCountryCategories: View {
    let store: TVChannelSettingsStore
    @StateObject private var index = LiveCategoryIndex()
    @State private var expanded: String?

    var body: some View {
        LazyVStack(alignment: .leading, spacing: 24) {
            Text("Countries and categories").font(AppleTypography.headline)
            HStack(spacing: 24) {
                Button("Show all") { store.vm.showAllCategories() }
                Button("Hide all") { store.vm.hideAllCategories() }
            }
            ForEach(index.sections) { country in
                let code = country.id
                TVSettingsGroup(country.label) {
                    if !code.isEmpty {
                        Toggle(isOn: Binding(get: { country.enabledCount > 0 }, set: { visible in
                            if visible { store.vm.showCountryCategories(countryCode: code) }
                            else { store.vm.hideCountryCategories(countryCode: code) }
                        })) {
                            VStack(alignment: .leading, spacing: 6) {
                                Text("Show this country")
                                AppleUIText("\(country.enabledCount) of \(country.total) categories enabled")
                                    .font(AppleTypography.caption).foregroundStyle(.secondary)
                            }
                        }.accessibilityIdentifier("channels.country.\(code)")
                    }
                    Button(expanded == code ? "Hide categories" : "Choose categories") {
                        expanded = expanded == code ? nil : code
                    }
                }
                if expanded == code {
                    ForEach(country.names, id: \.self) { name in
                        Toggle(name, isOn: Binding(get: { !index.hidden.contains(name) },
                            set: { visible in
                                if visible == index.hidden.contains(name) { store.vm.toggleHiddenCategory(categoryName: name) }
                            }))
                    }
                }
            }
        }
        .onReceive(store.$state) { index.update($0) }
    }
}
private struct TVAddonSettings: View {
    let openUsenet: () -> Void
    private let vm = AppleViewModels.shared.resolve(name: "AddonViewModel") as! AddonViewModel
    @State private var state: AddonUiState?
    @State private var collector: Closeable?
    @State private var url = ""
    @State private var document: ExtensionLinkDocument?
    @State private var removeTarget: InstalledAddon?
    @State private var configuration: URL?
    @State private var working = false
    @State private var message: String?
    @State private var task: Task<Void, Never>?
    @ObservedObject private var preferences = ApplePreferencesStore.shared

    var body: some View {
        VStack(alignment: .leading, spacing: 28) {
            if !ExtensionRuntimePolicy.shared.userMetadataOnly { TVMetadataSettings() }
            TVSettingsGroup("Usenet & NZB indexers") {
                Button("Usenet & NZB indexers", action: openUsenet).accessibilityIdentifier("extensions.usenet")
            }
            TVSettingsGroup("Playback status") {
                NavigationLink { AppleDownloadProgressSettingsView() } label: { Label("Download progress", systemImage: "chart.bar.xaxis") }
                    .accessibilityIdentifier("extensions.downloadProgress")
            }
            TVSettingsGroup("Add an extension") {
                Text("Add your provider’s manifest or collection URL. No external catalogues or playback sources are installed by default.")
                    .font(AppleTypography.caption).foregroundStyle(AppleAccessTheme.muted)
                TVSettingsField("Manifest or collection URL", text: $url)
                Button("Preview extension") { preview(url) }.disabled(working || url.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty)
                    .accessibilityIdentifier("sources.preview")
                if working { ProgressView() }
                if let message { AppleUIText(message).font(AppleTypography.caption).accessibilityIdentifier("sources.message") }
                if let document {
                    Text(document.name).font(AppleTypography.headline)
                    Text("Installed providers receive requests for the titles you browse or play, according to their capabilities. Torve does not send saved service credentials to an extension automatically.")
                        .font(AppleTypography.caption).foregroundStyle(AppleAccessTheme.muted)
                    ForEach(document.entries) { entry in
                        VStack(alignment: .leading, spacing: 10) {
                            Text(entry.name).font(AppleTypography.headline)
                            Text(entry.provider).font(AppleTypography.caption).foregroundStyle(AppleAccessTheme.muted)
                            if document.isCollection {
                                Button("Review extension") { preview(entry.id) }.disabled(working)
                            } else {
                                Text(entry.capabilities.joined(separator: " · ")).font(AppleTypography.caption)
                                if entry.capabilities.contains("Playback") {
                                    Text("This provider can return video links for titles you select.").font(AppleTypography.caption)
                                }
                                if let address = entry.configurationURL {
                                    Button("Configure on your phone") { configuration = address }
                                }
                                Button(installed(entry.id) ? "Installed" : "Install extension") { install(entry) }
                                    .disabled(working || installed(entry.id) || entry.requiresConfiguration)
                                if entry.requiresConfiguration { Text("Complete the provider’s setup, then enter its configured manifest URL.").font(.caption) }
                            }
                        }.padding(.vertical, 8)
                    }
                }
            }
            TVSettingsGroup("Installed extensions") {
                if state?.addons.isEmpty != false { Text("No external extensions installed").foregroundStyle(AppleAccessTheme.muted) }
                ForEach(state?.addons ?? [], id: \.manifestUrl) { addon in
                    VStack(alignment: .leading, spacing: 12) {
                        Toggle(addon.manifest.name, isOn: Binding(get: { addon.isEnabled }, set: { vm.toggleAddon(manifestUrl: addon.manifestUrl, enabled: $0) }))
                            .accessibilityIdentifier("sources.installed." + addon.manifest.id)
                        Text("External · " + (URL(string: addon.manifestUrl)?.host ?? "Extension provider"))
                            .font(AppleTypography.caption).foregroundStyle(AppleAccessTheme.muted)
                        HStack(spacing: 24) {
                            Button("Details & configuration") { preview(addon.manifestUrl) }
                            Button("Remove", role: .destructive) { removeTarget = addon }
                        }.disabled(working)
                    }.padding(.vertical, 8)
                }
                if let error = state?.error { AppleUIText(error).foregroundStyle(.red) }
            }
        }.onAppear {
            collector = FlowCollectorHelper.shared.collect(flow: vm.state) { value in Task { @MainActor in state = value as? AddonUiState } }
        }.onDisappear { collector?.close(); collector = nil; task?.cancel() }
        .onChange(of: preferences.state.personalDataUserId) { _, _ in task?.cancel(); document = nil; configuration = nil; removeTarget = nil; url = ""; message = nil; working = false }
        .appleConfirmationDialog("Remove extension?", isPresented: Binding(get: { removeTarget != nil }, set: { if !$0 { removeTarget = nil } }), titleVisibility: .visible) {
            Button("Remove extension", role: .destructive) { if let addon = removeTarget { vm.removeAddonOnly(manifestUrl: addon.manifestUrl) }; removeTarget = nil }
            Button("Cancel", role: .cancel) { removeTarget = nil }
        }
        .sheet(isPresented: Binding(get: { configuration != nil }, set: { if !$0 { configuration = nil } })) {
            VStack(spacing: 28) {
                Text("Configure your extension").font(AppleTypography.title2)
                if let configuration { TVQRCode(value: configuration.absoluteString).frame(width: 360, height: 360) }
                Text("Scan with your phone. Your provider manages this configuration page.").font(AppleTypography.body)
                Button("Done") { configuration = nil }
            }.padding(48).buttonStyle(TVSettingsButtonStyle()).onExitCommand { configuration = nil }
        }
    }
    private func installed(_ address: String) -> Bool { (state?.addons ?? []).contains { $0.manifestUrl == address } }
    private func preview(_ address: String) {
        task?.cancel(); working = true; message = nil; document = nil
        let owner = AppleViewModels.shared.nativeFeatures().owner()
        task = Task { @MainActor in
            defer { if owner == AppleViewModels.shared.nativeFeatures().owner() { working = false } }
            do {
                let result = try await ExtensionLinkLoader().load(ExtensionLinkDecoder.url(address))
                try Task.checkCancellation()
                guard owner == AppleViewModels.shared.nativeFeatures().owner() else { return }
                document = result
            } catch is CancellationError { }
            catch { if owner == AppleViewModels.shared.nativeFeatures().owner() { message = "Could not load this extension. Check the link and try again." } }
        }
    }
    private func install(_ entry: ExtensionLinkEntry) {
        guard !working, document?.isCollection == false, !entry.requiresConfiguration else { return }
        task?.cancel(); working = true; message = nil
        let owner = AppleViewModels.shared.nativeFeatures().owner()
        task = Task { @MainActor in
            defer { if owner == AppleViewModels.shared.nativeFeatures().owner() { working = false } }
            guard vm.isInstallAllowed(manifestUrl: entry.id) else { message = "This extension is not available on Apple TV."; return }
            vm.setInstallUrl(url: entry.id); vm.installAddon()
            for _ in 0..<450 {
                if Task.isCancelled || owner != AppleViewModels.shared.nativeFeatures().owner() { return }
                let current = vm.state.value as! AddonUiState
                if !current.isInstalling {
                    if current.addons.contains(where: { $0.manifestUrl == entry.id }) { message = "Extension installed."; return }
                    if current.installError != nil { message = "Could not install this extension. Check its configured manifest link."; return }
                }
                do { try await Task.sleep(for: .milliseconds(100)) } catch { return }
            }
            message = "Installation is taking longer than expected. Check Installed before trying again."
        }
    }
}

private struct TVMetadataSettings: View {
    @ObservedObject private var preferences = ApplePreferencesStore.shared
    var body: some View {
        TVSettingsGroup("Built-in catalogue & metadata") {
            Text("Optional discovery and title details from TheTVDB and Trakt, cached by Torve.")
                .font(AppleTypography.caption).foregroundStyle(AppleAccessTheme.muted)
            Toggle("Browse movies and shows", isOn: Binding(get: { preferences.state.tmdbCatalogueEnabled },
                set: { preferences.vm.setTmdbCatalogueEnabled(enabled: $0) }))
                .disabled(!preferences.state.tmdbExtensionsLoaded).accessibilityIdentifier("extensions.tmdb.catalogue")
            Toggle("Enrich extension metadata", isOn: Binding(get: { preferences.state.tmdbEnrichmentEnabled },
                set: { preferences.vm.setTmdbEnrichmentEnabled(enabled: $0) }))
                .disabled(!preferences.state.tmdbExtensionsLoaded).accessibilityIdentifier("extensions.tmdb.enrichment")
            Text("Fills missing artwork, description and cast for matching titles. Existing extension values are kept. No playback sources are included.")
                .font(AppleTypography.caption).foregroundStyle(AppleAccessTheme.muted)
            AppleMetadataAttribution()
            Text("Torve uses Trakt but is not endorsed or certified by Trakt")
                .font(AppleTypography.caption).foregroundStyle(AppleAccessTheme.muted)
        }
    }
}
struct TVQRCode: View {
    let value: String
    private var image: UIImage? { let filter = CIFilter.qrCodeGenerator(); filter.message = Data(value.utf8); guard let output = filter.outputImage, let cg = CIContext().createCGImage(output.transformed(by: CGAffineTransform(scaleX: 8, y: 8)), from: output.extent.applying(CGAffineTransform(scaleX: 8, y: 8))) else { return nil }; return UIImage(cgImage: cg) }
    var body: some View { Group { if let image { Image(uiImage: image).interpolation(.none).resizable().scaledToFit().padding(16).background(.white, in: RoundedRectangle(cornerRadius: 16)).accessibilityLabel("Scan code with your phone") } } }
}
struct TVTrailerHandoff: View {
    let videoID: String
    let title: String
    @Environment(\.dismiss) private var dismiss
    var body: some View {
        VStack(spacing: 24) {
            AppleUIText("Trailer · \(title)").font(AppleTypography.title2.bold())
            TVQRCode(value: "https://www.youtube.com/watch?v=\(videoID)").frame(width: 300, height: 300)
            Text("Scan to watch this trailer, or open the YouTube app on Apple TV.").foregroundStyle(.secondary)
            Button("Open YouTube") { if let url = URL(string: "youtube://watch?v=\(videoID)") { UIApplication.shared.open(url) } }
            Button("Close") { dismiss() }
        }.padding(48).background(AppleAccessTheme.background).buttonStyle(AppleAccessButtonStyle())
    }
}

private struct TVEpisodeRules: View {
    @ObservedObject private var preferences = ApplePreferencesStore.shared
    private var state:SettingsUiState { preferences.state }
    private var vm:SettingsViewModel { preferences.vm }
    var body: some View {
        TVChoicePicker(title:"Play next episode",identifier:"settings.episode.next",selection:Binding(
            get:{state.nextEpisodeMode.name},set:{vm.setNextEpisodeMode(mode:$0 == "OFF" ? .off : $0 == "AT_CREDITS" ? .atCredits : .atEnd)}),
            options:[TVChoiceOption(id:"OFF",label:"Off"),TVChoiceOption(id:"AT_CREDITS",label:"At credits"),TVChoiceOption(id:"AT_END",label:"At episode end")],settingsRow:true)
        Toggle("Detect intros & credits",isOn:Binding(get:{state.smartSegmentDetectionEnabled},set:{vm.setSmartSegmentDetectionEnabled(enabled:$0)}))
        if state.smartSegmentDetectionEnabled {
            segment("Intro",state.skipIntroMode.name) { vm.setSkipIntroMode(mode:$0) }
            segment("Recap",state.skipRecapMode.name) { vm.setSkipRecapMode(mode:$0) }
            segment("During credits",state.playNextDuringCreditsMode.name) { vm.setPlayNextDuringCreditsMode(mode:$0) }
        }
        Toggle("Protect post-credit scenes",isOn:Binding(get:{state.protectPostCreditScenes},set:{vm.setProtectPostCreditScenes(enabled:$0)}))
        TVChoicePicker(title:"Prepare next episode",identifier:"settings.episode.prepare",selection:Binding(
            get:{state.nextEpisodePreparationMode.name},set:{vm.setNextEpisodePreparationMode(mode:$0 == "OFF" ? .off : $0 == "RESOLVE_ONLY" ? .resolveOnly : .resolveAndBuffer)}),
            options:[TVChoiceOption(id:"OFF",label:"Off"),TVChoiceOption(id:"RESOLVE_ONLY",label:"Resolve only"),TVChoiceOption(id:"RESOLVE_AND_BUFFER",label:"Resolve and buffer")],settingsRow:true)
        if state.nextEpisodePreparationMode == .resolveAndBuffer {
            TVChoicePicker(title:"Buffer limit",identifier:"settings.buffer.limit",selection:Binding(get:{String(state.nextEpisodePreloadMaxMb)},set:{ if let n=Int32($0){vm.setNextEpisodePreloadMaxMb(sizeMb:n)} }),
                options:[64,128,256,512].map{TVChoiceOption(id:String($0),label:"\($0) MB")},settingsRow:true)
            Toggle("Preload on Wi-Fi only",isOn:Binding(get:{state.nextEpisodePreloadWifiOnly},set:{vm.setNextEpisodePreloadWifiOnly(enabled:$0)}))
        }
    }
    private func segment(_ name:String,_ selected:String,_ action:@escaping (SegmentActionMode)->Void) -> some View {
        TVChoicePicker(title:name,identifier:"settings.segment."+name,selection:Binding(get:{selected},set:{ action($0 == "OFF" ? .off : $0 == "AUTOMATIC" ? .automatic : .showButton) }),
            options:[TVChoiceOption(id:"OFF",label:"Off"),TVChoiceOption(id:"SHOW_BUTTON",label:"Show button"),TVChoiceOption(id:"AUTOMATIC",label:"Automatic")],settingsRow:true)
    }
}
