#if os(tvOS)
import SwiftUI

struct TVHeaderButtonStyle: ButtonStyle {
    func makeBody(configuration: Configuration) -> some View {
        configuration.label.opacity(configuration.isPressed ? 0.72 : 1)
    }
}

struct AppleTVNavigationDestination: Identifiable {
    let id: String
    let title: LocalizedStringKey
    let symbol: String
    static let all: [Self] = [
        .init(id: "home", title: "Home", symbol: "house"),
        .init(id: "movies", title: "Movies", symbol: "film"),
        .init(id: "shows", title: "TV shows", symbol: "tv"),
        .init(id: "search", title: "Search", symbol: "magnifyingglass"),
        .init(id: "channels", title: "Channels", symbol: "antenna.radiowaves.left.and.right"),
        .init(id: "library", title: "Library", symbol: "books.vertical"),
        .init(id: "yourshows", title: "Your shows", symbol: "play.rectangle.on.rectangle"),
        .init(id: "connections", title: "Settings", symbol: "gearshape")
    ]
}

/// Keep the same focus identifiers for remote restoration and accessibility.
struct AppleTVNavigationRail: View {
    let selection: String
    let focus: FocusState<String?>.Binding
    var profileName = "Profile"
    var profiles: (() -> Void)? = nil
    var liveEnabled = true
    var warning = false
    var browseSettings: (() -> Void)? = nil
    let select: (String) -> Void

    var body: some View {
        HStack(spacing: 22) {
            TorveBrandmark().frame(width: 174, height: 50)
            Spacer(minLength: 18)
            tab("home", "Home")
            tab("movies", "Browse", selected: selection == "shows")
            tab("search", "Search")
            if liveEnabled { tab("channels", "Live TV") }
            tab("library", "Library", selected: selection == "yourshows")
            Spacer(minLength: 18)
            TimelineView(.periodic(from: .now, by: 30)) { clock in
                Text(clock.date, style: .time).font(.system(size: 23)).monospacedDigit()
            }
            Button { select("connections") } label: {
                Image(systemName: warning ? "gearshape.fill" : "gearshape").foregroundStyle(warning ? Color(red:1,green:0.31,blue:0.31) : Color.primary).font(.system(size: 29)).frame(width: 58, height: 58)
            }.focused(focus, equals: "menu_connections")
                .accessibilityLabel(warning ? "Settings, open connection tests" : "Settings").accessibilityIdentifier("menu.connections")
                .onMoveCommand { if $0 == .down { browseSettings?() } }
                .overlay(ring("connections"))
            if let profiles {
                Button(action: profiles) {
                    Image(systemName: "face.smiling").font(.system(size: 38)).foregroundStyle(.black)
                        .frame(width: 56, height: 56).background(AppleAccessTheme.accent, in: Circle())
                }.focused(focus, equals: "menu_profiles")
                    .accessibilityIdentifier("menu.profiles").accessibilityLabel("Switch profile, \(profileName)")
                    .overlay(ring("profiles"))
            }
        }.buttonStyle(TVHeaderButtonStyle()).focusEffectDisabled().focusSection().frame(height: 74)
    }
    private func ring(_ id: String) -> some View {
        Circle().strokeBorder(focus.wrappedValue == "menu_" + id ? AppleAccessTheme.accent : .clear, lineWidth: 4).padding(-7)
    }
    private func tab(_ id: String, _ label: LocalizedStringKey, selected: Bool = false) -> some View {
        let focused = focus.wrappedValue == "menu_" + id
        let active = selected || selection == id
        return Button { select(id) } label: {
            Text(label).font(.system(size: 28, weight: active ? .bold : .medium))
                .lineLimit(1).minimumScaleFactor(0.72)
                .foregroundStyle(focused ? Color.black : Color.primary)
                .padding(.horizontal, 22).frame(height: 58)
                .background(focused ? AppleAccessTheme.accent : .clear, in: Capsule())
                .overlay(alignment: .bottom) {
                    if active && !focused { Capsule().fill(AppleAccessTheme.accent).frame(width: 52, height: 4) }
                }
        }.focused(focus, equals: "menu_" + id).accessibilityIdentifier("menu." + id)
    }
}
#endif
