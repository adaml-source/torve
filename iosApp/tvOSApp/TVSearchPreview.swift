import SwiftUI
import AVKit
import shared

/// The selected title owns its cast lookup so a late response cannot show another title's actors.
struct TVSearchPreview: View {
    let row: TVRow
    var focusBinding: FocusState<String?>.Binding
    let active: Bool
    @StateObject private var trailer = TVTrailerSession()
    @ObservedObject private var preview = TVFocusPreviewStore.shared
    @Environment(\.scenePhase) private var phase
    @Environment(\.accessibilityVoiceOverEnabled) private var voiceOver
    private var selected: TVRow? { active && focusBinding.wrappedValue == "grid_"+row.id ? row : nil }
    private var previewKey: String {
        [key,selected?.id ?? "",String(preview.trailers),String(preview.sound),String(preview.delay),String(voiceOver),String(phase == .active)].joined(separator:"|")
    }
    let openPerson: (CastMember) -> Void
    @ObservedObject private var preferences = ApplePreferencesStore.shared
    @State private var cast: [CastMember] = []
    @State private var detail: MediaItem?
    @State private var loadedKey: String?
    @State private var loading = false
    @State private var alternateArtwork: [String] = []
    @State private var artworkKey: String?
    private var key: String { "\(AppleViewModels.shared.nativeFeatures().owner()):\(row.mediaType):\(row.targetId):\(preferences.state.appLanguage.code)" }
    private var currentDetail: MediaItem? { loadedKey == key ? detail : nil }
    private var currentCast: [CastMember] { loadedKey == key ? cast : [] }
    private var artworkCandidates: [String] {
        // Compare the image file, independent of TMDB's requested resolution.
        let posterFile = row.artwork.flatMap(URL.init(string:))?.lastPathComponent
        let backdropFile = row.backdrop.flatMap(URL.init(string:))?.lastPathComponent
        let gallery = artworkKey == key ? alternateArtwork : []
        let alternatives = gallery.filter {
            let file = URL(string: $0)?.lastPathComponent
            return file != posterFile && file != backdropFile
        }
        // The highest-ranked gallery image often repeats the cover composition.
        // Prefer the next variation when the gallery offers a choice.
        let varied = alternatives.count > 1 ? Array(alternatives.dropFirst()) + Array(alternatives.prefix(1)) : alternatives
        return (varied + [row.backdrop].compactMap { $0 } + gallery)
            .filter { URL(string: $0)?.lastPathComponent != posterFile }
    }

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 12) {
                ZStack(alignment:.bottomLeading) {
                    AppleMediaArtwork(candidates: artworkCandidates, mediaID: nil, mediaType: row.mediaType, landscape: true)
                        .id(key).frame(width: 550,height:309).clipped()
                    LinearGradient(colors:[.clear,.black.opacity(0.82)],startPoint:.center,endPoint:.bottom)
                    AppleMediaTitle(title:row.title,logoURL:currentDetail?.logoUrl ?? row.logo,maximumWidth:425,
                        mediaID:row.targetId,mediaType:row.mediaType,compact:true,artworkHeight:98,catalogueItem:currentDetail).padding(20)
                    if trailer.rowID==row.id, let player=trailer.player,trailer.ready,!trailer.expanded {
                        TVTrailerSurface(player:player).frame(width:550,height:309).allowsHitTesting(false)
                    }
                }.frame(width:550,height:309).clipShape(RoundedRectangle(cornerRadius:12))
                    .accessibilityElement(children:.ignore).accessibilityLabel(row.title).accessibilityIdentifier("search.preview.artwork")
                HStack(spacing: 12) {
                    if let year = row.year {
                        Text(String(year)).font(AppleTypography.caption).foregroundStyle(.secondary)
                            .accessibilityIdentifier("search.preview.year")
                    }
                    if let minutes=row.minutes, minutes>0 { Text("\(minutes) min").font(.system(size:22)) }
                    if let currentDetail { AppleDetailRatings(item: currentDetail, compact: true) }
                    else { AppleRatingRow(values: row.ratings.map { AppleRatingValue(provider: $0.provider, value: $0.value) }, compact: true) }
                }
                if let currentDetail, !currentDetail.genres.isEmpty {
                    Text(currentDetail.genres.prefix(4).map(\.name).joined(separator:"   ·   "))
                        .font(.system(size:23)).foregroundStyle(.secondary).lineLimit(1).accessibilityIdentifier("search.preview.genres")
                }
                if let overview = currentDetail?.overview ?? row.overview, !overview.isEmpty {
                    AppleScrollingSynopsis(text:overview,lines:4,font:.system(size:25))
                        .id(key).accessibilityIdentifier("search.preview.overview")
                }
                if !currentCast.isEmpty {
                    VStack(alignment: .leading, spacing: 8) {
                        Text("Cast").font(AppleTypography.caption.weight(.semibold)).accessibilityIdentifier("search.preview.cast.title")
                        LazyVGrid(columns: [GridItem(.flexible()), GridItem(.flexible())], alignment: .leading, spacing: 16) {
                            ForEach(currentCast, id: \.id) { actor in
                                let identifier = "search_cast_\(actor.id)"
                                Button { openPerson(actor) } label: {
                                    VStack(spacing: 6) {
                                        AppleCachedImage(url: actor.profileUrl.flatMap(URL.init(string:))) { image in
                                            image.resizable().scaledToFill()
                                        } placeholder: {
                                            Circle().fill(AppleAccessTheme.surface)
                                                .overlay(Image(systemName: "person.fill").foregroundStyle(.secondary))
                                        }.frame(width: 56, height: 56).clipShape(Circle())
                                            .overlay(Circle().strokeBorder(focusBinding.wrappedValue == identifier ? AppleAccessTheme.accent : .clear, lineWidth: 2))
                                        Text(actor.name).font(AppleTypography.caption).foregroundStyle(AppleAccessTheme.text).lineLimit(2)
                                            .frame(minHeight: 52, alignment: .top).multilineTextAlignment(.center)
                                    }.frame(maxWidth: .infinity)
                                }.buttonStyle(TVSearchCastButtonStyle()).focused(focusBinding, equals: identifier)
                                    .accessibilityLabel(actor.name).accessibilityIdentifier("search.preview.cast.\(actor.id)")
                                    .onMoveCommand { direction in
                                        if direction == .left, actor.id == currentCast.first?.id { focusBinding.wrappedValue = "grid_\(row.id)" }
                                    }
                            }
                        }
                    }
                } else if loading {
                    ProgressView().accessibilityLabel("Loading cast")
                }
            }.frame(maxWidth: .infinity, alignment: .leading).padding(.bottom, 8)
        }.scrollIndicators(.hidden).clipped().frame(width: 550).focusSection().accessibilityIdentifier("search.preview")
            .task(id: previewKey) {
                guard !trailer.expanded, !trailer.handoff else { return }
                trailer.stop()
                guard phase == .active, let row = selected, ["movie", "tv"].contains(row.mediaType) else { return }
                if preview.trailers && !voiceOver {
                    trailer.start(row, manual: false, sound: preview.sound, delay: preview.delay)
                }


            }
            .onChange(of: phase) { _, value in if value != .active { trailer.stop() } }
            .onDisappear { if !trailer.expanded { trailer.stop() } }
            .onPlayPauseCommand {
                guard let row = selected else { return }
                trailer.start(row, manual: true, sound: true, delay: 0)
            }
            .fullScreenCover(isPresented: $trailer.expanded, onDismiss: {
                if selected?.id != trailer.rowID || !preview.trailers { trailer.stop() }
                else { trailer.player?.isMuted = !preview.sound; trailer.player?.play() }
            }) {
                if let player = trailer.player {
                    VideoPlayer(player: player).ignoresSafeArea()
                        .onAppear { player.isMuted = false; player.play() }
                        .onExitCommand { trailer.expanded = false }
                }
            }
            .sheet(isPresented: $trailer.handoff) {
                if let key = trailer.videoID { TVTrailerHandoff(videoID: key, title: trailer.title) }
            }
            .alert("No trailer available", isPresented: $trailer.unavailable) { Button("OK", role: .cancel) {} }
            .task(id: key) {
                loadedKey = nil; cast = []; detail = nil; loading = true
                let requested = key
                do {
                    try await Task.sleep(for: .milliseconds(250))
                    let item = try await AppleViewModels.shared.nativeFeatures().selectedPresentation(mediaId: row.targetId, type: row.mediaType, language: preferences.state.appLanguage.code)
                    guard !Task.isCancelled, requested == key else { return }
                    detail = item; cast = Array((item?.cast ?? []).prefix(4)); loadedKey = requested; loading = false
                } catch {
                    guard !Task.isCancelled, requested == key else { return }
                    loading = false
                }
            }
            .task(id: "artwork:\(key)") {
                alternateArtwork = []; artworkKey = nil
                let requested = key
                do {
                    try await Task.sleep(for: .milliseconds(250))
                    let images = try await AppleViewModels.shared.nativeFeatures().mediaArtwork(mediaId: row.targetId, type: row.mediaType, landscape: true, language: preferences.state.appLanguage.code)
                    guard !Task.isCancelled, requested == key else { return }
                    alternateArtwork = images; artworkKey = requested
                } catch { /* The supplied backdrop and neutral placeholder remain available. */ }
            }
    }
}

