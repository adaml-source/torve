import SwiftUI
import shared

private struct ReplayPersonalBackground: ViewModifier {
    func body(content: Content) -> some View {
        #if os(iOS)
        content.frame(maxWidth: .infinity, maxHeight: .infinity).applePersonalBackground()
        #else
        content.background(AppleAccessTheme.background)
        #endif
    }
}

struct AppleReplaySelection: Identifiable { let id: String }
struct WebReplayPlayback: Identifiable {
    let id = UUID()
    let url: String
    let title: String
    let token: String
}

struct AppleWebReplayCard: View {
    let event: ReplayEvent
    var width: CGFloat? = nil
    let open: () -> Void
    var body: some View {
        Button(action: open) {
            VStack(alignment: .leading, spacing: 8) {
                let badges = ReplayPresentation.shared.badges(event: event, game: nil)
                let title = ReplayPresentation.shared.title(event: event, game: nil)
                AppleWebReplayArtwork(event: event, badges: badges, title: title)
                if badges.count != 2 && ReplayVisuals.shared.fight(event: event, bout: nil) == nil {
                    Text(title).font(AppleTypography.subheadline.weight(.medium)).lineLimit(2).multilineTextAlignment(.leading)
                        #if os(tvOS)
                        .padding(.horizontal, 12)
                        #endif
                }
                Text([ReplayPresentation.shared.competition(event: event), ReplayDate.label(event.date)].filter { !$0.isEmpty }.joined(separator: " · "))
                    .font(AppleTypography.caption).foregroundStyle(.secondary).lineLimit(1)
                    #if os(tvOS)
                    .padding(.horizontal, 12).padding(.bottom, 12)
                    #endif
            }.frame(width: width, alignment: .leading).foregroundStyle(AppleAccessTheme.text)
        }
        #if os(tvOS)
        .buttonStyle(TVLibraryTileStyle())
        .fixedSize(horizontal: false, vertical: true)
        #else
        .buttonStyle(.plain)
        #endif
        .accessibilityIdentifier("replays.event.\(event.id)")
    }
}
private struct CollegeReplayLabel<Content: View>: View {
    let event: ReplayEvent
    let game: String?
    let original: String
    @ViewBuilder let content: (String) -> Content
    @State private var ranked: (String, String)?
    private var identity: String { event.id + "|" + event.date + "|" + (game ?? original) }
    var body: some View {
        content(ranked?.0 == identity ? (ranked?.1 ?? original) : original)
            .task(id: identity) {
                guard ReplayPresentation.shared.competition(event: event).hasPrefix("NCAA ") else { return }
                let key = identity
                if let title = try? await AppleViewModels.shared.webReplays().rankedTitle(event: event, game: game),
                   !Task.isCancelled, !title.isEmpty {
                    ranked = (key, title)
                }
            }
    }
}

// Decode and crop once for the card, hero and individual bout. No event thumbnails.
private actor ReplayPortraitStore {
    static let shared = ReplayPortraitStore()
    private let cache = NSCache<NSURL, AppleArtworkBitmap>()
    private init() { cache.totalCostLimit = 12 * 1024 * 1024 }

    func portrait(_ url: URL) async -> AppleArtworkBitmap? {
        if let item = cache.object(forKey: url as NSURL), item.expiresAt > Date() { return item }
        guard let source = try? await AppleArtworkCache.shared.image(for: url, maxPixelSize: 720),
              !Task.isCancelled else { return nil }
        let image = source.image
        let w = image.width, h = image.height
        guard w > 1, h > 1, w <= 1440, h <= 1440,
              let context = CGContext(data: nil, width: w, height: h, bitsPerComponent: 8, bytesPerRow: w * 4,
                                      space: CGColorSpaceCreateDeviceRGB(),
                                      bitmapInfo: CGImageAlphaInfo.premultipliedLast.rawValue | CGBitmapInfo.byteOrder32Big.rawValue),
              let memory = context.data else { return nil }
        context.draw(image, in: CGRect(x: 0, y: 0, width: w, height: h))
        let p = memory.assumingMemoryBound(to: UInt8.self)
        let grey = url.host == "content.premierboxingchampions.com"
        if grey || url.host == "queensberry.co.uk" {
            // Only remove the outside studio matte. Protect similarly coloured clothing.
            var seen = [Bool](repeating: false, count: w*h)
            var stack = [Int]()
            func visit(_ i: Int) {
                if seen[i] { return }
                seen[i] = true
                let base = i*4, row = i/w*w*4
                let r = grey ? Int(p[row]) : 24
                let g = grey ? Int(p[row+1]) : 50
                let b = grey ? Int(p[row+2]) : 70
                if p[base+3] != 0 && max(abs(Int(p[base])-r), abs(Int(p[base+1])-g),
                                          abs(Int(p[base+2])-b)) >= (grey ? 10 : 30) { return }
                p[base+3] = 0
                stack.append(i)
            }
            for x in 0..<w { visit(x); visit((h-1)*w+x) }
            for y in 0..<h { visit(y*w); visit(y*w+w-1) }
            while let i = stack.popLast() {
                if i%w != 0 { visit(i-1) }
                if i%w != w-1 { visit(i+1) }
                if i >= w { visit(i-w) }
                if i < w*(h-1) { visit(i+w) }
            }
            for i in 0..<(w*h) where p[4*i+3] == 0 { p[4*i] = 0; p[4*i+1] = 0; p[4*i+2] = 0 }
        }
        guard [0, w-1, (h-1)*w, w*h-1].contains(where: { p[$0*4+3] < 230 }) else { return nil }
        var x0 = w, y0 = h, x1 = -1, y1 = -1
        for i in 0..<(w*h) where p[4*i+3] > 20 {
            let x = i%w, y = i/w
            x0 = min(x0, x); x1 = max(x1, x); y0 = min(y0, y); y1 = max(y1, y)
        }
        let width = x1-x0+1, height = min(y1-y0+1, width*5/4)
        guard width > 1, height > 1,
              let cutout = context.makeImage()?.cropping(to: CGRect(x: x0, y: y0, width: width, height: height)) else { return nil }
        let item = AppleArtworkBitmap(cutout, expiresAt: source.expiresAt)
        cache.setObject(item, forKey: url as NSURL, cost: item.cost)
        return item
    }
}

private struct ReplayPortrait: View {
    let address: String
    @State private var bitmap: AppleArtworkBitmap?
    var body: some View {
        Color.clear.overlay(alignment: .bottom) {
            if let bitmap {
                Image(decorative: bitmap.image, scale: 1)
                    .resizable().scaledToFit()
                    .mask(LinearGradient(stops: [.init(color: .black, location: 0.72), .init(color: .clear, location: 1)],
                                         startPoint: .top, endPoint: .bottom))
            }
        }.task(id: address) {
            bitmap = nil
            guard let url = URL(string: address), url.scheme == "https" else { return }
            let result = await ReplayPortraitStore.shared.portrait(url)
            if !Task.isCancelled { bitmap = result }
        }.accessibilityHidden(true)
    }
}

private struct ReplayFighters: View {
    let fight: ReplayFight
    var hero = false
    var body: some View {
        GeometryReader { area in
            let size = area.size
            HStack(spacing: 0) {
                ForEach(0..<2, id: \.self) { i in
                    ZStack(alignment: .bottom) {
                        ReplayPortrait(address: fight.pictures[i])
                            .padding(.bottom, hero ? 0 : size.height * 0.14)
                        if !hero {
                            Text(fight.names[i]).font(.system(size: max(11, size.width * 0.058), weight: .semibold))
                                .lineLimit(2).minimumScaleFactor(0.82).multilineTextAlignment(.center)
                                .shadow(color: .black, radius: 3)
                                .frame(width: size.width * 0.47, height: size.height * 0.3)
                        }
                    }.frame(width: size.width * 0.5)
                }
            }.overlay {
                if !hero { Text("VS.").font(.system(size: size.width * 0.046, weight: .bold)).shadow(radius: 3) }
            }
        }.foregroundStyle(.white).accessibilityElement(children: .ignore)
            .accessibilityLabel(fight.names.joined(separator: " vs "))
    }
}

