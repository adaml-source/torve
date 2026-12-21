import SwiftUI

private extension PhoneTab {
    var destination: (tab: AppTab, icon: String) {
        switch self {
        case .home: (.home, "house.fill")
        case .channels: (.channels, "antenna.radiowaves.left.and.right")
        case .search: (.search, "magnifyingglass")
        case .browse: (.movies, "square.grid.2x2")
        case .library: (.watchlist, "books.vertical")
        }
    }
}

struct PhoneNavigationBar: View {
    let selection: AppTab
    let select: (AppTab) -> Void
    @AppStorage private var savedOrder: String
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @Environment(\.layoutDirection) private var direction
    @GestureState private var touch: Drag?
    @State private var lifting = false

    init(owner: String, selection: AppTab, select: @escaping (AppTab) -> Void) {
        _savedOrder = AppStorage(wrappedValue: "", "torve.phone.tabs.v1." + owner)
        self.selection = selection
        self.select = select
    }

    private struct Drag {
        let tab: PhoneTab
        let position: CGFloat
        let sliding: Bool
        var target: Int { Int(position.rounded()) }
    }
    private var drag: Drag? { lifting ? touch : nil }

    var body: some View {
        let tabs = PhoneTab.order(from: savedOrder)
        let preview = drag.map { $0.tab.moved(in: tabs, to: $0.target) } ?? tabs
        let active: PhoneTab = selection == .tvShows ? .browse : selection == .calendar ? .library : tabs.first { $0.destination.tab == selection } ?? .home
        GeometryReader { proxy in
            let width = max(1, proxy.size.width / CGFloat(tabs.count))
            let slide = !lifting && touch?.sliding == true ? touch : nil
            ZStack(alignment: .leading) {
                highlight(width: width, active: active)
                    .offset(x: offset(active, in: preview, width: width, slide: slide))
                    .animation(reduceMotion ? nil : .spring(duration: 0.44, bounce: 0.18), value: active)
                    .allowsHitTesting(false)
                ForEach(tabs, id: \.self) { tab in
                    let lifted = drag?.tab == tab
                    tabButton(tab, selected: tab == active, tabs: tabs, width: width)
                        .background { if lifted { Capsule().fill(.regularMaterial) } }
                        .scaleEffect(lifted && !reduceMotion ? 1.09 : 1)
                        .shadow(color: .black.opacity(lifted ? 0.22 : 0), radius: 5, y: 3)
                        .offset(x: offset(tab, in: preview, width: width), y: lifted && !reduceMotion ? -6 : 0)
                        .zIndex(lifted ? 1 : 0)
                }
            }
            .frame(maxWidth: .infinity, alignment: .leading)
            .animation(reduceMotion ? nil : .snappy(duration: 0.23), value: preview)
            .contentShape(Rectangle())
            .gesture(navigate(tabs, width: width))
            .simultaneousGesture(LongPressGesture(minimumDuration: 0.38, maximumDistance: 10)
                .onEnded { _ in lifting = true })
            .onChange(of: touch == nil) { _, ended in if ended { lifting = false } }
            .sensoryFeedback(.selection, trigger: drag?.target) { _, target in target != nil }
        }
        .frame(height: 44)
        .padding(.horizontal, 4).padding(.vertical, 6)
        .background(AppleAccessTheme.background.ignoresSafeArea(edges: .bottom))
        .overlay(alignment: .top) { Divider() }
        .accessibilityElement(children: .contain)
        .accessibilityIdentifier("phone.navigation")
    }

    // Animate the one shared highlight independently of the destination's content.
    private func highlight(width: CGFloat, active: PhoneTab) -> some View {
        Capsule().fill(AppleAccessTheme.action)
            .frame(width: 26, height: 2)
            .frame(width: width, height: 44, alignment: .top)
            .offset(y: -5)
            .keyframeAnimator(initialValue: CGFloat(1), trigger: active) { view, stretch in
                view.scaleEffect(x: reduceMotion ? 1 : stretch, y: reduceMotion ? 1 : 1 / sqrt(stretch))
            } keyframes: { _ in
                CubicKeyframe(1.30, duration: 0.14)
                CubicKeyframe(0.96, duration: 0.16)
                CubicKeyframe(1, duration: 0.12)
            }
    }

    private func offset(_ tab: PhoneTab, in tabs: [PhoneTab], width: CGFloat, slide: Drag? = nil) -> CGFloat {
        let lifted = drag.flatMap { $0.tab == tab ? $0.position : nil }
        let slot = slide?.position ?? lifted ?? CGFloat(tabs.firstIndex(of: tab) ?? 0)
        return slot * width * (direction == .rightToLeft ? -1 : 1)
    }

    private func tabButton(_ tab: PhoneTab, selected: Bool, tabs: [PhoneTab], width: CGFloat) -> some View {
        let index = tabs.firstIndex(of: tab) ?? 0
        return VStack(spacing: 4) {
            Image(systemName: tab.destination.icon).font(.system(size: 21, weight: selected ? .semibold : .regular))
            Text(LocalizedStringKey(tab == .channels ? "Live TV" : tab.rawValue))
                .font(.system(size: 10, weight: selected ? .semibold : .regular)).lineLimit(1).minimumScaleFactor(0.8)
        }
        .frame(width: width, height: 44).contentShape(Rectangle())
        .foregroundStyle(selected ? AppleAccessTheme.action : .secondary)
        .accessibilityElement(children: .ignore)
        .accessibilityLabel(LocalizedStringKey(tab == .channels ? "Live TV" : tab.rawValue))
        .accessibilityAddTraits(.isButton)
        .accessibilityAddTraits(selected ? .isSelected : [])
        .accessibilityIdentifier("tab." + tab.rawValue.lowercased())
        .accessibilityAction { select(tab.destination.tab) }
        .accessibilityAdjustableAction { change in
            save(tab.moved(in: tabs, to: index + (change == .increment ? 1 : -1)))
        }
    }

    // Keep the touch surface stationary even as the icons move underneath it.
    private func navigate(_ tabs: [PhoneTab], width: CGFloat) -> some Gesture {
        func position(_ event: DragGesture.Value) -> Drag {
            let rtl = direction == .rightToLeft
            let start = min(tabs.count - 1, max(0, Int(event.startLocation.x / width)))
            let index = rtl ? tabs.count - 1 - start : start
            let sliding = !lifting && abs(event.translation.width) > 10
            // Slide to the tab under the finger. A lifted icon keeps its grab point.
            let x = sliding ? event.location.x / width - 0.5 : CGFloat(start) + event.translation.width / width
            let last = CGFloat(tabs.count - 1)
            let slot = min(last, max(0, rtl ? last - x : x))
            return Drag(tab: tabs[index], position: slot, sliding: sliding)
        }
        return DragGesture(minimumDistance: 0)
            .updating($touch) { event, state, _ in state = position(event) }
            .onEnded { event in
                let end = position(event)
                guard abs(event.translation.height) < 70 else { return }
                if lifting {
                    save(end.tab.moved(in: tabs, to: end.target))
                } else {
                    select(tabs[end.target].destination.tab)
                }
            }
    }

    private func save(_ tabs: [PhoneTab]) {
        savedOrder = tabs.map(\.rawValue).joined(separator: ",")
    }
}
