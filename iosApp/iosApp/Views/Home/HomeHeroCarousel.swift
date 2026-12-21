import SwiftUI
import UIKit
import shared

/// Reuses the public trending shelves and the same title/rating artwork as Torve's hero.
struct HomeHeroCarousel: View {
    struct Discovery {
        let item: MediaItem
        let source: HomeSpotlight.Source
    }
    struct Playback {
        let entries: [ContinueWatchingEntry]
        let discoveries: [Discovery]
        let topInset: CGFloat
        var catalogue: [MediaItem] = []
        let selected: (String?) -> Void
    }
    private let playback: Playback?
    let items: [MediaItem]
    let open: (MediaItem) -> Void
    var identifierPrefix = "home"
    private let automaticallyAdvances: Bool
    @ObservedObject private var preferences = ApplePreferencesStore.shared
    @ObservedObject private var ratingConfiguration = ExtensionCardRatingsConfiguration.shared
    @StateObject private var presentation: HomeHeroPresentation
    @Environment(\.scenePhase) private var scenePhase
    @Environment(\.phoneTabActive) private var tabActive
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @Environment(\.verticalSizeClass) private var sizeClass
    @ScaledMetric(relativeTo: .largeTitle) private var portraitHeight: CGFloat = 308
    private var heroHeight: CGFloat {
        if let playback { return (sizeClass == .compact ? 320 : max(470, portraitHeight)) + playback.topInset }
        return sizeClass == .compact ? 222 : min(portraitHeight, 420)
    }
    @State private var page: String?
    @State private var settledID: String?
    @State private var refreshRevision = 0
    private struct Preparation: Equatable {
        let scope: String
        let revision: Int
        let items: [MediaItem]
    }
    @State private var lastInteraction = Date()
    @State private var lastDragAt: TimeInterval = -1
    @State private var isVisible = false

    init(items: [MediaItem], open: @escaping (MediaItem) -> Void, identifierPrefix: String = "home",
         presentation: HomeHeroPresentation? = nil, automaticallyAdvances: Bool = true, playback: Playback? = nil) {
        self.playback = playback
        self.items = items; self.open = open; self.identifierPrefix = identifierPrefix
        self.automaticallyAdvances = automaticallyAdvances
        _presentation = StateObject(wrappedValue: presentation ?? HomeHeroPresentation())
    }

