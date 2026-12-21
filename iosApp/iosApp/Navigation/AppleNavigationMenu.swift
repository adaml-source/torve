import SwiftUI

enum PhoneLibrarySection: String, CaseIterable, Identifiable {
    case shows, watchlist, favorites, downloads, plex, jellyfin, emby, collections
    var id: String { rawValue }
    var title: String {
        switch self {
        case .shows: return "Your shows"
        case .watchlist: return "Watchlist"
        case .favorites: return "Favorites"
        case .downloads: return "Downloads"
        case .plex: return "Plex"
        case .jellyfin: return "Jellyfin"
        case .emby: return "Emby"
        case .collections: return "Collections"
        }
    }
    var symbol: String {
        switch self {
        case .shows: return "play.rectangle.on.rectangle"
        case .watchlist: return "bookmark"
        case .favorites: return "heart"
        case .downloads: return "arrow.down.circle"
        case .plex: return "play.tv"
        case .jellyfin: return "externaldrive"
        case .emby: return "server.rack"
        case .collections: return "square.stack"
        }
    }
}

/// Only configured servers enter this selector; the selected icon expands to a label.
struct PhoneLibrarySelector: View {
    @Binding var selection: PhoneLibrarySection
    var sections: [PhoneLibrarySection] = PhoneLibrarySection.allCases
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    var body: some View {
        ViewThatFits(in: .horizontal) {
            destinations.fixedSize(horizontal: true, vertical: false)
            scrollingDestinations
        }.frame(height: 44).frame(maxWidth: .infinity, alignment: .leading)
            .accessibilityIdentifier("library.navigation")
    }
    private var scrollingDestinations: some View {
        ScrollViewReader { scroll in
            ScrollView(.horizontal) {
                destinations
            }.scrollIndicators(.hidden)
                .onChange(of: selection) { _, selected in
                    if reduceMotion { scroll.scrollTo(selected, anchor: .center) }
                    else { withAnimation(.easeInOut(duration: 0.18)) { scroll.scrollTo(selected, anchor: .center) } }
                }
                .onAppear { scroll.scrollTo(selection, anchor: .center) }
        }
    }
    private var destinations: some View {
        HStack(spacing: 0) {
                    ForEach(sections) { section in
                        let selected = selection == section
                        Button {
                            selection = section
                        } label: {
                            HStack(spacing: 6) {
                                Image(systemName: section.symbol).font(.system(size: 17, weight: selected ? .semibold : .regular))
                                if selected {
                                    Text(LocalizedStringKey(section.title)).font(.system(size: 13, weight: .semibold))
                                        .lineLimit(1).fixedSize(horizontal: true, vertical: false)
                                }
                            }.padding(.horizontal, selected ? 10 : 0).frame(minWidth: 44, minHeight: 40)
                                .foregroundStyle(selected ? AppleAccessTheme.action : .secondary)
                                .background(selected ? Color.primary.opacity(0.12) : .clear, in: Capsule())
                                .frame(minHeight: 44).contentShape(Rectangle())
                        }.buttonStyle(.plain).id(section)
                            .accessibilityLabel(LocalizedStringKey(section.title))
                            .accessibilityAddTraits(selected ? .isSelected : [])
                            .accessibilityIdentifier("library.section.\(section.rawValue)")
                    }
        }.padding(.horizontal, 2)
            .animation(reduceMotion ? nil : .easeInOut(duration: 0.18), value: selection)
            .background(.ultraThinMaterial, in: Capsule())
            .overlay(Capsule().stroke(.primary.opacity(0.08)))
    }
}
