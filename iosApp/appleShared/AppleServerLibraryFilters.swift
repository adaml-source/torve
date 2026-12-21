import SwiftUI
import shared

/// Native controls share the same atomic filter query on iPhone, iPad and Apple TV.
struct AppleServerLibraryFilters: View {
    let options: ServerLibraryFilterOptions
    let loading: Bool
    let error: String?
    var contentFilters = true
    let retry: () -> Void
    let apply: (ServerLibraryFilters, String, String) -> Void
    @Environment(\.dismiss) private var dismiss
    @Environment(\.locale) private var locale
    @State private var from: String
    @State private var through: String
    @State private var genre: String
    @State private var imdb: String
    @State private var watched: String
    @State private var type: String

    init(query: ServerLibraryQuery, options: ServerLibraryFilterOptions, loading: Bool, error: String?, contentFilters: Bool = true,
         retry: @escaping () -> Void, apply: @escaping (ServerLibraryFilters, String, String) -> Void) {
        self.options = options; self.loading = loading; self.error = error; self.contentFilters = contentFilters
        self.retry = retry; self.apply = apply
        _from = State(initialValue: query.filters.fromYear?.stringValue ?? "")
        _through = State(initialValue: query.filters.throughYear?.stringValue ?? "")
        _genre = State(initialValue: query.filters.genre ?? "")
        _imdb = State(initialValue: query.filters.minImdbScore.map { String($0.doubleValue) } ?? "")
        _watched = State(initialValue: query.watched); _type = State(initialValue: query.type)
    }
    private func local(_ key: String) -> String { appleLocalizedString(key, language: locale.language.languageCode?.identifier ?? "en") }
    private var years: [(String, String)] {
        let provided = options.years.map { $0.intValue }
        let values = provided.isEmpty ? Array((1900...(Calendar.current.component(.year, from: Date()) + 2)).reversed()) : provided
        return [("", local("Any"))] + Array(Set(values + [Int(from), Int(through)].compactMap { $0 })).sorted(by: >).map { (String($0), String($0)) }
    }
    var body: some View {
        NavigationStack {
            List {
                if contentFilters {
                    Section {
                        choice("Genre", selection: $genre, options: [("", local("All genres"))] + options.genres.map { ($0.key, $0.title) })
                        choice("Release year from", selection: $from, options: years)
                        choice("Release year through", selection: $through, options: years)
                        choice("Minimum IMDb rating", selection: $imdb, options: [("", local("Any"))] + (1...20).map {
                            let value = Double($0) / 2; return (String(value), String(format: "%.1f / 10", locale: locale, value))
                        })
                    } footer: { AppleUIText("Use the IMDb score shown on posters. Titles without an IMDb score are excluded when a minimum is selected.") }
                }
                Section {
                    choice("Watch status", selection: $watched, options: [("all", local("All titles")), ("unwatched", local("Unwatched")), ("watched", local("Watched"))])
                    if contentFilters {
                        choice("Content type", selection: $type, options: [("all", local("All types")), ("movie", local("Movies")), ("show", local("TV shows"))])
                    }
                }
                if loading { ProgressView(local("Loading years and genres…")) }
                if error != nil {
                    Section { AppleUIText("Couldn’t load filter options. Try again."); Button(local("Try again"), action: retry) }
                }
                Button(local("Clear filters")) { from = ""; through = ""; genre = ""; imdb = ""; watched = "all"; type = "all" }
                    .accessibilityIdentifier("library.server.filters.clear")
            }
            .navigationTitle(local("Filter library"))
            .toolbar {
                ToolbarItem(placement: .cancellationAction) { Button(local("Cancel")) { dismiss() } }
                ToolbarItem(placement: .confirmationAction) {
                    Button(local("Apply")) {
                        let first = Int32(from), last = Int32(through)
                        apply(ServerLibraryFilters(fromYear: first.map { KotlinInt(int: $0) }, throughYear: last.map { KotlinInt(int: $0) },
                            genre: genre.isEmpty ? nil : genre, minImdbScore: Double(imdb).map { KotlinDouble(double: $0) }), watched, type)
                        dismiss()
                    }.accessibilityIdentifier("library.server.filters.apply")
                }
            }
        }
        .onChange(of: from) { _, value in if let first = Int(value), let last = Int(through), first > last { through = "" } }
        .onChange(of: through) { _, value in if let last = Int(value), let first = Int(from), last < first { from = "" } }
        .accessibilityIdentifier("library.server.filters.dialog")
    }
    @ViewBuilder private func choice(_ title: String, selection: Binding<String>, options: [(String, String)]) -> some View {
        #if os(tvOS)
        TVChoicePicker(title: local(title), identifier: "library.server.filters." + title,
            selection: selection, options: options.map { TVChoiceOption(id: $0.0, label: $0.1) }, settingsRow: true)
        #else
        Picker(local(title), selection: selection) { ForEach(options, id: \.0) { key, label in Text(label).tag(key) } }
            .accessibilityIdentifier("library.server.filters." + title)
        #endif
    }
}