private struct ReplayEventImage: View {
    let event: ReplayEvent
    let bout: String?
    var body: some View {
        let series = ReplayPresentation.shared.competition(event: event)
        GeometryReader { geo in
            let size = geo.size
            ZStack {
                Image("replay_" + ReplayPresentation.shared.art(event: event))
                    .resizable().scaledToFill().frame(width: size.width, height: size.height).clipped()
                if let fight = ReplayVisuals.shared.fight(event: event, bout: bout) {
                    Color.black.opacity(0.56)
                    ReplayFighters(fight: fight).padding(.top, 4)
                } else if ["Formula 1", "Formula 2", "MotoGP"].contains(series) {
                    Color.black.opacity(0.63)
                    let track = ReplayVisuals.shared.circuit(event: event)
                    HStack(spacing: 4) {
                        VStack(alignment: track == nil ? .center : .leading, spacing: size.height * 0.025) {
                            Image(series == "MotoGP" ? "replay_league_moto" : series == "Formula 2" ? "replay_league_f2" : "replay_league_f1")
                                .resizable().scaledToFit().frame(height: size.height * 0.2)
                            if let label = ReplayPresentation.shared.raceSession(event: event, game: bout) {
                                AppleUIText(label).fontWeight(.semibold).foregroundStyle(AppleAccessTheme.accent)
                            }
                            if let track {
                                AppleUIText(track.country).fontWeight(.semibold)
                                Text(track.name).font(.system(size: max(10, size.height * 0.10))).foregroundStyle(.secondary)
                            }
                        }.font(.system(size: max(11, size.height * 0.12))).lineLimit(2).minimumScaleFactor(0.8)
                        if let track {
                            Image(track.outline).resizable().scaledToFit().frame(width: size.width * 0.38)
                        }
                    }.foregroundStyle(.white).padding(.horizontal, size.width*0.05)
                } else if bout == nil && series == "NFL" {
                    Color.black.opacity(0.52)
                    VStack(spacing: size.height * 0.045) {
                        let label = ReplayPresentation.shared.title(event: event, game: nil)
                        Image("replay_league_nfl").resizable().scaledToFit()
                            .frame(height: size.height * (label == series ? 0.74 : 0.52))
                        if label != series {
                            Text(label).font(.system(size: max(11, size.height * 0.13), weight: .semibold))
                                .lineLimit(1).minimumScaleFactor(0.7).foregroundStyle(.white)
                        }
                    }.padding(.horizontal, size.width * 0.04)
                } else if bout == nil && (series == "EuroLeague" || series.hasPrefix("NCAA ")) {
                    Color.black.opacity(0.58)
                    Image(series == "EuroLeague" ? "replay_league_euro" : "replay_league_ncaa")
                        .resizable().scaledToFit().frame(width: size.width * 0.72, height: size.height * 0.68)
                }
            }.frame(width: size.width, height: size.height)
        }
    }
}

private struct AppleWebReplayArtwork: View {
    let event: ReplayEvent
    let badges: [String]
    let title: String
    var body: some View {
        Color.clear.aspectRatio(16 / 9, contentMode: .fit).overlay {
            if badges.count == 2 {
                CollegeReplayLabel(event: event, game: nil, original: title) { text in
                    ReplayCrestCard(urls: badges, title: text)
                }
            } else {
                ReplayEventImage(event: event, bout: nil)
            }
        }.background(AppleAccessTheme.surface).clipShape(RoundedRectangle(cornerRadius: 14))
    }
}

struct AppleWebReplayRail: View {
    @ObservedObject var store: AppleWebReplayStore
    let title: String
    let browse: () -> Void
    let configure: () -> Void
    let open: (ReplayEvent) -> Void
    #if os(tvOS)
    var focusBinding: FocusState<String?>.Binding? = nil
    var moveAbove: ((String) -> Void)? = nil
    var moveBelow: (() -> Void)? = nil
    @State private var lastReplayFocus: String?
    private let width: CGFloat = 300
    private let inset: CGFloat = 0
    #else
    private let width: CGFloat = 240
    private let inset: CGFloat = 16
    #endif
    var body: some View {
        if store.state?.enabled == true {
            VStack(alignment: .leading, spacing: 14) {
                HStack(spacing: 12) {
                    #if os(tvOS)
                    RoundedRectangle(cornerRadius: 2).fill(AppleAccessTheme.accent).frame(width: 3, height: 24).accessibilityHidden(true)
                    #endif
                    Text(LocalizedStringKey(title)).font(AppleTypography.title3.weight(.semibold))
                    Spacer()
                    Button(action: configure) { Image(systemName: "gearshape") }.accessibilityLabel("Manage replay websites")
                        .accessibilityIdentifier("replays.configure")
                        #if os(tvOS)
                        .modifier(WebReplayFocus(binding: focusBinding, id: "webreplays.configure", move: { moveFromHeader($0, from: "webreplays.configure") }))
                        #endif
                    #if !os(tvOS)
                    Button(action: browse) { PhoneShelfAction() }.accessibilityIdentifier("replays.seeAll")
                    #endif
                }.padding(.horizontal, inset)
                if let state = store.state, !state.events.isEmpty {
                    ScrollView(.horizontal, showsIndicators: false) {
                        LazyHStack(alignment: .top, spacing: 16) {
                            ForEach(Array(state.events.prefix(20)), id: \.id) { event in
                                AppleWebReplayCard(event: event, width: width) { open(event) }
                                    #if os(tvOS)
                                    .modifier(WebReplayFocus(binding: focusBinding, id: "webreplays.\(event.id)"))
                                    .onMoveCommand { direction in
                                        if direction == .up {
                                            lastReplayFocus = "webreplays.\(event.id)"
                                            focusBinding?.wrappedValue = "webreplays.configure"
                                        } else if direction == .down { moveBelow?() }
                                    }
                                    #endif
                            }
                            #if os(tvOS)
                            if let focusBinding {
                                TVSeeAllCard(title: title, width: width, height: width * 9 / 16 + 108,
                                    focus: focusBinding, focusID: "webreplays.browse", action: browse)
                                    .onMoveCommand { direction in
                                        if direction == .up { lastReplayFocus = "webreplays.browse"; focusBinding.wrappedValue = "webreplays.configure" }
                                        else if direction == .down { moveBelow?() }
                                    }
                            }
                            #endif
                        }.padding(.horizontal, inset).padding(.vertical, 10)
                    }.scrollClipDisabled()
                }
                if store.state?.loading == true { HStack { ProgressView(); Text("Checking replay websites…").font(AppleTypography.caption).foregroundStyle(.secondary) }.padding(.horizontal, inset) }
                if store.state?.websites.isEmpty == true {
                    Button("Add your first replay website", action: configure).padding(.horizontal, inset)
                } else if store.state?.events.isEmpty == true, store.state?.loading != true {
                    Text("No replays are available yet. Open Websites to browse or manage your sources.")
                        .font(AppleTypography.callout).foregroundStyle(.secondary).padding(.horizontal, inset)
                }
            }.accessibilityIdentifier("home.webReplays")
        }
    }
    #if os(tvOS)
    private func moveFromHeader(_ direction: MoveCommandDirection, from id: String) {
        if direction == .up { moveAbove?(id) }
        else if direction == .down {
            let ids = (store.state?.events ?? []).prefix(20).map { "webreplays.\($0.id)" } + ["webreplays.browse"]
            if let target = lastReplayFocus.flatMap({ ids.contains($0) ? $0 : nil }) ?? ids.first {
                focusBinding?.wrappedValue = target
            } else { moveBelow?() }
        }
    }
    #endif
}