private struct TVSearchCastButtonStyle: ButtonStyle {
    func makeBody(configuration: Configuration) -> some View { configuration.label.focusEffectDisabled() }
}

struct TVSearchStyle: ButtonStyle {
    var selected = false
    var row = false
    @Environment(\.isFocused) var focused
    func makeBody(configuration: Configuration) -> some View {
        configuration.label.font(.system(size: row ? 29 : 26, weight: .medium))
            .lineLimit(1).minimumScaleFactor(0.78)
            .foregroundStyle(focused || selected ? AppleAccessTheme.accent : AppleAccessTheme.text)
            .padding(.horizontal, row ? 20 : 12).frame(height: row ? 78 : 64)
            .background(focused ? AppleAccessTheme.accent.opacity(0.13) : Color.clear, in: RoundedRectangle(cornerRadius: 12))
            .overlay(RoundedRectangle(cornerRadius: 12).stroke(focused ? AppleAccessTheme.accent : .clear, lineWidth: 3))
            .overlay(alignment: .bottom) {
                if selected && !row && !focused { Capsule().fill(AppleAccessTheme.accent).frame(height: 4).padding(.horizontal, 12) }
            }.focusEffectDisabled()
    }
}

struct TVSearchFacet: Identifiable {
    let id: String
    let name: String
    let value: String
    let options: [TVChoiceOption]
    init(_ id: String, _ name: String, _ value: String, _ options: [TVChoiceOption] = []) {
        self.id=id; self.name=name; self.value=value; self.options=options
    }
    var detail: String { options.first { $0.id == value }?.label ?? value }
}

