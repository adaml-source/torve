import SwiftUI
import shared

enum ChannelBrowseSheet: String, Identifiable {
    case addPlaylist, categories, filters, recent
    var id: String { rawValue }
}

struct ChannelGroupDestination: Hashable {
    let playlistID: String
    let name: String
    let country: String?
    let opensGuide: Bool
}

/// The provider's canonical name remains the query identity; only its label is shortened.
enum ChannelBrowseLabels {
    static func group(_ name: String, country: String?) -> String {
        let cleaned = CategoryNameCleaner.shared.clean(rawName: name.precomposedStringWithCompatibilityMapping).name
        guard let country, let prefix = Locale(identifier: "en_US").localizedString(forRegionCode: country),
              let range = cleaned.range(of: prefix + " ", options: [.anchored, .caseInsensitive]) else { return cleaned }
        let shortened = String(cleaned[range.upperBound...]).trimmingCharacters(in: .whitespaces)
        return shortened.isEmpty ? cleaned : shortened
    }

    /// Keep the provider's raw name for searching, VoiceOver and playback. Only lift
    /// a terminal picture-quality tag and the country already shown in this group.
    static func channel(_ channel: Channel, country: String?) -> (name: String, quality: String?) {
        var name = channel.name.trimmingCharacters(in: .whitespacesAndNewlines)
        if let country, country.count == 2, name.prefix(2).uppercased() == country.uppercased() {
            let tail = name.dropFirst(2).drop(while: { $0.isWhitespace })
            if let first = tail.first, ":|".contains(first) {
                let short = tail.dropFirst().trimmingCharacters(in: .whitespaces)
                if !short.isEmpty { name = short }
            }
        }
        if let split = name.lastIndex(where: { $0.isWhitespace }) {
            let tag = String(name[split...]).trimmingCharacters(in: .whitespaces)
                .precomposedStringWithCompatibilityMapping.uppercased()
            if ["SD", "HD", "FHD", "UHD", "4K", "8K"].contains(tag) {
                let short = name[..<split].trimmingCharacters(in: .whitespaces)
                if !short.isEmpty { return (short, tag) }
            }
        }
        return (name, nil)
    }

    static func current(_ value: EnrichedChannel, wrapper: ChannelsViewModelWrapper, at now: Date) -> EpgProgramme? {
        let instant = Int64(now.timeIntervalSince1970 * 1000)
        func onAir(_ show: EpgProgramme) -> Bool { show.startTime <= instant && instant < show.endTime }
        if value.channel.playlistId == wrapper.state.selectedPlaylistId,
           let listing = wrapper.viewModel.guideProgrammesForChannel(channel: value.channel).first(where: onAir) {
            return listing
        }
        return [value.currentProgramme, value.nextProgramme].compactMap { $0 }.first(where: onAir)
    }
}

struct ChannelMark: View {
    let channel: Channel
    let name: String
    let size: CGFloat
    var body: some View {
        AppleCachedImage(url: channel.tvgLogo.flatMap(URL.init(string:))) { image in
            image.resizable().scaledToFit()
        } placeholder: {
            let initials = name.split(separator: " ").prefix(2).compactMap(\.first).map(String.init).joined()
            Text(initials.uppercased()).font(.system(size: size * 0.39, weight: .bold, design: .rounded))
                .foregroundStyle(AppleAccessTheme.action).minimumScaleFactor(0.6).lineLimit(1)
                .frame(width: size, height: size)
                .background(AppleAccessTheme.accent.opacity(0.12), in: RoundedRectangle(cornerRadius: size * 0.26))
        }.frame(width: size, height: size).accessibilityHidden(true)
    }
}

struct ChannelsManagementMenu: View {
    @ObservedObject var wrapper: ChannelsViewModelWrapper
    @Binding var sheet: ChannelBrowseSheet?
    var body: some View {
        Menu {
            Button("Countries and groups", systemImage: "globe") {
                wrapper.setCategoryManagerVisible(true); sheet = .categories
            }.accessibilityIdentifier("channels.categories")
            Button("Filter and sort", systemImage: "line.3.horizontal.decrease") {
                wrapper.setFilterSheetVisible(true); sheet = .filters
            }
            Button("Recent channels", systemImage: "clock") { sheet = .recent }.accessibilityIdentifier("channels.recent")
            Divider()
            NavigationLink(value: Route.channelsSettings) {
                Label("Manage playlists and guide", systemImage: "antenna.radiowaves.left.and.right")
            }.accessibilityIdentifier("channels.settings")
            Button("Refresh guide", systemImage: "arrow.clockwise") { wrapper.refreshGuide() }
                .disabled(!wrapper.canRefreshGuide)
                .accessibilityIdentifier("channels.refreshGuide")
            Button("Refresh playlist & guide", systemImage: "arrow.triangle.2.circlepath") { wrapper.refreshPlaylist() }
                .disabled(!wrapper.canRefreshGuide)
                .accessibilityIdentifier("channels.refreshPlaylist")
            Button("Add playlist", systemImage: "plus") { wrapper.showAddPlaylistDialog(); sheet = .addPlaylist }
        } label: {
            if wrapper.state.epgRefreshProgress != nil { ProgressView().controlSize(.small) }
            else { Image(systemName: "ellipsis") }
        }
            .accessibilityLabel("Manage").accessibilityIdentifier("channels.manage")
    }
}