struct AppleWebReplayBrowser: View {
    @StateObject private var store = AppleWebReplayStore()
    @Environment(\.dismiss) private var dismiss
    @State private var query = ""
    @State private var website = ""
    @State private var sport = ""
    @State private var selection: AppleReplaySelection?
    var configure: () -> Void
    var open: ((ReplayEvent) -> Void)? = nil
    private var events: [ReplayEvent] {
        (store.state?.events ?? []).filter {
            (website.isEmpty || $0.websiteId == website) && (sport.isEmpty || $0.sport == sport) &&
            (query.isEmpty || $0.title.localizedCaseInsensitiveContains(query) || $0.competition.localizedCaseInsensitiveContains(query))
        }
    }
    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 20) {
                #if os(tvOS)
                HStack { Button { dismiss() } label: { Label("Back", systemImage: "chevron.left") }.accessibilityIdentifier("replays.back"); Text("Sports Replays").font(AppleTypography.title2); Spacer() }
                #endif
                HStack { TextField("Search teams, races or events", text: $query).appleTVTextEntry("Search teams, races or events", text: $query); Button(action: configure) { Image(systemName: "gearshape") }.accessibilityLabel("Manage replay websites") }
                HStack {
                    #if os(tvOS)
                    TVValuePicker(title: "Website", identifier: "replays.website", selection: $website,
                        options: [("", "All websites")] + (store.state?.websites ?? []).map { ($0.id, $0.name) })
                    TVValuePicker(title: "Sport", identifier: "replays.sport", selection: $sport,
                        options: [("", "All sports")] + Array(Set((store.state?.events ?? []).map(\.sport))).sorted().map { ($0, $0) })
                    #else
                    Picker("Website", selection: $website) {
                        Text("All websites").tag("")
                        ForEach(store.state?.websites ?? [], id: \.id) { Text($0.name).tag($0.id) }
                    }
                    Picker("Sport", selection: $sport) {
                        Text("All sports").tag("")
                        ForEach(Array(Set((store.state?.events ?? []).map(\.sport))).sorted(), id: \.self) { Text($0).tag($0) }
                    }
                    #endif
                }
                #if os(iOS)
                .pickerStyle(.menu)
                #endif
                if store.state?.enabled != true {
                    Button("Enable Sports Replays in settings", action: configure)
                } else {
                    LazyVGrid(columns: [GridItem(.adaptive(minimum: minimumWidth), spacing: 20)], alignment: .leading, spacing: 24) {
                        ForEach(events, id: \.id) { event in
                            AppleWebReplayCard(event: event) {
                                if let open { open(event) } else { selection = AppleReplaySelection(id: event.id) }
                            }
                        }
                    }
                    if store.state?.loading == true { ProgressView("Checking replay websites…") }
                    if store.state?.error != nil {
                        Text("Some websites need a browser. Your available replays stay here while you refresh.").font(AppleTypography.callout).foregroundStyle(.secondary)
                        Button("Try again") { store.catalogue.reload() }
                    }
                    if events.isEmpty && store.state?.loading != true {
                        Text("No matching replays. Try another filter or add a website.").foregroundStyle(.secondary)
                    }
                    if store.state?.hasMore == true && store.state?.loading != true {
                        Button("Load more replays") { store.catalogue.loadMore() }.frame(maxWidth: .infinity, minHeight: 44)
                            .accessibilityIdentifier("replays.loadMore")
                    }
                }
            }.padding(contentPadding).padding(.bottom, 32)
        }.modifier(ReplayPersonalBackground()).foregroundStyle(AppleAccessTheme.text)
            .refreshable { store.catalogue.reload() }
            .fullScreenCover(item: $selection) { selected in AppleWebReplayDetail(id: selected.id) }
            .onChange(of: store.state?.owner) { _, _ in query = ""; website = ""; sport = ""; selection = nil }
            #if os(tvOS)
            .tvRetainedPlayback()
            .onExitCommand { dismiss() }
            #endif
    }
    private var minimumWidth: CGFloat {
        #if os(tvOS)
        return 260
        #else
        return 160
        #endif
    }
    private var contentPadding: CGFloat {
        #if os(tvOS)
        return TVLayout.pageInset
        #else
        return 16
        #endif
    }
}

private enum ReplayDate {
    static func label(_ raw: String) -> String {
        let parser = DateFormatter()
        parser.locale = Locale(identifier: "en_US_POSIX")
        parser.dateFormat = "yyyy-MM-dd"
        guard let date = parser.date(from: raw) else { return raw }
        return date.formatted(date: .abbreviated, time: .omitted)
    }
}

private struct ReplayButtonStyle: ButtonStyle {
    var primary = false
    var quiet = false
    @Environment(\.isFocused) private var focused
    @Environment(\.isEnabled) private var enabled
    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    func makeBody(configuration: Configuration) -> some View {
        let active = focused || configuration.isPressed
        let accent = Color(red: 1, green: 0.81, blue: 0.38)
        #if os(tvOS)
        let height: CGFloat = quiet ? 64 : 78
        let pad: CGFloat = quiet ? 14 : 34
        let font = Font.system(size: 30, weight: .semibold)
        #else
        let height: CGFloat = 48
        let pad: CGFloat = quiet ? 8 : 16
        let font = Font.headline
        #endif
        return configuration.label
            .font(font)
            .foregroundStyle(active || primary ? Color.black : Color.white)
            .padding(.horizontal, pad).padding(.vertical, 6)
            .frame(minHeight: height)
            .background(active ? Color.white : primary ? accent : Color.white.opacity(quiet ? 0 : 0.135), in: Capsule())
            .contentShape(Capsule())
            .opacity(enabled ? 1 : 0.6)
            .scaleEffect(focused && !reduceMotion ? 1.04 : 1)
    }
}

private struct ReplayBadgePair<Fallback: View>: View {
    let urls: [String]
    let title: String
    var card = false
    @ViewBuilder let fallback: () -> Fallback
    @State private var loaded: Set<String> = []
    var body: some View {
        let ready = urls.count == 2 && urls.allSatisfy(loaded.contains)
        ZStack {
            if !ready { fallback() }
            GeometryReader { geo in
                let side = card ? geo.size.height * 0.51 : geo.size.width * 0.56
                let names = title.components(separatedBy: " vs ")
                if card {
                    Text("VS.").font(.system(size: geo.size.width * 0.056, weight: .semibold))
                        .foregroundStyle(Color.white.opacity(0.84))
                        .position(x: geo.size.width / 2, y: geo.size.height * 0.355)
                }
                ForEach(Array(urls.enumerated()), id: \.element) { index, url in
                    let center = geo.size.width * (index == 0 ? 0.25 : 0.75)
                    if card && names.indices.contains(index) {
                        Text(verbatim: names[index])
                            .font(.system(size: max(12, geo.size.width * 0.061), weight: .semibold))
                            .foregroundStyle(Color.white).multilineTextAlignment(.center)
                            .lineLimit(2).minimumScaleFactor(0.76)
                            .frame(width: geo.size.width * 0.46, height: geo.size.height * 0.32)
                            .position(x: center, y: geo.size.height * 0.79)
                    }
                    AppleCachedImage(url: URL(string: url), maxPixelSize: 500) { image in
                        image.resizable().scaledToFit()
                            .onAppear { loaded.insert(url) }
                    } placeholder: { Color.clear }
                        .frame(width: side, height: side)
                        .rotationEffect(.degrees(card ? 0 : (index == 0 ? -2 : 2)))
                        .shadow(color: .black.opacity(0.6), radius: side * 0.035, x: -side * 0.016, y: side * 0.04)
                        .position(x: card ? center : (index == 0 ? side / 2 : geo.size.width - side / 2),
                                  y: card ? geo.size.height * 0.355 : (index == 0 ? side / 2 : geo.size.height - side / 2))
                }
            }.opacity(ready ? 1 : 0)
        }.accessibilityElement(children: .ignore).accessibilityLabel(Text(title))
    }
}

