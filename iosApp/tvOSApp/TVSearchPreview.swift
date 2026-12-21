import SwiftUI
import shared

/// The selected title owns its cast lookup so a late response cannot show another title's actors.
struct TVSearchPreview: View {
    let row: TVRow
    var focusBinding: FocusState<String?>.Binding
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
                AppleMediaArtwork(candidates: artworkCandidates, mediaID: nil, mediaType: row.mediaType, landscape: true)
                    .id(key).frame(width: 280, height: 158).clipped().clipShape(RoundedRectangle(cornerRadius: 12))
                    .accessibilityElement(children: .ignore).accessibilityLabel("\(row.title) artwork")
                    .accessibilityIdentifier("search.preview.artwork")
                Text(row.title).font(AppleTypography.title3).lineLimit(2)
                HStack(spacing: 12) {
                    if let year = row.year {
                        Text(String(year)).font(AppleTypography.caption).foregroundStyle(.secondary)
                            .accessibilityIdentifier("search.preview.year")
                    }
                    if let currentDetail { AppleDetailRatings(item: currentDetail, compact: true) }
                    else { AppleRatingRow(values: row.ratings.map { AppleRatingValue(provider: $0.provider, value: $0.value) }, compact: true) }
                }
                if let currentDetail, !currentDetail.genres.isEmpty {
                    LazyVGrid(columns: [GridItem(.adaptive(minimum: 100))], alignment: .leading, spacing: 10) {
                        ForEach(Array(currentDetail.genres.prefix(4)), id: \.id) { genre in
                            Text(genre.name).font(TVLayout.compactFont).foregroundStyle(AppleAccessTheme.text)
                                .padding(.horizontal, 12).padding(.vertical, 8)
                                .modifier(AppleGlassSurface(radius: 16, interactive: false))
                        }
                    }.accessibilityIdentifier("search.preview.genres")
                }
                if let overview = currentDetail?.overview ?? row.overview, !overview.isEmpty {
                    Text(overview).font(AppleTypography.caption).foregroundStyle(.secondary).lineLimit(8)
                        .fixedSize(horizontal: false, vertical: true).accessibilityIdentifier("search.preview.overview")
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
        }.scrollIndicators(.hidden).clipped().frame(width: 280).focusSection().accessibilityIdentifier("search.preview")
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
