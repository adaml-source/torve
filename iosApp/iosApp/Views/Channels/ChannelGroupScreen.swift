import SwiftUI
import shared

/// A group is a navigation destination, not another permanently expanded block below the menus.
struct ChannelGroupScreen: View {
    @ObservedObject var wrapper: ChannelsViewModelWrapper
    let destination: ChannelGroupDestination
    @Environment(AppRouter.self) private var router
    @Environment(\.dismiss) private var dismiss
    @Environment(\.verticalSizeClass) private var verticalSizeClass
    @State private var mode: Mode
    @State private var hasOpenedGuide = false
    @State private var query = ""
    @State private var searching = false
    @State private var sheet: ChannelBrowseSheet?
    private enum Mode: String, CaseIterable { case channels = "Channels", guide = "Guide" }
    private var compactHeight: Bool { verticalSizeClass == .compact }
    private var title: String { ChannelBrowseLabels.group(destination.name, country: destination.country) }
    private var channels: [EnrichedChannel] {
        guard wrapper.state.selectedPlaylistId == destination.playlistID, wrapper.state.selectedGroup == destination.name else { return [] }
        return wrapper.viewModel.getDisplayChannels().filter {
            AppleChannelBrowsePolicy.shared.isDisplayable(channel: $0.channel) &&
                AppleChannelBrowsePolicy.shared.belongsToCategory(channel: $0.channel, categoryName: destination.name) &&
                (query.isEmpty || $0.channel.name.localizedCaseInsensitiveContains(query))
        }
    }

    init(wrapper: ChannelsViewModelWrapper, destination: ChannelGroupDestination) {
        self.wrapper = wrapper; self.destination = destination
        _mode = State(initialValue: destination.opensGuide ? .guide : .channels)
    }
    var body: some View {
        VStack(spacing: 0) {
            HStack(spacing: 16) {
                Picker("Group view", selection: $mode) {
                    ForEach(Mode.allCases, id: \.self) { Text($0.rawValue).tag($0) }
                }.pickerStyle(.segmented).frame(maxWidth: 320).accessibilityIdentifier("channels.group.mode")
                Spacer(minLength: 0)
                Text(ChannelCountry.label(destination.country)).font(.caption.weight(.medium)).foregroundStyle(.secondary).lineLimit(1)
                    .accessibilityIdentifier("channels.group.country")
            }.frame(minHeight: 44).padding(.horizontal, 16).padding(.bottom, compactHeight ? 0 : 4)
                .frame(maxWidth: 860)
            if searching {
                ChannelBrowseSearchField(query: $query, prompt: "Search this group").padding(.horizontal, 16).padding(.bottom, 8)
                    .frame(maxWidth: 860)
            }
            // Keep each scroll container and the selected time window alive for this
            // destination. Never create guide rows until the user actually opens it.
            ZStack {
                channelList
                    .opacity(mode == .channels ? 1 : 0)
                    .allowsHitTesting(mode == .channels).accessibilityHidden(mode != .channels)
                if hasOpenedGuide || mode == .guide {
                    ChannelsGuideView(wrapper: wrapper, groupName: destination.name, searchQuery: query,
                                      groupCountry: destination.country, isVisible: mode == .guide) { channel, url in
                        wrapper.selectChannel(channel)
                        router.navigate(to: .channelPlayer(channelUrl: url, channelName: channel.name))
                    }
                        .opacity(mode == .guide ? 1 : 0)
                        .allowsHitTesting(mode == .guide).accessibilityHidden(mode != .guide)
                }
            }
        }.frame(maxWidth: .infinity, maxHeight: .infinity).applePersonalBackground()
            .navigationTitle(title).navigationBarTitleDisplayMode(.inline).navigationBarBackButtonHidden(true)
            .toolbar(compactHeight ? .hidden : .visible, for: .tabBar)
            .toolbar {
                ToolbarItem(placement: .topBarLeading) {
                    Button { dismiss() } label: { Label("Groups", systemImage: "chevron.left") }
                        .accessibilityIdentifier("channels.backToGroups")
                }
                ToolbarItemGroup(placement: .topBarTrailing) {
                    Button { searching.toggle(); if !searching { query = "" } } label: { Image(systemName: "magnifyingglass") }
                        .accessibilityLabel(searching ? "Close channel search" : "Search this group").accessibilityIdentifier("channels.search")
                    ChannelsManagementMenu(wrapper: wrapper, sheet: $sheet)
                }
            }
            .modifier(ChannelBrowseSheets(wrapper: wrapper, sheet: $sheet))
            .onAppear { selectGroupIfNeeded() }
            .onChange(of: mode) { _, _ in updateGuideScope() }
            .onChange(of: wrapper.state.isLoadingChannels) { _, loading in if !loading { updateGuideScope() } }
            .onChange(of: wrapper.state.selectedPlaylistId) { _, id in if id != destination.playlistID { dismiss() } }
    }
    private var channelList: some View {
        let visible = channels
        return List {
            ForEach(visible, id: \.appleBrowseID) { value in
                ChannelBrowseRow(wrapper: wrapper, value: value, groupCountry: destination.country)
            }
        }.frame(maxWidth: 860)
            .listStyle(.plain).scrollContentBackground(.hidden).scrollDismissesKeyboard(.interactively)
            .accessibilityIdentifier("channels.group.channels")
            .overlay {
                if visible.isEmpty {
                    if wrapper.state.isLoadingChannels { ProgressView("Loading channels…") }
                    else if let error = wrapper.state.error {
                        ContentUnavailableView(label: { Label("Could not load this group", systemImage: "exclamationmark.circle") },
                            description: { AppleUIText(error) },
                            actions: { Button("Try again") { wrapper.selectGroup(destination.name) } })
                    } else {
                        ContentUnavailableView(label: { Label("No channels in this view", systemImage: "tv") },
                            description: { Text("Change the search or channel filters, or choose another group.") },
                            actions: { Button("Back to groups") { dismiss() } })
                    }
                }
            }
    }
    private func selectGroupIfNeeded() {
        guard wrapper.state.selectedPlaylistId == destination.playlistID else { dismiss(); return }
        if !wrapper.state.searchQuery.isEmpty { wrapper.clearSearch() }
        if wrapper.state.selectedGroup != destination.name || wrapper.state.categoryChannels.isEmpty {
            wrapper.selectGroup(destination.name)
        }
        updateGuideScope()
    }
    private func updateGuideScope() {
        guard wrapper.state.selectedGroup == destination.name else { return }
        if mode == .guide {
            hasOpenedGuide = true
            // A category that finishes loading while Guide is active already triggers
            // its own build in ChannelsViewModel.
            if !wrapper.state.isLoadingChannels && wrapper.state.selectedSubTab != .guide {
                wrapper.selectSubTab(.guide)
            }
        } else if wrapper.state.selectedSubTab != .live { wrapper.selectSubTab(.live) }
    }
}