private struct ReplayCrestCard: View {
    let urls: [String]
    let title: String
    private func tint(_ url: String) -> Color {
        let rgb = Int(ReplayPresentation.shared.crestColor(url: url))
        return Color(red: Double(rgb >> 16) / 255, green: Double((rgb >> 8) & 255) / 255,
                     blue: Double(rgb & 255) / 255).opacity(0.38)
    }
    var body: some View {
        GeometryReader { area in
            LinearGradient(colors: urls.map(tint), startPoint: .leading, endPoint: .trailing)
                .background(Color(red: 0.06, green: 0.07, blue: 0.10))
                .overlay {
                    ReplayBadgePair(urls: urls, title: title, card: true) {
                        Text(title).lineLimit(3).minimumScaleFactor(0.63).multilineTextAlignment(.center)
                            .foregroundStyle(Color.white).padding(.horizontal, 12)
                    }.frame(width: area.size.width, height: area.size.height).id(urls)
                }
        }
    }
}

private struct ReplayMatchTile: View {
    let title: String
    let badges: [String]
    let width: CGFloat
    var active = false
    let event: ReplayEvent
    var bout: String? = nil
    var date: String = ""
    @Environment(\.isFocused) private var focused
    var body: some View {
        VStack(alignment: .leading, spacing: 10) {
            ZStack {
                Color.white.opacity(0.08)
                if badges.count == 2 {
                    CollegeReplayLabel(event: event, game: bout, original: title) { text in
                        ReplayCrestCard(urls: badges, title: text)
                    }
                } else if bout == nil || ReplayVisuals.shared.fight(event: event, bout: bout) != nil ||
                            ReplayPresentation.shared.raceSession(event: event, game: bout) != nil {
                    ReplayEventImage(event: event, bout: bout)
                } else { Text(title).padding(12).lineLimit(2) }
            }
            .frame(width: width, height: width * 0.53)
            .clipShape(RoundedRectangle(cornerRadius: 16))
            .overlay(RoundedRectangle(cornerRadius: 16).stroke(focused ? Color.white : active ? AppleAccessTheme.accent : .clear,
                                                                lineWidth: focused ? 5 : 2))
            if badges.count != 2 && bout == nil && ReplayVisuals.shared.fight(event: event, bout: nil) == nil {
                Text(title).lineLimit(2).minimumScaleFactor(0.82).multilineTextAlignment(.leading)
                    .font(AppleTypography.callout).foregroundStyle(Color.white)
            }
            if active || !date.isEmpty {
                HStack(spacing: 8) {
                    if active { Image(systemName: "checkmark") }
                    if !date.isEmpty { Text(ReplayDate.label(date)) }
                }.font(AppleTypography.caption).foregroundStyle(active ? AppleAccessTheme.accent : Color.secondary)
            }
        }.frame(width: width, alignment: .leading)
    }
}

struct AppleWebReplayDetail: View {
    let id: String
    var openRelated: ((String) -> Void)? = nil
    var play: ((String, String, String) -> Void)? = nil
    @StateObject private var store = AppleWebReplayStore()
    @ObservedObject private var downloads = AppleReplayDownloads.shared
    @State private var downloading: String?
    @State private var downloadIssue: String?
    @Environment(\.dismiss) private var dismiss
    @Environment(\.openURL) private var openURL
    @State private var event: ReplayEvent?
    @State private var sources: [ReplaySourceOption] = []
    @State private var error: String?
    @State private var loading = false
    @State private var resolving: String?
    @State private var playback: WebReplayPlayback?
    @State private var showAccess = false
    @State private var action: Task<Void, Never>?
    @State private var viewOwner = ""
    @State private var sourcesLoadedAt: Date?
    @State private var resumePosition: Int64 = 0
    private enum Drawer { case more, sources, highlights, website }
    @State private var drawer: Drawer?
    #if os(iOS)
    @State private var choosingFromMore = false
    @State private var showMenuAccess = false
    #endif
    @State private var selectedGame: String?
    @State private var selectedSource: String?
    @State private var relatedSelection: AppleReplaySelection?
    @State private var resumeDuration: Int64 = 0
    @State private var bookmarkFor: String?
    @State private var returnFocus = "play"
    @State private var games: [ReplayGame] = []
    @FocusState private var focus: String?
    @Environment(\.dynamicTypeSize) private var typeSize
    private var game: ReplayGame? { games.first { $0.mediaId == selectedGame } ?? games.first }
    private var option: ReplaySourceOption? {
        game?.options.first { $0.id == selectedSource } ?? game?.options.first
    }
    private var busy: Bool { resolving != nil || downloading != nil || loading }
    private var currentTitle: String {
        guard let event else { return "" }
        if let fight = ReplayVisuals.shared.fight(event: event, bout: game?.name) {
            return fight.names.joined(separator: " vs ")
        }
        if let session = ReplayPresentation.shared.raceSession(event: event, game: game?.name) {
            let track = ReplayVisuals.shared.circuit(event: event)?.name
            return [track, session].compactMap { $0 }.joined(separator: " · ")
        }
        return game?.label ?? ReplayPresentation.shared.title(event: event, game: nil)
    }
    private var accent: Color { Color(red: 1, green: 0.81, blue: 0.38) }
    private var ink: Color { Color(red: 0.043, green: 0.051, blue: 0.071) }
    private var hasResume: Bool { resumePosition > 0 && bookmarkFor == game?.mediaId }

    var body: some View {
        GeometryReader { area in
            ZStack(alignment: .trailing) {
                ink.ignoresSafeArea()
                ScrollView {
                    if let event, viewOwner == AppleViewModels.shared.nativeFeatures().owner() {
                        page(event, width: area.size.width, height: area.size.height)
                    } else if loading || error == nil {
                        ProgressView("Finding playback sources…").padding(48)
                    } else {
                        VStack(spacing: 24) {
                            if let error { AppleUIText(error) }
                            Button("Retry", action: refresh)
                            Button("Back") { dismiss() }
                        }.padding(40)
                    }
                }
                .disabled(drawer != nil)
                .accessibilityHidden(drawer != nil)
                #if os(tvOS)
                if let drawer, let event {
                    Color.black.opacity(0.62).ignoresSafeArea().onTapGesture { close() }
                    panel(drawer, event).frame(width: min(area.size.width, isPhoneOrTablet ? 530 : 756))
                        .frame(maxHeight: .infinity)
                        .background(Color(red: 0.085, green: 0.095, blue: 0.125).ignoresSafeArea(edges: .vertical))
                        .accessibilityAddTraits(.isModal)
                }
                #endif
            }
        }
        .background(ink.ignoresSafeArea())
        .foregroundStyle(Color.white)
        .preferredColorScheme(.dark)
        .task(id: id) { await load() }
        .task(id: viewOwner) { downloadIssue = nil; await downloads.refresh() }
        .task(id: game?.mediaId) {
            guard let game else { return }
            await readProgress(owner: viewOwner)
            if !Task.isCancelled && game.mediaId == self.game?.mediaId && drawer == nil {
                focus = returnFocus
            }
        }
        #if os(iOS)
        .sheet(isPresented: Binding(get: { drawer != nil }, set: { if !$0 { close() } })) {
            if let drawer, let event {
                replayMenu(drawer, event)
            }
        }
        .onReceive(NotificationCenter.default.publisher(for: .torveDownloadsChanged)) { _ in
            Task { await downloads.refresh() }
        }
        #endif
        .onDisappear { action?.cancel(); action = nil }
        .onChange(of: store.state?.owner) { _, value in
            if value != nil && value != viewOwner {
                close()
                relatedSelection = nil
                event = nil; sources = []; games = []; selectedGame = nil; selectedSource = nil
                bookmarkFor = nil; resumePosition = 0; action?.cancel(); action = Task { await load() }
            }
        }
        .fullScreenCover(item: $relatedSelection, onDismiss: { focus = returnFocus }) { next in
            AppleWebReplayDetail(id: next.id)
        }
        .fullScreenCover(item: $playback, onDismiss: {
            #if os(tvOS)
            TVPlaybackSession.shared.presentationDidDismiss()
            #endif
            Task { await readProgress(owner: viewOwner); focus = "play" }
        }) { value in ApplePlayerView(url: value.url, title: value.title, token: value.token) }
        .sheet(isPresented: $showAccess) { ApplePremiumFeature(.playback) { Color.clear.onAppear { showAccess = false } } }
        #if os(tvOS)
        .ignoresSafeArea(.container)
        .tvRetainedPlayback()
        .onExitCommand { if drawer != nil { close() } else { dismiss() } }
        #endif
    }

