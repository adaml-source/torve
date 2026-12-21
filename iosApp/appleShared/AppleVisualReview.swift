#if DEBUG
import SwiftUI
import UIKit
import shared

/// Component previews only. They have no account, purchase, playback or library actions.
/// This entire surface is absent from Release builds and never grants subscription access.
struct AppleVisualReview: View {
    struct Item: Decodable, Identifiable {
        let id: Int
        let title: String
        let subtitle: String
        let artwork: String?
        let backdrop: String?
        let overview: String?
        let logo: String?
        let ratings: [AppleRatingValue]?
    }
    private let items: [Item]
    private let detail: Bool
    private let carousel: Bool
    private let episodes: Bool
    @FocusState private var focus: String?
    @Environment(\.scenePhase) private var scenePhase

    init(detail: Bool, carousel: Bool = false, episodes: Bool = false) {
        self.detail = detail
        self.carousel = carousel
        self.episodes = episodes
        let source = ProcessInfo.processInfo.environment["TORVE_VISUAL_REVIEW_JSON"] ?? "[]"
        self.items = (try? JSONDecoder().decode([Item].self, from: Data(source.utf8))) ?? []
    }

    var body: some View {
        Group {
        #if os(tvOS)
        television
        #else
        NavigationStack {
            Group {
                if episodes { episodePreview }
                else { phone }
            }.navigationTitle(detail ? "" : "Torve").navigationBarTitleDisplayMode(.inline)
                .toolbar {
                    ToolbarItem(placement: .topBarLeading) {
                        Button {} label: { Image(systemName: "chevron.left") }.accessibilityLabel("Back · component preview")
                    }
                    ToolbarItem(placement: .topBarTrailing) {
                        Button {} label: { Image(systemName: "magnifyingglass") }.accessibilityLabel("Search · component preview")
                    }
                }
        }.tint(AppleAccessTheme.accent)
        #endif
        }.task {
            while !Task.isCancelled {
                writeReadiness()
                do { try await Task.sleep(for: .milliseconds(500)) } catch { return }
            }
        }
            .onChange(of: scenePhase) { _, _ in writeReadiness() }
    }