struct ChannelCountryMenu: View {
    @ObservedObject var wrapper: ChannelsViewModelWrapper
    private var countries: [String] {
        ChannelCountry.filters(for: wrapper.state.allCategories)
    }
    private var title: String {
        let selected = wrapper.state.selectedCountries
        if selected.count == 1 { return ChannelCountry.label(selected.first) }
        return selected.isEmpty ? "All countries" : "\(selected.count) countries"
    }
    var body: some View {
        Menu {
            Button("All enabled countries") { wrapper.selectCountry(nil) }
                .accessibilityIdentifier("channels.browse.country.all")
            ForEach(countries, id: \.self) { code in
                Button { wrapper.selectCountry(code) } label: {
                    if wrapper.state.selectedCountries.contains(code) { Label(ChannelCountry.label(code), systemImage: "checkmark") }
                    else { Text(ChannelCountry.label(code)) }
                }.accessibilityIdentifier("channels.browse.country.\(code == ChannelCountry.other ? "other" : code)")
            }
        } label: {
            HStack(spacing: 4) { Text(title).lineLimit(1); Image(systemName: "chevron.down").font(.caption2) }
                .font(.subheadline.weight(.medium)).frame(minHeight: 44)
        }.accessibilityLabel("Choose country, \(title)").accessibilityIdentifier("channels.browse.countries")
    }
}

struct ChannelBrowseSearchField: View {
    @Binding var query: String
    let prompt: String
    var body: some View {
        HStack(spacing: 10) {
            Image(systemName: "magnifyingglass").foregroundStyle(.secondary)
            TextField(prompt, text: $query).textInputAutocapitalization(.never).autocorrectionDisabled()
                .submitLabel(.search).accessibilityIdentifier("channels.searchField")
            if !query.isEmpty {
                Button { query = "" } label: { Image(systemName: "xmark.circle.fill").foregroundStyle(.secondary) }
                    .accessibilityLabel("Clear channel search").frame(minWidth: 44, minHeight: 44)
            }
        }.padding(.leading, 14).padding(.trailing, 4).frame(minHeight: 44)
            .background(.primary.opacity(0.08), in: Capsule())
    }
}

struct ChannelBrowseRow: View {
    @ObservedObject var wrapper: ChannelsViewModelWrapper
    @Environment(AppRouter.self) private var router
    let value: EnrichedChannel
    var groupCountry: String? = nil
    var play: ((Channel) -> Void)? = nil
    private var channel: Channel { value.channel }
    var body: some View {
        TimelineView(.everyMinute) { context in
            row(at: context.date, programme: ChannelBrowseLabels.current(value, wrapper: wrapper, at: context.date))
        }.listRowBackground(Color.clear)
            .listRowInsets(EdgeInsets(top: 0, leading: 16, bottom: 0, trailing: 16))
            .listRowSeparatorTint(.primary.opacity(0.10))
    }

    private func row(at now: Date, programme: EpgProgramme?) -> some View {
        let label = ChannelBrowseLabels.channel(channel, country: groupCountry)
        return Button {
            if let play { play(channel) }
            else {
                wrapper.selectChannel(channel)
                router.navigate(to: .channelPlayer(channelUrl: channel.url, channelName: channel.name))
            }
        } label: {
            HStack(spacing: 14) {
                ChannelMark(channel: channel, name: label.name, size: 40)
                VStack(alignment: .leading, spacing: 5) {
                    HStack(spacing: 6) {
                        Text(label.name).font(.body.weight(.semibold)).foregroundStyle(.primary)
                            .lineLimit(2).truncationMode(.middle)
                        if let tag = label.quality {
                            Text(tag).font(.caption2.weight(.bold)).foregroundStyle(.secondary).fixedSize()
                        }
                    }
                    if let show = programme {
                        let start = Date(timeIntervalSince1970: Double(show.startTime) / 1000)
                        let end = Date(timeIntervalSince1970: Double(show.endTime) / 1000)
                        HStack(spacing: 7) {
                            ProgressView(value: now.timeIntervalSince(start), total: end.timeIntervalSince(start))
                                .tint(AppleAccessTheme.accent).frame(width: 32).accessibilityHidden(true)
                            Text(show.title).font(.subheadline).foregroundStyle(.secondary).lineLimit(1)
                        }
                    } else if groupCountry == nil,
                              let code = CategoryNameCleaner.shared.countryCodes(channel: channel, categoryCountry: nil).first {
                        Text(ChannelCountry.label(code)).font(.caption).foregroundStyle(.secondary).lineLimit(1)
                    }
                }
                Spacer(minLength: 0)
                if channel.isFavorite { Image(systemName: "star.fill").font(.caption).foregroundStyle(AppleAccessTheme.action) }
                Image(systemName: "play.fill").font(.caption.weight(.bold)).foregroundStyle(AppleAccessTheme.action)
                    .frame(width: 32, height: 32).background(.primary.opacity(0.07), in: Circle())
                    .accessibilityHidden(true)
            }.frame(minHeight: 48).padding(.vertical, 9).contentShape(Rectangle())
        }.buttonStyle(.plain)
            .accessibilityLabel(channel.name)
            .accessibilityValue(programme?.title ?? "")
            .accessibilityIdentifier("channels.channel.\(channel.playlistId).\(channel.url)")
            .swipeActions { Button { wrapper.toggleFavorite(channel) } label: { AppleUILabel(channel.isFavorite ? "Remove favorite" : "Favorite", systemImage: "star") }.tint(AppleAccessTheme.action) }
            .contextMenu { Button(channel.isFavorite ? "Remove favorite" : "Add favorite", systemImage: "star") { wrapper.toggleFavorite(channel) } }
    }
}