    private func open(_ destination: Drawer, from key: String) {
        returnFocus = key
        drawer = destination
    }
    private func close() {
        #if os(iOS)
        choosingFromMore = false
        showMenuAccess = false
        #endif
        drawer = nil
        Task { @MainActor in await Task.yield(); focus = returnFocus }
    }
    private func refresh() {
        guard !busy else { return }
        returnFocus = "play"
        close()
        action?.cancel(); action = Task { await load(force: true) }
    }
    private func select(_ value: ReplayGame) {
        guard !busy else { return }
        selectedGame = value.mediaId
        selectedSource = nil
        error = nil
        returnFocus = "play"; focus = "play"
    }

    @ViewBuilder private func page(_ event: ReplayEvent, width: CGFloat, height: CGFloat) -> some View {
        let wide = width >= 740
        let tv = !isPhoneOrTablet
        let league = ReplayPresentation.shared.competition(event: event)
        let badges = game?.badges ?? ReplayPresentation.shared.badges(event: event, game: nil)
        let topSpace: CGFloat = wide ? (tv ? 40 : 54) : min(180, width * 0.44)
        let inset = tv ? detailPadding : (wide ? 32 : 20)
        let related = ReplayPresentation.shared.recordings(event: event, events: store.state?.events ?? [])
        let hasShelf = games.count > 1 || !related.isEmpty
        VStack(alignment: .leading, spacing: tv ? 38 : 20) {
            VStack(alignment: .leading, spacing: tv ? 24 : 14) {
                #if os(tvOS)
                HStack(spacing: 26) {
                    Image("TorveWordmark").resizable().scaledToFit().frame(width: 162).accessibilityLabel("Torve")
                    Divider().frame(height: 32)
                    Text("Sports Replays").font(.system(size: 28, weight: .medium))
                    Spacer()
                    TimelineView(.everyMinute) { tick in Text(tick.date, style: .time).font(.system(size: 28)) }
                }
                #endif
                HStack(spacing: tv ? 18 : 10) {
                    if !league.isEmpty { Text(league).foregroundStyle(accent).fontWeight(.semibold) }
                    if !event.date.isEmpty {
                        if !league.isEmpty { Text("·") }
                        Text(ReplayDate.label(event.date))
                    }
                }.font(tv ? .system(size: 28) : .subheadline).padding(.top, topSpace)
                if badges.count == 2 {
                    let logoHeight: CGFloat = tv ? 235 : (wide ? 140 : 108)
                    ReplayBadgePair(urls: badges, title: currentTitle) {
                        Text(currentTitle).font(tv ? .system(size: 50, weight: .semibold) : .title2.bold())
                            .lineLimit(3).minimumScaleFactor(0.64)
                    }.frame(width: logoHeight * 1.55, height: logoHeight).id(badges)
                        .accessibilityAddTraits(.isHeader)
                    if league.hasPrefix("NCAA ") {
                        CollegeReplayLabel(event: event, game: game?.name, original: currentTitle) { text in
                            Text(text).font(.headline).lineLimit(2)
                        }
                    }
                } else {
                    Text(currentTitle.count > 21 ? currentTitle.replacingOccurrences(of: " vs ", with: "\nvs ") : currentTitle)
                        .font(tv ? .system(size: 82, weight: .semibold) : .largeTitle.weight(.semibold))
                        .frame(maxWidth: wide ? width * 0.52 : .infinity, alignment: .leading)
                        .lineLimit(typeSize.isAccessibilitySize ? nil : 3).minimumScaleFactor(0.72)
                        .accessibilityAddTraits(.isHeader)
                }
                if let error { AppleUIText(error).font(AppleTypography.callout).foregroundStyle(.secondary) }
                if loading || (game != nil && bookmarkFor != game?.mediaId) {
                    ProgressView("Finding playback sources…").padding(.vertical, 16)
                } else {
                    ViewThatFits(in: .horizontal) {
                        HStack(spacing: tv ? 28 : 12) { primaryAction(event); secondaryActions }
                            .fixedSize(horizontal: true, vertical: false)
                        VStack(alignment: .leading, spacing: 10) {
                            primaryAction(event)
                            ViewThatFits(in: .horizontal) {
                                HStack { secondaryActions }.fixedSize(horizontal: true, vertical: false)
                                VStack(alignment: .leading) { secondaryActions }
                            }
                        }
                    }
                    if let option, let game {
                        Button { open(.sources, from: "source") } label: {
                            HStack(spacing: tv ? 18 : 10) {
                                Image(systemName: "square.stack.3d.up")
                                Text(sourceText(option)).lineLimit(2)
                                if game.options.count > 1 {
                                    Text("·")
                                    Text("\(game.options.count) \(Text("Sources"))")
                                }
                                Image(systemName: "chevron.down")
                            }.font(tv ? .system(size: 26) : .subheadline)
                        }.buttonStyle(ReplayButtonStyle(quiet: true)).focused($focus, equals: "source")
                            .accessibilityIdentifier("replays.source").disabled(busy)
                    }
                }
            }
            .padding(.horizontal, inset).padding(.top, tv ? 42 : 0)
            .frame(maxWidth: .infinity, minHeight: wide ? height * (hasShelf ? 0.59 : 0.88) : nil, alignment: .topLeading)
            .background { backdrop(event, wide: wide) }
            if games.count > 1 || !related.isEmpty {
                VStack(alignment: .leading, spacing: tv ? 20 : 10) {
                    if games.count > 1 {
                        AppleUIText(ReplayVisuals.shared.fight(event: event, bout: game?.name) != nil ? "Fights" :
                            ReplayPresentation.shared.raceSession(event: event, game: game?.name) != nil ? "Sessions" : "Games")
                            .padding(.horizontal, inset)
                    }
                    else { Text("\(Text("More")) \(league)").padding(.horizontal, inset) }
                    ScrollView(.horizontal, showsIndicators: false) {
                        LazyHStack(alignment: .top, spacing: tv ? 24 : 14) {
                            let cardWidth = tv ? (width - 2 * inset - 72) / 4 : min(290, width * 0.56)
                            if games.count > 1 {
                                ForEach(games, id: \.mediaId) { value in
                                    Button { select(value) } label: {
                                        ReplayMatchTile(title: value.label, badges: value.badges, width: cardWidth,
                                            active: value.mediaId == game?.mediaId, event: event, bout: value.name, date: event.date)
                                    }.buttonStyle(.plain)
                                    .focused($focus, equals: value.mediaId)
                                }
                            } else {
                                ForEach(related, id: \.id) { other in
                                    Button {
                                        returnFocus = other.id
                                        if let openRelated { openRelated(other.id) }
                                        else { relatedSelection = AppleReplaySelection(id: other.id) }
                                    } label: {
                                        ReplayMatchTile(title: ReplayPresentation.shared.title(event: other, game: nil),
                                            badges: ReplayPresentation.shared.badges(event: other, game: nil), width: cardWidth,
                                            event: other, date: other.date)
                                    }.buttonStyle(.plain)
                                    .focused($focus, equals: other.id)
                                }
                            }
                        }.padding(.horizontal, inset).padding(.vertical, 10)
                    }
                }.font(AppleTypography.title3.weight(.semibold))
            }
        }.frame(maxWidth: .infinity, alignment: .leading).padding(.bottom, 40)
    }