struct TVSearchDrawer: View {
    let title: String
    let context: String
    let facets: [TVSearchFacet]
    let select: (String,String) -> Void
    let close: () -> Void
    var identifier = "search.filters"
    @FocusState private var focus: String?
    @State private var path: String?
    @State private var restore: String?
    private var current: TVSearchFacet? { facets.first { $0.id == path } }
    private func back() {
        if let path { restore=path; self.path=nil } else { close() }
    }
    private var choices: [TVSearchFacet] {
        guard let current else { return facets }
        return current.options.map { TVSearchFacet($0.id,$0.label,"") }
    }
    var body: some View {
        HStack(spacing: 0) {
            Spacer()
            VStack(alignment: .leading, spacing: 20) {
                Text(LocalizedStringKey(current?.name ?? title)).font(.system(size: 44,weight: .semibold))
                Text(context).lineLimit(1).foregroundStyle(.secondary).font(.system(size: 24))
                Divider()
                ScrollViewReader { proxy in
                    ScrollView {
                        LazyVStack(spacing: 7) {
                            ForEach(choices) { facet in
                                Button {
                                    if let page=current { select(page.id,facet.id);back() }
                                    else if facet.options.isEmpty { select(facet.id,"") }
                                    else { path=facet.id }
                                } label: {
                                    HStack(spacing: 16) {
                                        if title == "Recent searches" && facet.id.hasPrefix("history.") { Text(verbatim: facet.name) }
                                        else { Text(LocalizedStringKey(facet.name)) }
                                        Spacer()
                                        if let current {
                                            if current.value == facet.id { Image(systemName: "checkmark") }
                                        } else if !facet.options.isEmpty {
                                            Text(LocalizedStringKey(facet.detail)).font(.system(size: 24)).foregroundStyle(.secondary)
                                            Image(systemName:"chevron.right").font(.system(size: 20))
                                        } else if facet.id=="reset" { Image(systemName: "arrow.counterclockwise") }
                                    }
                                }.buttonStyle(TVSearchStyle(selected: current?.value==facet.id,row:true))
                                    .id(facet.id).focused($focus,equals:facet.id)
                                    .accessibilityIdentifier(identifier + "." + facet.id)
                            }
                        }.padding(5)
                    }.id(path ?? "root").task(id:path) {
                        let id = current.flatMap { $0.options.contains(where: { item in item.id == current?.value }) ? $0.value : choices.first?.id } ?? restore ?? choices.first?.id
                        guard let id else {return}
                        proxy.scrollTo(id,anchor:.center)
                        try? await Task.sleep(for:.milliseconds(80))
                        if !Task.isCancelled {focus=id}
                    }
                }
                Divider()
                HStack(spacing: 40) { Label("Choose",systemImage:"circle.circle");Label(LocalizedStringKey(current == nil ? "Close" : "Back"),systemImage:"chevron.backward.square") }
                    .foregroundStyle(.secondary).font(.system(size:23))
            }.padding(.horizontal,48).padding(.vertical,54).frame(width:690)
                .background(Color(red:0.085,green:0.094,blue:0.12))
        }.ignoresSafeArea().background(Color.black.opacity(0.65).ignoresSafeArea())
            .onExitCommand(perform:back)
    }
}
