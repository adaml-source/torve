import SwiftUI
import shared

struct ChannelsScreen: View {
    @StateObject private var wrapper: ChannelsViewModelWrapper
    @Environment(AppRouter.self) private var router
    @Environment(\.verticalSizeClass) private var verticalSizeClass
    @State private var showingFavorites = false
    @State private var query = ""
    @State private var searching = false
    @State private var sheet: ChannelBrowseSheet?
    @State private var recentGuide: ChannelGroupDestination?
    init(wrapper: ChannelsViewModelWrapper? = nil, initialFavorites: Bool = false) {
        _wrapper = StateObject(wrappedValue: wrapper ?? ChannelsViewModelWrapper())
        _showingFavorites = State(initialValue: initialFavorites)
    }
    private var compactHeight: Bool { verticalSizeClass == .compact }
    private var groups: [ChannelCategory] {
        AppleChannelBrowsePolicy.shared.visibleCategories(state: wrapper.state).filter {
            query.isEmpty || $0.name.localizedCaseInsensitiveContains(query) ||
                ChannelCountry.label(AppleChannelBrowsePolicy.shared.countryCode(category: $0)).localizedCaseInsensitiveContains(query)
        }
    }
    private var favoriteChannels: [EnrichedChannel] {
        let values = wrapper.state.favorites.map { EnrichedChannel(channel: $0, currentProgramme: nil, nextProgramme: nil) }
        return wrapper.viewModel.filterVisibleLiveChannels(channels: values).filter {
            AppleChannelBrowsePolicy.shared.isDisplayable(channel: $0.channel) &&
                (query.isEmpty || $0.channel.name.localizedCaseInsensitiveContains(query))
        }
    }
    private var foundChannels: [EnrichedChannel] {
        let values = wrapper.state.searchResults.map { EnrichedChannel(channel: $0, currentProgramme: nil, nextProgramme: nil) }
        return wrapper.viewModel.filterVisibleLiveChannels(channels: values).filter { AppleChannelBrowsePolicy.shared.isDisplayable(channel: $0.channel) }
    }

    /// Reuse the same restricted set as the group browser. Never surface a
    /// channel from another playlist, a hidden group or a different country.
    private func recentChannel(in visible: [ChannelCategory]) -> EnrichedChannel? {
        guard !searching, !compactHeight, let playlist = wrapper.state.selectedPlaylistId else { return nil }
        let recent = wrapper.state.recentlyViewedChannels.prefix(12).filter { channel in
            channel.playlistId == playlist && AppleChannelBrowsePolicy.shared.isDisplayable(channel: channel) &&
                visible.contains { AppleChannelBrowsePolicy.shared.belongsToCategory(channel: channel, categoryName: $0.name) }
        }
        let candidates = recent.map { channel in
            wrapper.state.channels.first { $0.channel.appleBrowseID == channel.appleBrowseID }
                ?? EnrichedChannel(channel: channel, currentProgramme: nil, nextProgramme: nil)
        }
        return wrapper.viewModel.filterVisibleLiveChannels(channels: candidates).first
    }

    private func liveSpotlight(_ value: EnrichedChannel, groups: [ChannelCategory]) -> some View {
        let channel = value.channel
        let group = groups.first { AppleChannelBrowsePolicy.shared.belongsToCategory(channel: channel, categoryName: $0.name) }
        let country = group.flatMap { AppleChannelBrowsePolicy.shared.countryCode(category: $0) }
        let label = ChannelBrowseLabels.channel(channel, country: country)
        return VStack(alignment: .leading, spacing: 14) {
            HStack(spacing: 14) {
                ChannelMark(channel: channel, name: label.name, size: 52)
                VStack(alignment: .leading, spacing: 4) {
                    Text("Last watched").textCase(.uppercase).font(.caption2.bold()).tracking(1.2)
                        .foregroundStyle(AppleAccessTheme.action)
                    Text(label.name).font(.title3.bold()).lineLimit(2).truncationMode(.middle)
                    TimelineView(.everyMinute) { context in
                        if let show = ChannelBrowseLabels.current(value, wrapper: wrapper, at: context.date) {
                            Text(show.title).font(.subheadline).foregroundStyle(.secondary).lineLimit(1)
                        }
                    }
                }
            }
            HStack(spacing: 10) {
                Button {
                    wrapper.selectChannel(channel)
                    router.navigate(to: .channelPlayer(channelUrl: channel.url, channelName: channel.name))
                } label: {
                    Label("Watch live", systemImage: "play.fill").frame(maxWidth: .infinity, minHeight: 46)
                        .foregroundStyle(.black).background(AppleAccessTheme.accent, in: Capsule())
                }.accessibilityIdentifier("channels.resume")
                if let group {
                    Button {
                        recentGuide = ChannelGroupDestination(playlistID: channel.playlistId, name: group.name,
                                                              country: country, opensGuide: true)
                    } label: {
                        Label("Guide", systemImage: "list.bullet").padding(.horizontal, 18)
                            .frame(minHeight: 46).background(.primary.opacity(0.09), in: Capsule())
                    }.accessibilityIdentifier("channels.recent.guide")
                }
            }.font(.subheadline.bold()).buttonStyle(.plain).frame(maxWidth: 410, alignment: .leading)
        }.padding(.top, 8).padding(.bottom, 18)
            .listRowBackground(Color.clear).listRowInsets(EdgeInsets(top: 0, leading: 16, bottom: 0, trailing: 16))
            .listRowSeparator(.hidden)
    }