    private func sourceText(_ item: ReplaySourceOption) -> String {
        [ReplayPresentation.shared.host(option: item), ReplayPresentation.shared.info(option: item)]
            .filter { !$0.isEmpty }.joined(separator: " · ")
    }

    private func backdrop(_ event: ReplayEvent, wide: Bool) -> some View {
        GeometryReader { area in
            let size = area.size
            ZStack(alignment: wide ? .trailing : .top) {
                Image("replay_" + ReplayPresentation.shared.art(event: event))
                    .resizable().scaledToFill().frame(width: size.width, height: size.height).clipped()
                if let fight = ReplayVisuals.shared.fight(event: event, bout: game?.name) {
                    ReplayFighters(fight: fight, hero: true)
                        .frame(width: size.width * (wide ? 0.54 : 0.9), height: size.height * (wide ? 0.91 : 0.47))
                }
                if wide {
                    LinearGradient(colors: [ink, ink.opacity(0.85), ink.opacity(0.1), .clear], startPoint: .leading, endPoint: .trailing)
                }
                LinearGradient(stops: [.init(color: ink.opacity(0.48), location: 0),
                    .init(color: .clear, location: 0.30), .init(color: ink.opacity(wide ? 0.22 : 0.93), location: 0.65),
                    .init(color: ink, location: 1)], startPoint: .top, endPoint: .bottom)
            }.frame(width: size.width, height: size.height).clipped().allowsHitTesting(false)
        }.accessibilityHidden(true)
    }

    private func primaryAction(_ event: ReplayEvent) -> some View {
        Button {
            if let option { resolve(event, option) } else { refresh() }
        } label: {
            HStack(spacing: 12) {
                Image(systemName: error != nil ? "arrow.clockwise" : "play.fill")
                VStack(spacing: 6) {
                    if resolving != nil { Text("Preparing replay…") }
                    else if error != nil || option == nil { Text("Retry") }
                    else if hasResume {
                        Text("\(Text("Resume"))  \(resumeTime)")
                        ProgressView(value: Double(resumePosition), total: Double(max(1, resumeDuration)))
                            .tint(.black).frame(width: isPhoneOrTablet ? 105 : 200)
                    } else { Text("Play replay") }
                }
            }
        }.buttonStyle(ReplayButtonStyle(primary: true)).focused($focus, equals: "play")
            .accessibilityIdentifier("replays.play").disabled(busy)
    }

    @ViewBuilder private var secondaryActions: some View {
        Button { open(.highlights, from: "highlights") } label: { Label("Highlights", systemImage: "play.rectangle") }
            .buttonStyle(ReplayButtonStyle()).focused($focus, equals: "highlights")
        Button { open(.more, from: "more") } label: { Label("More", systemImage: "ellipsis") }
            .buttonStyle(ReplayButtonStyle()).focused($focus, equals: "more")
            .accessibilityIdentifier("replays.more")
    }

    #if os(iOS)
    // Keep the detail navigation bar out of reach while a menu is open.
    // The only push inside the sheet is More → Replay source.
    private func replayMenu(_ mode: Drawer, _ event: ReplayEvent) -> some View {
        NavigationStack {
            panel(mode, event)
                .localizedNavigationTitle(mode == .more ? "More" : mode == .sources ? "Replay source" : "Highlights")
                .navigationBarTitleDisplayMode(.inline)
                .toolbar {
                    ToolbarItem(placement: .cancellationAction) {
                        Button { close() } label: {
                            Image(systemName: "xmark").font(.body.weight(.semibold))
                                .frame(minWidth: 44, minHeight: 44).contentShape(Rectangle())
                        }
                        .accessibilityLabel(Text("Close"))
                        .accessibilityIdentifier("replays.menu.close")
                    }
                }
                .navigationDestination(isPresented: $choosingFromMore) {
                    panel(.sources, event)
                        .background(ink.ignoresSafeArea())
                        .localizedNavigationTitle("Replay source")
                        .navigationBarTitleDisplayMode(.inline)
                }
        }
        .tint(accent)
        .preferredColorScheme(.dark)
        .presentationDetents(mode == .highlights || typeSize.isAccessibilitySize ? [.large] : [.fraction(0.72), .large])
        .presentationDragIndicator(.visible)
        .presentationBackground(ink)
        .sheet(isPresented: $showMenuAccess) {
            ApplePremiumFeature(.playback) { Color.clear.onAppear { showMenuAccess = false } }
        }
    }
    #endif

    @ViewBuilder private func panel(_ mode: Drawer, _ event: ReplayEvent) -> some View {
        if mode == .highlights {
            AppleReplayHighlights(event: event, game: game?.name, catalogue: store.catalogue, closePanel: close)
        } else {
            ScrollView {
                VStack(alignment: .leading, spacing: isPhoneOrTablet ? 16 : 26) {
                    #if os(tvOS)
                    HStack {
                        Text(mode == .sources ? "Replay source" : mode == .website ? "Open website" : "More")
                            .font(AppleTypography.title2.bold())
                        Spacer()
                        Button("Done") { close() }
                    }
                    #endif
                    Text(currentTitle).font(AppleTypography.subheadline).foregroundStyle(.secondary)
                    Divider()
                    if mode == .sources, let game {
                        ForEach(Array(game.options.enumerated()), id: \.element.id) { index, item in
                            Button {
                                selectedSource = item.id; error = nil
                                close()
                            } label: {
                                HStack {
                                    Text("\(index + 1)").foregroundStyle(.secondary)
                                    Text(sourceText(item)).multilineTextAlignment(.leading)
                                    Spacer()
                                    if item.id == option?.id { Image(systemName: "checkmark").foregroundStyle(accent) }
                                }.frame(maxWidth: .infinity, minHeight: 44)
                            }.focused($focus, equals: "host-" + item.id)
                                .accessibilityAddTraits(item.id == option?.id ? .isSelected : [])
                                .accessibilityIdentifier("replays.source." + String(index))
                        }
                    }
                    #if os(tvOS)
                    if mode == .website {
                        TVQRCode(value: event.pageUrl).frame(width: 300, height: 300)
                        Text("Scan to open the replay website on your phone.").font(AppleTypography.callout)
                    }
                    #endif
                    if mode == .more, let option {
                        if hasResume {
                            Button { returnFocus = "play"; close(); resolve(event, option, restart: true) }
                                label: { Label("Start over", systemImage: "arrow.counterclockwise") }
                                .disabled(busy).focused($focus, equals: "restart")
                        }
                        Button {
                            #if os(iOS)
                            choosingFromMore = true
                            #else
                            drawer = .sources
                            #endif
                        } label: {
                            HStack {
                                Label("Choose source", systemImage: "square.stack.3d.up")
                                #if os(iOS)
                                Spacer()
                                Image(systemName: "chevron.right").font(.callout).foregroundStyle(.secondary)
                                #endif
                            }
                        }
                        .disabled(busy).focused($focus, equals: "versions")
                        .accessibilityIdentifier("replays.menu.sources")
                        downloadControl(event, option)
                        #if os(tvOS)
                        Text("Direct video files only. Keep Torve open until the download finishes. Apple TV may clear files to free up space.")
                            .font(AppleTypography.caption).foregroundStyle(.secondary)
                        #endif
                        Divider()
                    }
                    if mode != .website {
                        Button { refresh() } label: { Label("Refresh sources", systemImage: "arrow.clockwise") }
                            .disabled(busy).focused($focus, equals: "refresh")
                        Button {
                            #if os(iOS)
                            if let url = URL(string: event.pageUrl) { openURL(url) }
                            #else
                            drawer = .website
                            #endif
                        } label: { Label("Open website", systemImage: "arrow.up.right.square") }
                        Text("The website may show results").font(AppleTypography.caption).foregroundStyle(.secondary)
                    }
                }.buttonStyle(AppleAccessButtonStyle(tone: .quiet)).padding(isPhoneOrTablet ? 22 : 52)
            }
            .task(id: mode) {
                await Task.yield()
                if mode == .sources { focus = "host-" + (option?.id ?? "") }
                else if mode == .more { focus = hasResume ? "restart" : option != nil ? "versions" : "refresh" }
            }
        }
    }

