import SwiftUI
import UIKit
import shared

struct TVPersonScreen: View {
    let personID: Int32
    private let vm = AppleViewModels.shared.resolve(name: "PersonViewModel") as! PersonViewModel
    @State private var state: PersonUiState?
    @State private var collector: Closeable?
    @State private var selected: MediaItem?
    @State private var savedCreditFocus: String?
    @State private var contentType = "roles"
    @State private var creditSort = "popular"
    @StateObject private var grid = ApplePosterGridState(page: "person")
    @ObservedObject private var preferences = ApplePreferencesStore.shared
    @ObservedObject private var preview = TVFocusPreviewStore.shared
    @State private var showFullBiography = false
    @FocusState private var focus: String?
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @State private var visibleRow: Int?
    @Environment(\.dismiss) private var dismiss
    private var personTitle: String {
        let name = state?.personName.trimmingCharacters(in: .whitespacesAndNewlines) ?? ""
        return name.isEmpty ? "Person" : name
    }
    var body: some View {
        GeometryReader { geometry in
        let availableWidth = geometry.size.width - 208
        let columns = grid.count == 0 ? max(1, Int((availableWidth + 28) / 202)) : grid.count
        let cellWidth = max(1, (availableWidth - CGFloat(columns - 1) * 28) / CGFloat(columns))
        let cardWidth = min(cellWidth, 190)
        let credits = PersonFilmographyPolicy.shared.items(credits: state?.credits ?? [], filter: contentType, sort: creditSort)
        ScrollViewReader { scroll in
            VStack(alignment: .leading, spacing: 16) {
                HStack {
                    AppleCachedImage(url: state?.profileUrl.flatMap(URL.init(string:))) { image in image.resizable().scaledToFill() } placeholder: { Color.clear }
                        .frame(width: 64, height: 76).clipShape(RoundedRectangle(cornerRadius: 12))
                    VStack(alignment: .leading, spacing: 6) {
                    AppleUIText(personTitle).font(AppleTypography.title.bold())
                        .accessibilityIdentifier("person.title")
                    AppleUIText("Filmography · \(credits.count) titles").font(AppleTypography.caption).foregroundStyle(.secondary)
                    }
                    Spacer()
                    Button("Close") { dismiss() }.focused($focus, equals: "close")
                        .accessibilityIdentifier("person.close")
                        .onMoveCommand { direction in
                            if direction == .down { focus = "filter_\(contentType)" }
                        }
                }.padding(.horizontal, 24).padding(.vertical, 16).modifier(AppleGlassSurface(radius: 22, interactive: false)).focusSection()
                HStack(spacing: 16) {
                    ForEach(["roles", "movies", "tv", "other"], id: \.self) { type in
                        Button(LocalizedStringKey(type == "roles" ? "Acting roles" : type == "movies" ? "Movies" : type == "tv" ? "TV shows" : "Appearances & extras")) { contentType = type }
                            .buttonStyle(AppleAccessButtonStyle(tone: contentType == type ? .primary : .quiet))
                            .focused($focus, equals: "filter_\(type)")
                            .accessibilityIdentifier("person.filter.\(type)")
                            .onMoveCommand { direction in
                                if direction == .down { focus = state?.biography.isEmpty == false ? "biography" : "grid.person.columns" }
                            }
                    }
                    Button(creditSort == "popular" ? "Sort: Popular" : creditSort == "newest" ? "Sort: Newest" : "Sort: Highest rated") {
                        creditSort = creditSort == "popular" ? "newest" : creditSort == "newest" ? "rating" : "popular"
                    }.accessibilityIdentifier("person.sort").focused($focus, equals: "sort")
                    Spacer()
                    if !preview.enabled("page:people") {
                    ApplePosterGridControl(layout: grid, focusBinding: $focus)
                        .onMoveCommand { direction in
                            if direction == .down {
                                if state?.biography.isEmpty == false { focus = "biography" }
                                else if let first = credits.first { focus = "credit_\(first.appleGridID)" }
                            }
                            if direction == .up { focus = "filter_\(contentType)" }
                        }
                    }
                }.padding(.horizontal, 32).focusSection()
                GeometryReader { viewport in
                ScrollView {
                    VStack(alignment: .leading, spacing: 12) {
                        if state?.isLoading == true { ProgressView() }
                        if let error = state?.error {
                            AppleUIText(error).foregroundStyle(.secondary)
                            Button("Retry") { vm.loadPerson(personId: personID) }
                        }
                        if let state, !state.biography.isEmpty {
                            HStack(alignment: .top, spacing: 24) {
                            if showFullBiography {
                                AppleTVReadableText(text: state.biography, identifier: "person.biography.text", prefix: "biography_body",
                                    upTarget: "biography", downTarget: credits.first.map { "credit_\($0.appleGridID)" }, font: .system(size: 21), focus: $focus)
                            } else {
                            Text(state.biography).font(AppleTypography.caption).foregroundStyle(AppleAccessTheme.muted)
                                .lineLimit(showFullBiography ? nil : 1).fixedSize(horizontal: false, vertical: true)
                                .frame(maxWidth: .infinity, alignment: .leading).accessibilityIdentifier("person.biography")
                            }
                            Button(showFullBiography ? "Show less" : "Read biography") { showFullBiography.toggle() }
                                .focused($focus, equals: "biography").accessibilityIdentifier("person.biography.toggle").fixedSize()
                                .onMoveCommand { direction in
                                    if direction == .up { focus = "filter_\(contentType)" }
                                    if direction == .down {
                                        if showFullBiography { focus = "biography_body" }
                                        else if let first = credits.first { focus = "credit_\(first.appleGridID)" }
                                    }
                                }
                            }
                        }
                        if !credits.isEmpty {
                            if preview.enabled("page:people") {
                                TVFocusPreviewRows(rows: credits.map { TVRow.preview(item: $0) }, prefix: "credit", focus: $focus, availability: { row in credits.first { $0.appleGridID == row.id } }) { row in
                                    savedCreditFocus = "credit_" + row.id; selected = credits.first { $0.appleGridID == row.id }
                                }
                            } else {
                            LazyVStack(alignment: .leading, spacing: 12) {
                                ForEach(0..<((credits.count + columns - 1) / columns), id: \.self) { row in
                                    HStack(alignment: .top, spacing: 28) {
                                    ForEach(Array(credits.dropFirst(row * columns).prefix(columns)), id: \.appleGridID) { item in
                                    AppleMediaCard(title: item.title, artwork: item.posterUrl, releaseYear: item.year?.intValue, width: 190, gridWidth: cardWidth,
                                mediaID: item.tmdbId.map { String($0.int32Value) } ?? item.id,
                                mediaType: item.type == .series ? "tv" : "movie",
                                        focusBinding: $focus, focusID: "credit_\(item.appleGridID)", focusScaleLimit: 1.04) {
                                        savedCreditFocus = "credit_\(item.appleGridID)"; selected = item
                                    }.id("credit_\(item.appleGridID)").accessibilityIdentifier("person.credit.\(item.appleGridID)").accessibilityValue(item.type == .series ? "TV show" : "Movie")
                                    }
                                    Spacer(minLength: 0)
                                    }.padding(.top, 12).padding(.bottom, 8).id("person.row.\(row)").focusSection()
                                }
                            }
                            }
                        } else if state?.isLoading == false && state?.error == nil {
                            Text("No credits match this filter.").font(AppleTypography.body).foregroundStyle(.secondary)
                        }
                    }.padding(.horizontal, 32).padding(.vertical, 24)
                        .padding(.bottom, preview.enabled("page:people") ? 0 : max(0, viewport.size.height - (cardWidth / preferences.cardAspect * 1.12 + 160))).id("person.intro")
                }.clipped()
                .onChange(of: contentType) { _, _ in
                    visibleRow = nil; savedCreditFocus = nil
                    scroll.scrollTo("person.intro", anchor: .top)
                }
                .onChange(of: creditSort) { _, _ in
                    visibleRow = nil; savedCreditFocus = nil
                    scroll.scrollTo("person.intro", anchor: .top)
                }
                .onChange(of: grid.count) { _, _ in
                    visibleRow = nil
                    scroll.scrollTo("person.intro", anchor: .top)
                }
                .onChange(of: focus) { _, value in
                    guard let value, value.hasPrefix("credit_"),
                          let index = credits.firstIndex(where: { value == "credit_\($0.appleGridID)" }) else { return }
                    if preview.enabled("page:people") {
                        scroll.scrollTo("focusPreview.credit.\(index / 6)", anchor: .top); return
                    }
                    let row = index / columns
                    guard visibleRow != row else { return }
                    visibleRow = row
                    withAnimation(reduceMotion ? nil : .easeOut(duration: 0.18)) { scroll.scrollTo("person.row.\(row)", anchor: .top) }
                }
                }
            }
                .padding(TVLayout.pageInset)
        }
        }.frame(maxWidth: .infinity, maxHeight: .infinity)
            .applePersonalBackground().ignoresSafeArea().buttonStyle(AppleAccessButtonStyle())
            .accessibilityElement(children: .contain).accessibilityIdentifier("person.page")
            .onExitCommand { dismiss() }
            .onAppear {
                grid.restore()
                focus = "close"
                vm.loadPerson(personId: personID)
                collector = FlowCollectorHelper.shared.collect(flow: vm.state) { value in
                    Task { @MainActor in
                        let next = value as? PersonUiState
                        if state?.isLoading != false && next?.isLoading == false,
                           next?.error == nil, next?.credits.isEmpty == false,
                           PersonFilmographyPolicy.shared.items(credits: next?.credits ?? [], filter: "roles", sort: "popular").isEmpty {
                            contentType = "other"
                        }
                        state = next
                    }
                }
            }.onDisappear { collector?.close(); collector = nil }
            .sheet(isPresented: Binding(get: { selected != nil }, set: { if !$0 { selected = nil } }),
                   onDismiss: { focus = savedCreditFocus ?? "close" }) {
                if let selected { TelevisionRoot(initialItem: selected) }
            }
    }
}