    var body: some View {
        // Compute these once for the whole carousel, including all page dots.
        let presentationScope = HomeHeroPresentation.presentationScope
        let visibleItems = items.filter { presentation.value($0, scope: presentationScope)?.backdrop != nil }
        let entries = playback?.entries ?? []
        let ids = HomeSpotlight.order(queue: entries.map { $0.item.appleShelfID }, ready: visibleItems.map(\.appleShelfID))
        let titles = ids.map { id in
            entries.first { $0.item.appleShelfID == id }?.item.title ?? visibleItems.first { $0.appleShelfID == id }?.title ?? ""
        }
        let selectedID = [page, settledID].compactMap { $0 }.first(where: ids.contains) ?? ids.first ?? items.first?.appleShelfID
        let selected = ids.firstIndex(where: { $0 == selectedID }) ?? 0
        // Playback still uses the original entry, including its exact episode and position.
        var seen = Set<String>()
        let queueSeeds = entries.map { entry in
            AppleCatalogueDetail.shared.heroPresentation(seed: entry.item, matches: playback?.catalogue ?? [])
        }
        let seeds = (queueSeeds + items).filter { seen.insert($0.appleShelfID).inserted }
        let preparation = Preparation(scope: presentationScope, revision: refreshRevision, items: seeds)
        ZStack(alignment: .bottom) {
            if ids.isEmpty {
                ProgressView("Loading your catalogues…")
                    .frame(maxWidth: .infinity).frame(height: heroHeight)
            } else {
            ScrollView(.horizontal) {
                LazyHStack(spacing: 0) {
                    ForEach(ids, id: \.self) { id in
                        Group {
                            if let entry = entries.first(where: { $0.item.appleShelfID == id }) {
                                HomePlaybackHero(entry: entry, snapshot: presentation.value(entry.item, scope: presentationScope), paged: ids.count > 1, topInset: playback?.topInset ?? 0)
                            } else if let item = visibleItems.first(where: { $0.appleShelfID == id }) {
                                Button {
                                    guard ProcessInfo.processInfo.systemUptime - lastDragAt > 0.35 else { return }
                                    open(presentation.value(item, scope: presentationScope)?.item ?? item)
                                } label: {
                                    HomeHeroSlide(seed: item, snapshot: presentation.value(item, scope: presentationScope),
                                        height: heroHeight, source: playback?.discoveries.first { $0.item.appleShelfID == id }?.source)
                                        .contentShape(Rectangle())
                                }.buttonStyle(.plain)
                                    .accessibilityIdentifier(id == selectedID ? "\(identifierPrefix).hero" : "\(identifierPrefix).hero.page.\(id)")
                                    .accessibilityLabel(item.title)
                                    .accessibilityHint("Open details")
                            }
                        }
                        .containerRelativeFrame(.horizontal).id(id)
                        .accessibilityHidden(id != selectedID)
                    }
                }.scrollTargetLayout()
                    .background(HeroScrollActivity {
                        lastDragAt = ProcessInfo.processInfo.systemUptime; lastInteraction = Date()
                    })
            }.scrollTargetBehavior(.paging).scrollPosition(id: $page).scrollIndicators(.hidden)
                .frame(height: heroHeight)
                .accessibilityIdentifier("\(identifierPrefix).carousel")
            }
            if ids.count > 1 {
                PhonePageIndicator(ids: ids, titles: titles, selected: selected,
                                   identifier: identifierPrefix + ".carousel") { id in
                    lastInteraction = Date()
                    page = id
                }
            }
        }
        .onAppear { isVisible = true; lastInteraction = Date() }
        .onDisappear { isVisible = false }
        .onChange(of: selectedID, initial: true) { _, id in
            playback?.selected(id)
            settledID = id
            lastInteraction = Date()
            presentation.select(id)
        }
        .onChange(of: ids) { old, next in
            let previous = page ?? settledID
            // Resume takes precedence if private history arrives after the catalogue.
            let newResume = !entries.isEmpty && old.first != next.first
            page = newResume ? next.first : (previous.flatMap { next.contains($0) ? $0 : nil } ?? next.first)
            settledID = page
            lastInteraction = Date()
        }
        .task(id: tabActive ? preparation : nil) {
            guard tabActive else { return }
            await presentation.prepare(seeds, scope: presentationScope, language: preferences.state.appLanguage.code,
                selected: selectedID)
        }
        .onReceive(NotificationCenter.default.publisher(for: AppleArtworkCache.retryNotification)) { _ in
            presentation.retryPreparation(); refreshRevision += 1
        }
        #if DEBUG
        .overlay(alignment: .topLeading) {
            if AppleHomeCarouselTrace.enabled {
                Text(presentation.reviewState).font(.system(size: 7)).foregroundStyle(.white)
                    .accessibilityIdentifier("home.carousel.reviewState").allowsHitTesting(false)
            }
        }
        #endif
        .task(id: tabActive && scenePhase == .active ? ids : []) {
            guard automaticallyAdvances, tabActive, scenePhase == .active, ids.count > 1 else { return }
            let interval: TimeInterval = playback == nil ? 8 : 12
            while !Task.isCancelled {
                do { try await Task.sleep(for: .seconds(interval)) } catch { return }
                guard isVisible, !reduceMotion, !UIAccessibility.isVoiceOverRunning,
                      Date().timeIntervalSince(lastInteraction) >= interval else { continue }
                let current = ids.firstIndex(where: { $0 == (page ?? settledID) }) ?? 0
                withAnimation(.easeInOut(duration: 0.5)) { page = ids[(current + 1) % ids.count] }
            }
        }
    }
}