    @ViewBuilder private func downloadControl(_ event: ReplayEvent, _ option: ReplaySourceOption) -> some View {
        let plan = ReplayDownloads.shared.plan(owner: viewOwner, event: event, option: option)
        let saved = downloads.rows.first { $0.id == plan.id }
        let busy = downloading == option.id
        let ready = saved?.status == .completed
        let queued = saved != nil && saved?.status != .failed
        let label = busy ? "Preparing download…" : ready ? "Downloaded" : queued ? "In Downloads" : saved == nil ? "Download" : "Retry download"
        Button { download(event, option, plan) } label: {
            AppleUILabel(label, systemImage: ready ? "checkmark.circle.fill" : "arrow.down.circle")
                .frame(maxWidth: .infinity, minHeight: 44, alignment: isPhoneOrTablet ? .leading : .center)
        }
        #if os(tvOS)
        .buttonStyle(AppleAccessButtonStyle(tone: .secondary))
        #endif
            .accessibilityIdentifier("replays.download." + option.id)
            .disabled(queued || loading || resolving != nil || downloading != nil)
        if let downloadIssue, downloadIssue == option.id {
            Text("This source couldn’t be downloaded. Try a different source or check your available storage.")
                .font(AppleTypography.callout).foregroundStyle(.secondary)
        } else if saved?.status == .failed {
            Text("Download failed. Retry or choose another source.").font(AppleTypography.callout).foregroundStyle(.secondary)
        }
    }

    private func download(_ event: ReplayEvent, _ option: ReplaySourceOption, _ plan: Download) {
        guard AppleFeatureAccess.allowed else {
            #if os(iOS)
            showMenuAccess = true
            #else
            showAccess = true
            #endif
            return
        }
        let owner = viewOwner
        guard owner == AppleViewModels.shared.nativeFeatures().owner() else { return }
        action?.cancel()
        downloading = option.id
        downloadIssue = nil
        action = Task { @MainActor in
            defer { downloading = nil }
            do {
                let stream = try await store.catalogue.resolve(event: event, option: option)
                guard ReplayDownloads.shared.supports(stream: stream, allowHls: isPhoneOrTablet) else { throw URLError(.unsupportedURL) }
                try await downloads.start(plan, stream: stream, expectedOwner: owner)
            } catch {
                if !Task.isCancelled && owner == viewOwner { downloadIssue = option.id }
            }
        }
    }
    private var isPhoneOrTablet: Bool {
        #if os(iOS)
        return true
        #else
        return false
        #endif
    }
    private var detailPadding: CGFloat {
        #if os(tvOS)
        return max(80, TVLayout.pageInset)
        #else
        return 16
        #endif
    }
    private var resumeTime: String {
        let seconds = max(0, Int(resumePosition / 1000))
        return seconds >= 3600 ? String(format: "%d:%02d:%02d", seconds / 3600, seconds / 60 % 60, seconds % 60)
            : String(format: "%d:%02d", seconds / 60, seconds % 60)
    }
    @MainActor private func readProgress(owner: String) async {
        guard let key = game?.mediaId else { return }
        let saved = try? await AppleViewModels.shared.playback().replayProgress(id: key)
        guard !Task.isCancelled, owner == AppleViewModels.shared.nativeFeatures().owner(), key == game?.mediaId else { return }
        resumePosition = saved.flatMap { $0.durationMs > 0 && Double($0.positionMs) < Double($0.durationMs) * 0.95 ? $0.positionMs : nil } ?? 0
        resumeDuration = saved?.durationMs ?? 0
        bookmarkFor = key
    }
    private func accept(_ options: [ReplaySourceOption], for event: ReplayEvent) {
        sources = options
        games = ReplayPresentation.shared.games(event: event, options: options)
        if !games.contains(where: { $0.mediaId == selectedGame }) { selectedGame = nil; selectedSource = nil }
        if options.isEmpty { error = "No playable recording was found." }
        sourcesLoadedAt = Date()
    }
    @MainActor private func load(force: Bool = false) async {
        let activeOwner = AppleViewModels.shared.nativeFeatures().owner()
        let direct = sources.contains { ["mp4", "m3u8", "mkv", "mpd", "mov", "webm"].contains(URL(string: $0.url)?.pathExtension.lowercased() ?? "") }
        if !force, viewOwner == activeOwner, event?.id == id, !sources.isEmpty,
           let sourcesLoadedAt, Date().timeIntervalSince(sourcesLoadedAt) < (direct ? 30 : 300) {
            await readProgress(owner: activeOwner); return
        }
        viewOwner = AppleViewModels.shared.nativeFeatures().owner()
        let owner = viewOwner
        loading = true; error = nil
        defer { if owner == viewOwner { loading = false } }
        #if DEBUG && os(tvOS)
        if TVConnectedFixture.enabled {
            event = TVConnectedFixture.replayEvent; accept(TVConnectedFixture.replaySources, for: TVConnectedFixture.replayEvent); return
        }
        #elseif DEBUG && os(iOS)
        if id == "replay-review", ProcessInfo.processInfo.arguments.contains("--torve-replay-detail-review") {
            let item = ReplayEvent(id: id, websiteId: "review", title: "Manchester City vs Manchester United — Winner revealed",
                                   pageUrl: "https://example.invalid/replay", artwork: nil, sport: "Football",
                                   competition: "Premier League", date: "2026-10-25")
            event = item
            accept(["English 1080p", "720p", "HD"].map {
                ReplaySourceOption(id: $0, title: $0, url: "https://example.invalid/replay.mp4", referrer: item.pageUrl, gameTitle: nil)
            }, for: item)
            return
        }
        #endif
        do {
            let value = try await store.catalogue.event(id: id)
            guard !Task.isCancelled, owner == AppleViewModels.shared.nativeFeatures().owner() else { return }
            guard let value else { event = nil; sources = []; games = []; error = "This replay is unavailable. Enable its website in Sports Replays settings or open the catalogue again."; return }
            event = value
            let options = try await store.catalogue.sources(event: value)
            guard !Task.isCancelled, owner == AppleViewModels.shared.nativeFeatures().owner() else { return }
            accept(options, for: value)
        } catch {
            if !Task.isCancelled && owner == AppleViewModels.shared.nativeFeatures().owner() {
                self.error = "Couldn’t load replay sources."
            }
        }
    }
    private func resolve(_ event: ReplayEvent, _ option: ReplaySourceOption, restart: Bool = false) {
        guard !busy, viewOwner == AppleViewModels.shared.nativeFeatures().owner(), let game,
              game.mediaId == bookmarkFor, game.options.contains(where: { $0.id == option.id }) else { return }
        guard AppleFeatureAccess.allowed else { showAccess = true; return }
        action?.cancel(); resolving = option.id; error = nil
        let owner = AppleViewModels.shared.nativeFeatures().owner()
        action = Task { @MainActor in
            defer { resolving = nil }
            do {
                let outcome = try await store.catalogue.attempt(event: event, preferred: option, options: game.options)
                guard !Task.isCancelled, owner == AppleViewModels.shared.nativeFeatures().owner() else { return }
                guard let stream = outcome.stream else {
                    error = outcome.timedOut ? "The replay request timed out." : "Couldn’t start the replay. Choose another source or try again."
                    return
                }
                let token = try await AppleViewModels.shared.playback().beginReplaySelection(
                    event: event, stream: stream, game: game.name, restart: restart)
                guard !Task.isCancelled, owner == AppleViewModels.shared.nativeFeatures().owner() else { return }
                guard let token else { error = "This replay is unavailable in the active profile."; return }
                returnFocus = "play"
                if let play { play(stream.url, game.label, token) }
                else { playback = WebReplayPlayback(url: stream.url, title: game.label, token: token) }
            } catch {
                if !Task.isCancelled && owner == AppleViewModels.shared.nativeFeatures().owner() {
                    self.error = "Couldn’t start the replay. Choose another source or try again."
                }
            }
        }
    }
}

