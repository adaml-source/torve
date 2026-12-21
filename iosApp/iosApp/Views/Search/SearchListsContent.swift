import SwiftUI
import shared

struct SearchListsContent: View {
    @ObservedObject var store: SearchCollectionsWrapper
    @ObservedObject var grid: ApplePosterGridState
    @Environment(AppRouter.self) private var router
    let query: String
    let filter: SearchFilter
    @ObservedObject private var preferences = ApplePreferencesStore.shared
    private let modes = [("explore", "Explore", "magnifyingglass"), ("home", "Home", "house"), ("mine", "My lists", "person.crop.rectangle"), ("saved", "Saved", "bookmark"), ("liked", "Liked", "heart")]
    private var activeID: Int32 { store.state.activeList?.ids.trakt?.int32Value ?? 0 }
    private var visibleItems: [MediaItem] { AppleViewModels.shared.nativeFeatures().searchFilteredItems(items: store.state.items, filter: filter) }
    var body: some View {
        if let list = store.state.activeList { detail(list) }
        else {
            HStack(spacing: 4) {
                ForEach(modes, id: \.0) { mode in
                    Button { store.viewModel.selectMode(mode: mode.0) } label: {
                        VStack(spacing: 5) { Image(systemName: mode.2); Text(mode.1).font(.caption2.weight(.medium)) }
                            .frame(maxWidth: .infinity, minHeight: 48)
                            .foregroundStyle(store.state.mode == mode.0 ? AppleAccessTheme.accent : Color.secondary)
                            .background(store.state.mode == mode.0 ? AppleAccessTheme.accent.opacity(0.12) : Color.clear, in: RoundedRectangle(cornerRadius: 10))
                    }.buttonStyle(.plain).accessibilityAddTraits(store.state.mode == mode.0 ? .isSelected : [])
                }
            }
            if store.state.busy { ProgressView().frame(maxWidth: .infinity) }
            if let error = store.state.error { errorView(error) }
            if store.state.lists.isEmpty && !store.state.busy && store.state.error == nil {
                ContentUnavailableView(emptyTitle, systemImage: emptyIcon, description: Text(emptyDescription))
            }
            ForEach(store.state.lists, id: \.ids.trakt) { list in
                Button { store.viewModel.open(list: list) } label: {
                    HStack(spacing: 12) {
                        Image(systemName: "list.bullet.rectangle").font(.title2).foregroundStyle(AppleAccessTheme.accent).frame(width: 40, height: 44)
                        VStack(alignment: .leading, spacing: 5) {
                            Text(list.name).font(.subheadline.weight(.semibold)).lineLimit(2)
                            Text(byline(list)).font(.caption).foregroundStyle(.secondary)
                        }
                        Spacer(minLength: 4)
                        if list.likes > 0 { Label("\(list.likes)", systemImage: "heart.fill").font(.caption).foregroundStyle(.secondary) }
                        Image(systemName: "chevron.right").font(.caption).foregroundStyle(.secondary)
                    }.padding(.vertical, 8).contentShape(Rectangle())
                }.buttonStyle(.plain).onAppear { if list.ids.trakt == store.state.lists.last?.ids.trakt { store.viewModel.loadMore() } }
                Divider()
            }
        }
    }
    @ViewBuilder private func detail(_ list: TraktBrowseList) -> some View {
        Button { store.viewModel.closeList() } label: { Label("Back to lists", systemImage: "chevron.left").font(.subheadline) }
        VStack(alignment: .leading, spacing: 6) { Text(list.name).font(.title2.bold()); Text(byline(list)).font(.caption).foregroundStyle(.secondary)
            if let description = list.description_, !description.isEmpty { Text(description).font(.subheadline).lineLimit(6) }
        }
        HStack(spacing: 8) {
            action(store.contains(store.state.savedIds, activeID) ? "Saved" : "Save", icon: "bookmark", selected: store.contains(store.state.savedIds, activeID)) { store.viewModel.toggleSaved() }
            action(store.contains(store.state.pinnedIds, activeID) ? "On Home" : "Pin to Home", icon: "house", selected: store.contains(store.state.pinnedIds, activeID)) { store.viewModel.togglePinned() }
            action(store.contains(store.state.likedIds, activeID) ? "Liked" : "Like", icon: "heart", selected: store.contains(store.state.likedIds, activeID)) { store.viewModel.toggleLiked() }
        }.disabled(store.state.busy)
        Text("Save bookmarks this list in your profile. Pin adds it to Home. Like syncs to your connected Trakt account.").font(.caption).foregroundStyle(.secondary)
        if store.state.busy { ProgressView().frame(maxWidth: .infinity) }
        if let error = store.state.error { errorView(error) }
        if visibleItems.isEmpty && !store.state.busy && store.state.error == nil {
            ContentUnavailableView("No titles to show", systemImage: "film", description: Text(LocalizedStringKey(filter.isActive ? "Change your filters or load more titles." : "This list has no movies or TV shows available for this profile.")))
        }
        LazyVGrid(columns: grid.columns(minimum: preferences.cardWidth, spacing: CGFloat(preferences.cardStyle.appearance.cardSpacingDp)), alignment: .leading, spacing: 24) {
            ForEach(visibleItems, id: \.appleGridID) { item in
                Button { router.navigate(to: .media(item)) } label: { PosterCard(item: item) }
                    .buttonStyle(.plain).onAppear { if item.appleGridID == visibleItems.last?.appleGridID { store.viewModel.loadMore() } }
            }
        }
        if store.state.hasMore && !store.state.busy { Button("Load more titles") { store.viewModel.loadMore() }.frame(maxWidth: .infinity).padding(.vertical, 8) }
    }
    private func action(_ title: String, icon: String, selected: Bool, run: @escaping () -> Void) -> some View {
        Button(action: run) { Label(title, systemImage: selected ? icon + ".fill" : icon).font(.caption.weight(.semibold)).frame(maxWidth: .infinity, minHeight: 44)
            .background(selected ? AppleAccessTheme.accent.opacity(0.18) : Color.primary.opacity(0.06), in: RoundedRectangle(cornerRadius: 10)) }
            .buttonStyle(.plain).accessibilityAddTraits(selected ? .isSelected : [])
    }
    private func errorView(_ error: String) -> some View {
        VStack(alignment: .leading, spacing: 10) { AppleUIText(error).font(.subheadline); Button("Try again") { if let list = store.state.activeList { store.viewModel.open(list: list) } else { store.viewModel.search(value: query, sources: false) } } }
    }
    private func byline(_ list: TraktBrowseList) -> String { [list.user?.name ?? list.user?.username, "\(list.itemCount) titles"].compactMap { $0 }.joined(separator: " · ") }
    private var emptyTitle: String { switch store.state.mode { case "home": "No lists on Home"; case "mine": "No lists found"; case "saved": "No saved lists"; case "liked": "No liked lists"; default: "No lists found" } }
    private var emptyIcon: String { store.state.mode == "home" ? "house" : store.state.mode == "saved" ? "bookmark" : store.state.mode == "liked" ? "heart" : "list.bullet.rectangle" }
    private var emptyDescription: String { switch store.state.mode { case "home": "Open a list and choose Pin to Home."; case "mine": store.state.connected ? "Create lists in Library → Collections → Trakt lists." : "Connect Trakt in Settings to see your lists."; case "saved": "Explore lists and save the ones you want to revisit."; case "liked": "Lists you like on Trakt appear here."; default: "Search by name or paste a public Trakt list URL." } }
}