/// Observe the native horizontal pan without claiming vertical drags from Home.
private struct HeroScrollActivity: UIViewRepresentable {
    let interaction: () -> Void
    func makeUIView(context: Context) -> Observer { let view = Observer(); view.isUserInteractionEnabled = false; return view }
    func updateUIView(_ view: Observer, context: Context) { view.interaction = interaction }
    static func dismantleUIView(_ view: Observer, coordinator: ()) { view.detach() }
    final class Observer: UIView {
        var interaction: (() -> Void)?
        private weak var scroll: UIScrollView?
        override func didMoveToWindow() {
            super.didMoveToWindow()
            if window == nil { detach(); return }
            DispatchQueue.main.async { [weak self] in self?.attach() }
        }
        private func attach() {
            var ancestor = superview
            while let view = ancestor {
                if let found = view as? UIScrollView {
                    guard scroll !== found else { return }
                    detach(); scroll = found
                    found.panGestureRecognizer.addTarget(self, action: #selector(changed(_:)))
                    return
                }
                ancestor = view.superview
            }
        }
        func detach() { scroll?.panGestureRecognizer.removeTarget(self, action: #selector(changed(_:))); scroll = nil }
        @objc private func changed(_ gesture: UIPanGestureRecognizer) { interaction?() }
    }
}


/// Only the lower edge dissolves into the viewer's background. Keep artwork
/// opaque behind the status bar and fade the image independently of the controls.
struct PhoneHeroArtwork: ViewModifier {
    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    func body(content: Content) -> some View {
        let factor: CGFloat = reduceMotion ? 0 : 0.34
        content
            .visualEffect { image, geometry in
                let y = geometry.frame(in: .scrollView(axis: .vertical)).minY
                let travel = min(max(-y, 0), geometry.size.height)
                return image.offset(y: travel * factor)
            }
            .clipped()
            .overlay(LinearGradient(stops: [
                .init(color: .clear, location: 0.24),
                .init(color: .black.opacity(0.46), location: 0.52),
                .init(color: .black.opacity(0.92), location: 0.89)
            ], startPoint: .top, endPoint: .bottom))
            .overlay(LinearGradient(colors: [.black.opacity(0.48), .clear],
                                    startPoint: .bottomLeading, endPoint: .trailing))
            .mask(LinearGradient(stops: [
                .init(color: .white, location: 0.65),
                .init(color: .white.opacity(0.65), location: 0.82),
                .init(color: .clear, location: 1)
            ], startPoint: .top, endPoint: .bottom))
            .scrollTransition(.interactive, axis: .horizontal) { image, phase in
                image.opacity(phase.isIdentity ? 1 : 0.38)
            }
            .allowsHitTesting(false)
    }
}

struct PhonePageIndicator: View {
    let ids: [String]
    let titles: [String]
    let selected: Int
    let identifier: String
    let select: (String) -> Void
    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    var body: some View {
        HStack(spacing: 0) {
            ForEach(ids.indices, id: \.self) { index in
                Button {
                    withAnimation(reduceMotion ? nil : .easeInOut(duration: 0.32)) { select(ids[index]) }
                } label: {
                    Capsule()
                        .fill(index == selected ? AppleAccessTheme.accent : Color.primary.opacity(0.35))
                        .frame(width: index == selected ? 20 : 6, height: 5)
                        .frame(maxWidth: 40, minHeight: 44).contentShape(Rectangle())
                }.buttonStyle(.plain)
                    .accessibilityLabel("Featured title \(index + 1) of \(ids.count): \(titles[index])")
                    .accessibilityIdentifier("\(identifier).page.\(index)")
                    .accessibilityAddTraits(index == selected ? [.isSelected] : [])
            }
        }.accessibilityElement(children: .contain)
    }
}
