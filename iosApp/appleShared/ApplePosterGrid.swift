import SwiftUI
import shared

extension MediaItem {
    var appleGridID: String { "\(type.name):\(id)" }
}

@MainActor final class ApplePosterGridState: ObservableObject {
    let page: String
    @Published private(set) var count = 0
    private var owner = ""
    init(page: String) { self.page = page; restore() }
    private var key: String { "Torve.PosterColumns.\(page).\(owner)" }
    func restore() {
        owner = AppleViewModels.shared.nativeFeatures().owner()
        count = min(12, max(0, UserDefaults.standard.integer(forKey: key)))
    }
    func select(_ value: Int) {
        let currentOwner = AppleViewModels.shared.nativeFeatures().owner()
        if currentOwner != owner { restore() }
        count = min(12, max(0, value))
        UserDefaults.standard.set(count, forKey: key)
    }
    func columns(minimum: CGFloat, spacing: CGFloat) -> [GridItem] {
        if resolvedCount == 0 { return [GridItem(.adaptive(minimum: minimum), spacing: spacing)] }
        return Array(repeating: GridItem(.flexible(minimum: 0), spacing: spacing), count: resolvedCount)
    }
    func width(available: CGFloat, spacing: CGFloat, automatic: CGFloat) -> CGFloat? {
        guard resolvedCount > 0, available > 0 else { return nil }
        return max(1, (available - CGFloat(resolvedCount - 1) * spacing) / CGFloat(resolvedCount))
    }
    private var resolvedCount: Int {
        #if os(tvOS)
        return count > 0 ? count : min(12, max(0, Int(ApplePreferencesStore.shared.cardStyle.appearance.postersPerRow)))
        #else
        return count
        #endif
    }
}

struct ApplePosterGridControl: View {
    @ObservedObject var layout: ApplePosterGridState
    #if os(tvOS)
    var focusBinding: FocusState<String?>.Binding? = nil
    var move: ((MoveCommandDirection) -> Void)? = nil
    #endif
    var body: some View {
        #if os(tvOS)
        TVChoicePicker(title: "Posters per row", identifier: "grid.\(layout.page).columns",
            selection: Binding(get: { String(layout.count) }, set: { layout.select(Int($0) ?? 0) }),
            options: [TVChoiceOption(id: "0", label: "Automatic")] +
                (1...12).map { TVChoiceOption(id: String($0), label: String($0)) },
            icon: "rectangle.grid.3x2", focusBinding: focusBinding, move: move)
            .accessibilityValue(layout.count == 0 ? "Automatic" : String(layout.count))
            .accessibilityHint("Change the number of posters in each row")
        #else
        Menu {
            Picker("Posters per row", selection: Binding(get: { layout.count }, set: { layout.select($0) })) {
                Text("Automatic").tag(0)
                ForEach(1...12, id: \.self) { count in
                    Text(String(count)).tag(count).accessibilityIdentifier("grid.\(layout.page).columns.\(count)")
                }
            }.pickerStyle(.inline)
        } label: { AppleBrowseControlLabel(.layout) }
            .labelStyle(.iconOnly)
            .accessibilityIdentifier("grid.\(layout.page).columns")
            .accessibilityValue(layout.count == 0 ? "Automatic" : String(layout.count))
        #endif
    }
}

#if os(iOS)
/// A single control vocabulary and ordering for every touch catalogue and library.
enum AppleBrowseControl {
    case filter, sort, layout, refresh, info
    var title: String {
        switch self {
        case .filter: "Filters"
        case .sort: "Sort"
        case .layout: "Posters per row"
        case .refresh: "Refresh"
        case .info: "Favorites and Watchlist explained"
        }
    }
    var symbol: String {
        switch self {
        case .filter: "line.3.horizontal.decrease"
        case .sort: "arrow.up.arrow.down"
        case .layout: "rectangle.grid.2x2"
        case .refresh: "arrow.clockwise"
        case .info: "info.circle"
        }
    }
}

struct AppleBrowseControlLabel: View {
    let control: AppleBrowseControl
    var active = false
    init(_ control: AppleBrowseControl, active: Bool = false) { self.control = control; self.active = active }
    var body: some View {
        Label(LocalizedStringKey(control.title), systemImage: control.symbol).labelStyle(.iconOnly)
            .overlay(alignment: .topTrailing) {
                if active { Circle().fill(AppleAccessTheme.action).frame(width: 5, height: 5).offset(x: 5, y: -3) }
            }
    }
}

struct AppleBrowseToolbar<Filters: View, Sort: View, Extras: View>: ToolbarContent {
    var layout: ApplePosterGridState?
    var refresh: (() -> Void)?
    var help: (() -> Void)?
    let filters: Filters
    let sort: Sort
    let extras: Extras
    init(layout: ApplePosterGridState? = nil, refresh: (() -> Void)? = nil, help: (() -> Void)? = nil,
         @ViewBuilder filters: () -> Filters, @ViewBuilder sort: () -> Sort, @ViewBuilder extras: () -> Extras) {
        self.layout = layout; self.refresh = refresh; self.help = help
        self.filters = filters(); self.sort = sort(); self.extras = extras()
    }
    var body: some ToolbarContent {
        ToolbarItemGroup(placement: .topBarTrailing) {
            filters.buttonStyle(.automatic)
            sort.buttonStyle(.automatic)
            if let layout { ApplePosterGridControl(layout: layout).buttonStyle(.automatic) }
            if let refresh {
                Button(action: refresh) { AppleBrowseControlLabel(.refresh) }.buttonStyle(.automatic).accessibilityIdentifier("browse.refresh")
            }
            if let help {
                Button(action: help) { AppleBrowseControlLabel(.info) }.buttonStyle(.automatic).accessibilityIdentifier("library.collectionHelp")
            }
            extras.buttonStyle(.automatic)
        }
    }
}
#endif

struct ApplePosterGridWidth: PreferenceKey {
    static var defaultValue: CGFloat = 0
    static func reduce(value: inout CGFloat, nextValue: () -> CGFloat) { value = nextValue() }
}

extension View {
    func observePosterGridWidth(_ width: Binding<CGFloat>) -> some View {
        background(GeometryReader { geometry in
            Color.clear.preference(key: ApplePosterGridWidth.self, value: geometry.size.width)
        }).onPreferenceChange(ApplePosterGridWidth.self) { width.wrappedValue = $0 }
    }
}