    var body: some View {
        VStack(spacing: 0) {
            if wrapper.state.playlists.isEmpty {
                if wrapper.state.isLoading { ProgressView("Loading playlists…").frame(maxWidth: .infinity, maxHeight: .infinity) }
                else {
                    VStack(spacing: 16) {
                        Image(systemName: "antenna.radiowaves.left.and.right")
                            .font(.system(size: 36, weight: .medium)).foregroundStyle(AppleAccessTheme.action)
                            .frame(width: 80, height: 80).background(AppleAccessTheme.accent.opacity(0.13), in: Circle())
                        Text("Your channels, in one place").font(.title2.bold())
                        Text("Connect an M3U or Xtream playlist to start watching.")
                            .foregroundStyle(.secondary).padding(.horizontal, 26)
                        Button { wrapper.showAddPlaylistDialog(); sheet = .addPlaylist } label: {
                            Label("Add playlist", systemImage: "plus").font(.headline)
                                .padding(.horizontal, 24).frame(minHeight: 48)
                                .foregroundStyle(.black).background(AppleAccessTheme.accent, in: Capsule())
                        }.buttonStyle(.plain).accessibilityIdentifier("channels.addPlaylist")
                    }.multilineTextAlignment(.center).padding(16)
                }
            } else {
                browseControls.padding(.horizontal, 16)
                if searching {
                    ChannelBrowseSearchField(query: $query, prompt: showingFavorites ? "Search favorites" : "Find groups or channels")
                        .padding(.horizontal, 16).padding(.bottom, 8)
                }
                if let error = wrapper.state.error, !wrapper.state.isLoadingChannels {
                    AppleUILabel(error, systemImage: "exclamationmark.circle").font(.callout).foregroundStyle(.secondary)
                        .frame(maxWidth: .infinity, alignment: .leading).padding(.horizontal, 16).padding(.vertical, 6)
                }
                if showingFavorites { favoritesList }
                else { groupsList }
            }
        }.frame(maxWidth: 860, maxHeight: .infinity)
            .frame(maxWidth: .infinity).applePersonalBackground()
            .localizedNavigationTitle(showingFavorites ? "Favorites" : "Live TV").navigationBarTitleDisplayMode(.inline)
            .toolbar(compactHeight ? .hidden : .visible, for: .tabBar)
            .toolbar {
                if !wrapper.state.playlists.isEmpty {
                    ToolbarItem(placement: .topBarLeading) {
                        if let playlist = wrapper.state.playlists.first(where: { $0.id == wrapper.state.selectedPlaylistId }) {
                            NavigationLink {
                                AppleOnDemandLibrary(playlistID: playlist.id, playlistName: playlist.name)
                            } label: { Label("On demand", systemImage: "play.rectangle") }
                                .labelStyle(.iconOnly).accessibilityIdentifier("channels.onDemand")
                        }
                    }
                    ToolbarItemGroup(placement: .topBarTrailing) {
                        Button { showingFavorites.toggle() } label: {
                            Image(systemName: showingFavorites ? "star.fill" : "star")
                        }.accessibilityLabel(showingFavorites ? "Show channel groups" : "Show favorite channels")
                            .accessibilityValue(showingFavorites ? "Favorites" : "Groups")
                            .accessibilityIdentifier("channels.favorites.toggle")
                        Button { searching.toggle(); if !searching { query = "" } } label: { Image(systemName: "magnifyingglass") }
                            .accessibilityLabel(searching ? "Close channel search" : "Search groups and channels")
                            .accessibilityIdentifier("channels.search")
                        ChannelsManagementMenu(wrapper: wrapper, sheet: $sheet)
                    }
                }
            }
            .navigationDestination(for: ChannelGroupDestination.self) { destination in
                ChannelGroupScreen(wrapper: wrapper, destination: destination)
            }
            .navigationDestination(item: $recentGuide) { destination in
                ChannelGroupScreen(wrapper: wrapper, destination: destination)
            }
            .modifier(ChannelBrowseSheets(wrapper: wrapper, sheet: $sheet))
            .onAppear {
                if wrapper.state.selectedSubTab != .live { wrapper.selectSubTab(.live) }
                let search = showingFavorites ? "" : query
                if wrapper.state.searchQuery != search { wrapper.updateSearchQuery(search) }
            }
            .onChange(of: query) { _, value in wrapper.updateSearchQuery(showingFavorites ? "" : value) }
            .onChange(of: showingFavorites) { _, value in wrapper.updateSearchQuery(value ? "" : query) }
    }