    @MainActor private func writeReadiness() {
        let token = ProcessInfo.processInfo.environment["TORVE_VISUAL_REVIEW_TOKEN"] ?? ""
        let applicationActive = UIApplication.shared.applicationState == .active
        let activeWindow = UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }.contains { scene in
            scene.activationState == .foregroundActive && scene.windows.contains { $0.isKeyWindow && !$0.isHidden }
        }
        let payload: [String: Any] = ["mode": detail ? "detail" : "home", "token": token,
                                     "state": applicationActive && activeWindow ? "active" : "inactive",
                                     "applicationActive": applicationActive, "foregroundKeyWindow": activeWindow]
        guard let directory = FileManager.default.urls(for: .documentDirectory, in: .userDomainMask).first,
              let data = try? JSONSerialization.data(withJSONObject: payload) else { return }
        try? FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true)
        try? data.write(to: directory.appendingPathComponent("torve-visual-review.json"), options: .atomic)
    }

    #if os(tvOS)
    private var television: some View {
        ZStack(alignment: .topLeading) {
            AppleAccessTheme.background.ignoresSafeArea()
            if let hero = items.first {
                GeometryReader { geometry in
                    AppleCachedImage(url: hero.backdrop.flatMap(URL.init(string:))) { image in image.resizable().scaledToFill() } placeholder: { Color.clear }
                        .frame(width: geometry.size.width, height: geometry.size.height).clipped()
                    LinearGradient(colors: [.black.opacity(0.78), .black.opacity(0.15)], startPoint: .leading, endPoint: .trailing)
                    LinearGradient(stops: [.init(color: .clear, location: 0.1), .init(color: AppleAccessTheme.background.opacity(0.6), location: 0.55), .init(color: AppleAccessTheme.background, location: 0.9)], startPoint: .top, endPoint: .bottom)
                }.ignoresSafeArea()
            }
            HStack(alignment: .top, spacing: 42) {
            if !detail { AppleTVNavigationRail(selection: "home", focus: $focus) { _ in }.frame(width: 290) }
            VStack(alignment: .leading, spacing: 32) {
                HStack {
                    if detail { TorveBrandmark().frame(width: 150, height: 44) }
                    Spacer()
                    Text("Native component preview · sample catalog").font(.system(size: 19)).foregroundStyle(AppleAccessTheme.muted)
                }
                if let hero = items.first {
                    AppleMediaTitle(title: hero.title, logoURL: hero.logo, maximumWidth: 430, mediaID: String(hero.id))
                    Text(hero.subtitle).font(.system(size: 22)).foregroundStyle(AppleAccessTheme.muted)
                    AppleRatingRow(values: hero.ratings ?? [])
                    Text(hero.overview ?? "").font(.system(size: 25)).lineSpacing(4).lineLimit(3).frame(maxWidth: 860, alignment: .leading)
                    if detail { actions }
                }
                Text(detail ? "More to discover" : "Popular movies").font(.system(size: 30, weight: .semibold))
                ScrollView(.horizontal) {
                    HStack(alignment: .top, spacing: 32) {
                        ForEach(items) { item in
                            AppleMediaCard(title: item.title, subtitle: item.subtitle, artwork: item.artwork, ratings: item.ratings ?? [],
                                           focusBinding: $focus, focusID: String(item.id)) {}
                        }
                    }.padding(.vertical, 24).padding(.horizontal, 8)
                }.scrollIndicators(.hidden)
                Spacer(minLength: 0)
            }.frame(maxWidth: .infinity, alignment: .leading)
            }.padding(.horizontal, 72).padding(.vertical, 56)
        }.foregroundStyle(.white)
    }
    #else
    private var phone: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 24) {
                if let hero = items.first {
                    if carousel {
                        HomeHeroCarousel(items: items.map(carouselItem), open: { _ in })
                    } else if detail {
                        AppleMediaHero(title: hero.title, artwork: hero.backdrop, fallbackArtwork: [hero.artwork].compactMap { $0 }, logo: hero.logo, overview: nil, ratings: hero.ratings ?? [], mediaID: String(hero.id))
                        VStack(alignment: .leading, spacing: 20) {
                            Text(hero.subtitle).font(.subheadline).foregroundStyle(AppleAccessTheme.muted)
                            actions
                            Text(hero.overview ?? "").font(.body).foregroundStyle(AppleAccessTheme.muted)
                        }.padding(.horizontal, 20)
                    } else {
                        AppleMediaHero(title: hero.title, artwork: hero.backdrop, fallbackArtwork: [hero.artwork].compactMap { $0 }, logo: hero.logo, overview: hero.overview, ratings: hero.ratings ?? [], mediaID: String(hero.id))
                            .clipShape(RoundedRectangle(cornerRadius: 16)).padding(.horizontal, 20)
                    }
                }
                if !carousel {
                    Text(detail ? "More to discover" : "Popular movies").font(.title3.weight(.semibold)).padding(.horizontal, 20)
                    ScrollView(.horizontal) {
                        HStack(alignment: .top, spacing: 16) {
                            ForEach(items) { item in
                                AppleMediaCard(title: item.title, subtitle: item.subtitle, artwork: item.artwork, width: 145, ratings: item.ratings ?? []) {}
                            }
                        }.padding(.horizontal, 20)
                    }.scrollIndicators(.hidden)
                }
                Text("Native component preview · sample catalog")
                    .font(.footnote).foregroundStyle(AppleAccessTheme.muted).padding(.horizontal, 20)
            }.padding(.vertical, 16)
        }.background(AppleAccessTheme.background.ignoresSafeArea())
    }
    private var episodePreview: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 12) {
                Text("Episodes").font(.title2.weight(.semibold))
                let stills = items.first?.backdrop.map { [$0] } ?? []
                DetailEpisodeRow(number: 1, title: "Slutty God",
                    overview: "After dance team hopefuls Lisbeth and Grace audition for a role.",
                    airDate: "2026-11-11", artwork: stills, plexStatus: .available(["en", "de", "en-US", "fr"]),
                    jellyfinStatus: .available([]), embyAvailable: true, isWatched: true)
                DetailEpisodeRow(number: 2, title: "Jesus, Literally", overview: "Lisbeth tries to limit the fallout.",
                    airDate: "2026-11-11", artwork: stills, plexStatus: .unavailable, jellyfinStatus: .available([]))
                DetailEpisodeRow(number: 3, title: "Unholy Thoughts", overview: "The town faces a new challenge.",
                    airDate: "2026-11-11", artwork: stills)
                DetailEpisodeRow(number: 4, title: "I Saw Lauren Franklin", overview: "The team prepares for the next rehearsal.",
                    airDate: nil, artwork: stills, embyAvailable: false)
            }.padding(16)
        }.background(AppleAccessTheme.background.ignoresSafeArea())
    }
    private func carouselItem(_ item: Item) -> MediaItem {
        var fields = ["id": String(item.id), "type": "MOVIE", "title": item.title]
        fields["posterUrl"] = item.artwork
        fields["backdropUrl"] = item.backdrop
        fields["logoUrl"] = item.logo
        let encoded = (try? JSONSerialization.data(withJSONObject: fields)) ?? Data()
        return AppleCatalogueDetail.shared.decode(value: String(decoding: encoded, as: UTF8.self))
    }
    #endif

    private var actions: some View {
        HStack(spacing: 16) {
            #if os(tvOS)
            Button {} label: { Label("Back", systemImage: "chevron.left") }.focused($focus, equals: "preview_back")
            #endif
            Button {} label: { Label("Play", systemImage: "play.fill").frame(maxWidth: .infinity) }
                .buttonStyle(AppleAccessButtonStyle(tone: .primary, expanded: true))
                .frame(maxWidth: 250)
            Button {} label: { Image(systemName: "bookmark") }.accessibilityLabel("Watchlist · component preview")
            Button {} label: { Image(systemName: "eye") }.accessibilityLabel("Watched · component preview")
        }.buttonStyle(AppleAccessButtonStyle())
    }
}
#endif