#if os(tvOS)
private struct WebReplayFocus: ViewModifier {
    let binding: FocusState<String?>.Binding?
    let id: String
    var move: ((MoveCommandDirection) -> Void)? = nil
    @ViewBuilder func body(content: Content) -> some View {
        if let binding {
            if let move { content.focused(binding, equals: id).onMoveCommand(perform: move) }
            else { content.focused(binding, equals: id) }
        } else { content }
    }
}
#endif


private struct AppleReplayHighlights: View {
    let event: ReplayEvent
    let game: String?
    let catalogue: WebReplayCatalogue
    let closePanel: () -> Void
    @Environment(\.openURL) private var openURL
    @State private var videos: [ReplayHighlight] = []
    @State private var loading = true
    @State private var selected: ReplayHighlight?
    #if os(iOS)
    @State private var playback: YouTubePlayerSelection?
    #endif
    @State private var showYouTubeBrowser = false
    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 20) {
                #if os(tvOS)
                HStack { Text("Highlights").font(AppleTypography.title.bold()); Spacer(); Button("Done") { closePanel() } }
                #endif
                Text(ReplayPresentation.shared.title(event: event, game: game)).font(AppleTypography.headline)
                Text([ReplayHighlights.shared.channelName(event: event), event.date].filter { !$0.isEmpty }.joined(separator: " · ")).foregroundStyle(.secondary)
                if loading { ProgressView("Finding highlights…") }
                ForEach(videos, id: \.id) { video in
                    VStack(alignment: .leading, spacing: 8) {
                        Button {
                            #if os(iOS)
                            playback = YouTubePlayerSelection(id: video.id, title: video.contentLabel)
                            #else
                            selected = video
                            #endif
                        } label: {
                            HStack(alignment: .center, spacing: 12) {
                                Image(systemName: "play.rectangle.fill")
                                    .font(.system(size: 26)).frame(width: 44, height: 52)
                                    .background(AppleAccessTheme.surface, in: RoundedRectangle(cornerRadius: 14))
                                VStack(alignment: .leading, spacing: 6) {
                                    let matchup = ReplayPresentation.shared.matchup(value: video.matchupLabel)
                                    Text(matchup.isEmpty ? video.contentLabel : matchup).font(AppleTypography.headline)
                                    Text("\(video.contentLabel) · \(video.durationLabel)").font(AppleTypography.subheadline.weight(.medium)).foregroundStyle(AppleAccessTheme.action)
                                    if !video.contextLabel.isEmpty { Text(video.contextLabel).font(AppleTypography.caption).foregroundStyle(.secondary) }
                                    AppleUIText(video.isOfficial ? "Official channel" : "YouTube creator").font(AppleTypography.caption).foregroundStyle(.secondary)
                                }.frame(maxWidth: .infinity, alignment: .leading)
                                Image(systemName: "play.fill").foregroundStyle(AppleAccessTheme.accent)
                            }.padding(16).frame(maxWidth: .infinity, minHeight: 100, alignment: .leading)
                        }
                        #if os(iOS)
                        .buttonStyle(.plain)
                        .accessibilityIdentifier("replay.highlight.\(video.id)")
                        .background(AppleAccessTheme.surface, in: RoundedRectangle(cornerRadius: 20))
                        .overlay(RoundedRectangle(cornerRadius: 20).stroke(AppleAccessTheme.border, lineWidth: 1))
                        #else
                        .buttonStyle(AppleAccessButtonStyle()).buttonBorderShape(.roundedRectangle(radius: 20))
                        #endif
                    }
                }
                if !loading && videos.isEmpty {
                    AppleUIText(game == nil && event.title.localizedCaseInsensitiveContains("replays")
                         ? "Choose Game highlights beside a matchup, or browse YouTube below."
                         : "No highlight could be confirmed for this matchup and date yet.").foregroundStyle(.secondary)
                }
                #if os(tvOS)
                if let selected {
                    TVQRCode(value: selected.url).frame(width: 220, height: 220)
                    Button("Open in YouTube") { if let url = URL(string: "youtube://watch?v=\(selected.id)") { openURL(url) } }
                    Text("Scan to watch on your phone, or open YouTube on Apple TV.").font(AppleTypography.callout).foregroundStyle(.secondary)
                } else {
                    TVQRCode(value: ReplayHighlights.shared.searchUrl(event: event, game: game)).frame(width: 220, height: 220)
                    Text("Scan to browse the official channel’s highlights.").font(AppleTypography.callout).foregroundStyle(.secondary)
                }
                #else
                Button("Browse YouTube · may reveal results") { showYouTubeBrowser = true }
                    .buttonStyle(AppleAccessButtonStyle()).buttonBorderShape(.roundedRectangle(radius: 18))
                #endif
                #if os(iOS)
                Text("Matchup, coverage and runtime are shown without scores or results. Highlights play inside Torve.").font(AppleTypography.caption).foregroundStyle(.secondary)
                #else
                Text("YouTube opens separately on Apple TV. Full-event viewing progress stays separate.").font(AppleTypography.caption).foregroundStyle(.secondary)
                #endif
            }.padding(32)
        }.foregroundStyle(Color.white)
            .task {
                let owner = AppleViewModels.shared.nativeFeatures().owner()
                let results = (try? await catalogue.highlights(event: event, game: game)) ?? []
                guard !Task.isCancelled, owner == AppleViewModels.shared.nativeFeatures().owner() else { return }
                videos = results; loading = false
            }
            #if os(iOS)
            .fullScreenCover(item: $playback) { video in
                TrailerPlayerSheet(videoID: video.id, title: video.title).id(video.id)
            }
            .sheet(isPresented: $showYouTubeBrowser) {
                if let url = URL(string: ReplayHighlights.shared.searchUrl(event: event, game: game)) { ReplayYouTubeBrowserSheet(url: url) }
            }
            #endif
            #if os(tvOS)
            .buttonStyle(AppleAccessButtonStyle())
            .onExitCommand { closePanel() }
            #endif
    }
}