    @ViewBuilder private var browseControls: some View {
        HStack {
            playlistMenu
            Spacer(minLength: 12)
            ChannelCountryMenu(wrapper: wrapper)
        }
    }
    private var playlistMenu: some View {
        Menu {
            ForEach(wrapper.state.playlists, id: \.id) { playlist in
                Button { wrapper.selectPlaylist(playlist.id) } label: {
                    if wrapper.state.selectedPlaylistId == playlist.id { Label(playlist.name, systemImage: "checkmark") }
                    else { Text(playlist.name) }
                }
            }
        } label: {
            HStack(spacing: 4) {
                AppleUIText(wrapper.state.playlists.first { $0.id == wrapper.state.selectedPlaylistId }?.name ?? "Playlist").lineLimit(1)
                Image(systemName: "chevron.up.chevron.down").font(.caption2)
            }.font(.subheadline.weight(.medium)).frame(minHeight: 44)
        }.accessibilityLabel("Choose playlist").accessibilityIdentifier("channels.playlists")
    }

    private var groupsList: some View {
        let visible = groups
        let favorites = favoriteChannels
        let matches = foundChannels
        let sections = Dictionary(grouping: visible) { AppleChannelBrowsePolicy.shared.countryCode(category: $0) ?? "" }
        let countries = sections.keys.sorted { lhs, rhs in
            if lhs.isEmpty { return false }
            if rhs.isEmpty { return true }
            return ChannelCountry.label(lhs) < ChannelCountry.label(rhs)
        }
        return List {
            if let recent = recentChannel(in: visible) {
                liveSpotlight(recent, groups: visible)
            }
            if !searching && !compactHeight && !favorites.isEmpty {
                Section {
                    ForEach(favorites.prefix(3), id: \.appleBrowseID) { value in
                        ChannelBrowseRow(wrapper: wrapper, value: value)
                    }
                } header: {
                    HStack {
                        Text("Favorite channels").font(.headline).foregroundStyle(.primary)
                        Spacer()
                        Button { showingFavorites = true } label: { PhoneShelfAction() }
                    }.textCase(nil)
                }
            }
            ForEach(countries, id: \.self) { code in
                if countries.count > 1 || !wrapper.state.selectedCountries.contains(code) {
                    Text(ChannelCountry.label(code.isEmpty ? nil : code))
                        .font(.headline).foregroundStyle(.primary)
                        .listRowInsets(EdgeInsets(top: 10, leading: 16, bottom: 4, trailing: 16))
                        .listRowSeparator(.hidden).listRowBackground(Color.clear)
                        .accessibilityAddTraits(.isHeader)
                }
                ForEach(sections[code] ?? [], id: \.name) { group in groupLink(group) }
            }
            if query.trimmingCharacters(in: .whitespaces).count >= 2 && !matches.isEmpty {
                Section("Channels") { ForEach(matches, id: \.appleBrowseID) { value in ChannelBrowseRow(wrapper: wrapper, value: value) } }
            }
        }.listStyle(.plain).scrollContentBackground(.hidden)
            .scrollDismissesKeyboard(.interactively).accessibilityIdentifier("channels.groupList")
            .overlay {
                if visible.isEmpty && matches.isEmpty && (searching || favorites.isEmpty) {
                    if wrapper.state.isLoadingChannels { ProgressView("Loading groups…") }
                    else if !query.isEmpty { ContentUnavailableView.search(text: query) }
                    else {
                        ContentUnavailableView(label: { Label("No groups in this view", systemImage: "tv") },
                            description: { Text("Choose another country or enable the groups you want to see.") },
                            actions: { Button("Manage countries and groups") { wrapper.setCategoryManagerVisible(true); sheet = .categories } })
                    }
                }
            }
    }
    private func groupLink(_ group: ChannelCategory) -> some View {
        let country = AppleChannelBrowsePolicy.shared.countryCode(category: group)
        return NavigationLink(value: ChannelGroupDestination(playlistID: wrapper.state.selectedPlaylistId ?? "", name: group.name, country: country, opensGuide: false)) {
            HStack(spacing: 12) {
                VStack(alignment: .leading, spacing: 5) {
                    Text(ChannelBrowseLabels.group(group.name, country: country)).font(.body.weight(.semibold)).foregroundStyle(.primary).lineLimit(2)
                    AppleUIText("\(group.channelCount) channels").font(.caption).foregroundStyle(.secondary)
                }
                Spacer(minLength: 8)
                if !group.qualityTags.isEmpty { Text(group.qualityTags.sorted().joined(separator: " · ")).font(.caption2.weight(.medium)).foregroundStyle(.secondary).lineLimit(1) }
            }.frame(minHeight: 46).padding(.vertical, 8)
        }.listRowBackground(Color.clear)
            .listRowInsets(EdgeInsets(top: 0, leading: 16, bottom: 0, trailing: 16))
            .listRowSeparatorTint(.primary.opacity(0.10))
            .accessibilityLabel("\(group.name), \(ChannelCountry.label(country)), \(group.channelCount) channels")
            .accessibilityIdentifier("channels.group.\(group.name)")
    }
    private var favoritesList: some View {
        List { ForEach(favoriteChannels, id: \.appleBrowseID) { value in ChannelBrowseRow(wrapper: wrapper, value: value) } }
            .listStyle(.plain).scrollContentBackground(.hidden).scrollDismissesKeyboard(.interactively)
            .overlay {
                if favoriteChannels.isEmpty {
                    ContentUnavailableView("No favorites in this view", systemImage: "star", description: Text("Add favorites from a channel’s menu, or change the country and quality filters."))
                }
            }
    }
}