extension Channel {
    var appleBrowseID: String { playlistId + ":" + url }
}
extension EnrichedChannel {
    var appleBrowseID: String { channel.appleBrowseID }
}

/// Each page owns its sheet, so the off-screen group list cannot present it a second time.
struct ChannelBrowseSheets: ViewModifier {
    @ObservedObject var wrapper: ChannelsViewModelWrapper
    @Binding var sheet: ChannelBrowseSheet?
    @Environment(AppRouter.self) private var router
    @State private var pendingChannel: Channel?
    func body(content: Content) -> some View {
        content.sheet(item: $sheet, onDismiss: {
            wrapper.dismissAddPlaylistDialog()
            wrapper.setCategoryManagerVisible(false)
            wrapper.setFilterSheetVisible(false)
            if let channel = pendingChannel {
                pendingChannel = nil
                wrapper.selectChannel(channel)
                router.navigate(to: .channelPlayer(channelUrl: channel.url, channelName: channel.name))
            }
        }) { selected in
            switch selected {
            case .addPlaylist: ChannelsAddPlaylistSheet(wrapper: wrapper).applePremiumFeature(.sourceSetup)
            case .categories: CategoryManagerSheet(wrapper: wrapper)
            case .filters: ChannelBrowseFilters(wrapper: wrapper)
            case .recent:
                NavigationStack {
                    List {
                        ForEach(wrapper.state.recentlyViewedChannels.filter { AppleChannelBrowsePolicy.shared.isDisplayable(channel: $0) }, id: \.appleBrowseID) { channel in
                            ChannelBrowseRow(wrapper: wrapper, value: EnrichedChannel(channel: channel, currentProgramme: nil, nextProgramme: nil), play: {
                                pendingChannel = $0; sheet = nil
                            })
                        }
                    }.listStyle(.plain).localizedNavigationTitle("Recent channels").navigationBarTitleDisplayMode(.inline)
                        .toolbar { ToolbarItem(placement: .confirmationAction) { Button("Done") { sheet = nil } } }
                }
            }
        }
        .onChange(of: wrapper.state.showAddPlaylist) { _, visible in if !visible && sheet == .addPlaylist { sheet = nil } }
        .onChange(of: wrapper.state.showCategoryManager) { _, visible in if !visible && sheet == .categories { sheet = nil } }
        .onChange(of: wrapper.state.showFilterSheet) { _, visible in if !visible && sheet == .filters { sheet = nil } }
    }
}

private struct ChannelBrowseFilters: View {
    @ObservedObject var wrapper: ChannelsViewModelWrapper
    var body: some View {
        NavigationStack {
            Form {
                Section("Picture quality") {
                    Picker("Quality", selection: Binding(get: { wrapper.state.activeFilter }, set: { wrapper.setFilter($0) })) {
                        Text("All").tag(ChannelsFilterType.all); Text("HD").tag(ChannelsFilterType.hd)
                        Text("Full HD").tag(ChannelsFilterType.fhd); Text("4K").tag(ChannelsFilterType.uhd)
                    }
                }
                Section("Channel order") {
                    Picker("Order", selection: Binding(get: { wrapper.state.activeSort }, set: { wrapper.setSort($0) })) {
                        Text("Playlist order").tag(ChannelsSortType.default_); Text("A–Z").tag(ChannelsSortType.nameAz); Text("Z–A").tag(ChannelsSortType.nameZa)
                    }
                }
                Section("Countries") {
                    Button("All enabled countries") { wrapper.clearCountryFilter() }
                    ForEach(ChannelCountry.filters(for: wrapper.state.allCategories), id: \.self) { country in
                        Toggle(ChannelCountry.label(country), isOn: Binding(get: { wrapper.state.selectedCountries.contains(country) }, set: { _ in wrapper.toggleCountry(country) }))
                    }
                }
            }.localizedNavigationTitle("Channel filters").navigationBarTitleDisplayMode(.inline)
                .toolbar { ToolbarItem(placement: .confirmationAction) { Button("Done") { wrapper.setFilterSheetVisible(false) } } }
        }
    }
}