// MARK: - Add Playlist Sheet


struct ChannelsAddPlaylistSheet: View {
    @ObservedObject var wrapper: ChannelsViewModelWrapper
    @FocusState private var focused: Field?
    @State private var type: String
    @State private var name: String
    @State private var server: String
    @State private var username: String
    @State private var password: String
    @State private var url: String
    @State private var epg: String
    private enum Field: Hashable { case name, server, username, password, url, epg }

    init(wrapper: ChannelsViewModelWrapper) {
        self.wrapper = wrapper
        let state = wrapper.state
        _type = State(initialValue: state.newPlaylistType)
        _name = State(initialValue: state.newPlaylistName)
        _server = State(initialValue: state.newXtreamServer)
        _username = State(initialValue: state.newXtreamUsername)
        _password = State(initialValue: state.newXtreamPassword)
        _url = State(initialValue: state.newPlaylistUrl)
        _epg = State(initialValue: state.newPlaylistEpgUrl)
    }

    var body: some View {
        NavigationStack {
            Form {
                Section("Type") {
                    Picker("Playlist Type", selection: $type) {
                        Text("URL").tag("m3u")
                        Text("Xtream Codes").tag("xtream")
                    }
                    .pickerStyle(.segmented)
                    .disabled(wrapper.state.isAddingPlaylist)
                }

                if wrapper.state.isAddingPlaylist {
                    Section {
                        HStack(spacing: 12) { ProgressView(); Text("Importing playlist…") }
                            .accessibilityIdentifier("playlist.progress")
                        Text("Torve is connecting to the provider and loading its channels. Large playlists can take longer.")
                            .font(.footnote).foregroundStyle(.secondary)
                    }
                } else if wrapper.state.error != nil, let error = wrapper.viewModel.playlistImportErrorMessage() {
                    Section {
                        AppleUILabel(error, systemImage: "exclamationmark.circle")
                            .foregroundStyle(.red).accessibilityElement(children: .ignore)
                            .accessibilityLabel(error).accessibilityIdentifier("playlist.error")
                    }
                }

                Section("Playlist details") {
                    TextField("Playlist name", text: $name).focused($focused, equals: .name)
                        .accessibilityIdentifier("playlist.name")

                    if type == "xtream" {
                        TextField("Server URL", text: $server).focused($focused, equals: .server)
                            .textInputAutocapitalization(.never).keyboardType(.URL)
                            .accessibilityIdentifier("playlist.server")

                        TextField("Username", text: $username).focused($focused, equals: .username)
                            .textInputAutocapitalization(.never)
                            .accessibilityIdentifier("playlist.username")

                        SecureField("Password", text: $password).focused($focused, equals: .password)
                            .textInputAutocapitalization(.never)
                            .accessibilityIdentifier("playlist.password")
                    } else {
                        TextField("Playlist URL", text: $url).focused($focused, equals: .url)
                            .textInputAutocapitalization(.never).keyboardType(.URL)
                            .accessibilityIdentifier("playlist.url")
                    }
                    TextField("Guide URL (optional)", text: $epg).focused($focused, equals: .epg)
                        .textInputAutocapitalization(.never).keyboardType(.URL)
                        .accessibilityIdentifier("playlist.guide")
                }
                .autocorrectionDisabled().disabled(wrapper.state.isAddingPlaylist)
                if connectionAddress?.scheme?.lowercased() == "http" {
                    Section {
                        AppleUIText(type == "xtream" ? "This provider uses HTTP. Your playlist credentials will be sent without encryption. Use its HTTPS address if available." : "This playlist uses HTTP. Use its HTTPS address if available.")
                            .font(.footnote).foregroundStyle(.secondary)
                    }
                }
            }
            .scrollDismissesKeyboard(.interactively)
            .localizedNavigationTitle("Add Playlist")
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button("Cancel") { wrapper.dismissAddPlaylistDialog() }
                        .disabled(wrapper.state.isAddingPlaylist).accessibilityIdentifier("playlist.cancel")
                }
                ToolbarItem(placement: .confirmationAction) {
                    Button("Add") { submit() }.disabled(!canAdd || wrapper.state.isAddingPlaylist)
                        .accessibilityIdentifier("playlist.submit")
                }
            }
            .interactiveDismissDisabled(wrapper.state.isAddingPlaylist)
        }
    }

    private var canAdd: Bool {
        guard !name.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty, connectionAddress != nil else { return false }
        if !epg.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty && address(epg) == nil { return false }
        if type == "xtream" {
            return !username.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty && !password.isEmpty
        }
        return true
    }
    private var connectionAddress: URL? { address(type == "xtream" ? server : url) }
    private func address(_ text: String) -> URL? {
        var value = text.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !value.isEmpty, value.rangeOfCharacter(from: .whitespacesAndNewlines) == nil else { return nil }
        if !value.contains("://") { value = "https://" + value }
        guard let result = URL(string: value), ["https", "http"].contains(result.scheme?.lowercased() ?? ""), result.host?.isEmpty == false else { return nil }
        return result
    }
    private func submit() {
        guard canAdd, !wrapper.state.isAddingPlaylist else { return }
        focused = nil
        // Keep typing local; publish one complete draft before the shared import starts.
        wrapper.setNewPlaylistType(type)
        wrapper.setNewPlaylistName(name.trimmingCharacters(in: .whitespacesAndNewlines))
        wrapper.setNewPlaylistUrl(address(url)?.absoluteString ?? "")
        wrapper.setNewPlaylistEpgUrl(address(epg)?.absoluteString ?? "")
        wrapper.setNewXtreamServer(address(server)?.absoluteString ?? "")
        wrapper.setNewXtreamUsername(username.trimmingCharacters(in: .whitespacesAndNewlines))
        wrapper.setNewXtreamPassword(password)
        wrapper.addPlaylist()
    }
}
