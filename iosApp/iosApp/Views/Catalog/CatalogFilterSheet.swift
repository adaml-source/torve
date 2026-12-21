import SwiftUI
import shared

struct CatalogFilterSheet: View {
    let currentFilter: CatalogFilter
    let genres: [Genre]
    let mediaType: String
    let onApply: (CatalogFilter, Int32?) -> Void
    let onClear: () -> Void
    let extensionCatalogue: Bool
    let showGenre: Bool
    let usesImdbRating: Bool

    @Environment(\.dismiss) private var dismiss
    @State private var minRating: Float?
    @State private var yearFrom: String
    @State private var yearTo: String
    @State private var genreId: Int32?
    @State private var runtimeFilter: RuntimeFilter?
    @State private var sortBy: SortOption
    private let runtimeOptions: [RuntimeFilter?] = [nil, .short_, .standard, .long_]

    init(currentFilter: CatalogFilter, genres: [Genre], selectedGenreId: Int32?, mediaType: String, extensionCatalogue: Bool = false, showGenre: Bool = true, usesImdbRating: Bool = false, onApply: @escaping (CatalogFilter, Int32?) -> Void, onClear: @escaping () -> Void) {
        self.currentFilter = currentFilter
        self.genres = genres
        self.mediaType = mediaType
        self.onApply = onApply
        self.onClear = onClear
        self.extensionCatalogue = extensionCatalogue
        self.showGenre = showGenre
        self.usesImdbRating = usesImdbRating
        _minRating = State(initialValue: currentFilter.minRating?.floatValue)
        _yearFrom = State(initialValue: currentFilter.year.map { String($0.int32Value) } ?? "")
        _yearTo = State(initialValue: currentFilter.yearTo.map { String($0.int32Value) } ?? "")
        _genreId = State(initialValue: selectedGenreId)
        _runtimeFilter = State(initialValue: currentFilter.runtimeFilter)
        _sortBy = State(initialValue: currentFilter.sortBy)
    }

    var body: some View {
        NavigationStack {
            List {
                if showGenre { Section("Genre") {
                    Picker("Genre", selection: $genreId) {
                        Text("All genres").tag(nil as Int32?)
                        ForEach(genres, id: \.id) { genre in
                            AppleUIText(genre.name).tag(Optional(genre.id))
                        }
                    }
                    .accessibilityIdentifier("catalog.genre")
                } }

                Section {
                    yearField("From", text: $yearFrom)
                    yearField("Through", text: $yearTo)
                    if let yearError {
                        Text(yearError).font(.caption).foregroundStyle(.red)
                    }
                } header: {
                    AppleUIText(mediaType == "tv" ? "First aired year" : "Release year")
                } footer: {
                    Text("Leave either end blank for no limit. To choose one year, enter it in both fields.")
                }

                Section {
                    ForEach(extensionCatalogue ? [SortOption.popularityDesc, .imdbScoreDesc, .releaseDateDesc, .releaseDateAsc] : [.imdbScoreDesc, .popularityDesc, .voteAverageDesc, .voteCountDesc, .releaseDateDesc, .releaseDateAsc], id: \.self) { option in
                        Button {
                            sortBy = option
                        } label: {
                            HStack {
                                AppleUIText(extensionCatalogue && option == .popularityDesc ? "Extension order" : extensionCatalogue && !usesImdbRating && option == .imdbScoreDesc ? "Highest catalogue rating" : option.label)
                                Spacer()
                                if sortBy == option {
                                    Image(systemName: "checkmark")
                                        .foregroundColor(SVColor.amber)
                                }
                            }
                        }
                        .foregroundColor(SVColor.onSurface)
                    }
                } header: { Text("Sort By") } footer: {
                    if extensionCatalogue {
                        Text("Genre is requested from your extension. Other filters apply to the titles it returns.")
                    } else {
                        Text("Ordering applies to each page returned by Trakt. Discovery rankings can differ from earlier versions.")
                    }
                }

                Section {
                    HStack {
                        AppleUIText(minRating != nil ? String(format: "%.1f+ / 10", minRating!) : "Any")
                        Spacer()
                        Stepper("Minimum rating", value: Binding(
                            get: { Double(minRating ?? 0) },
                            set: { minRating = $0 > 0 ? Float($0) : nil }
                        ), in: 0...9.5, step: 0.5)
                            .labelsHidden()
                            .accessibilityIdentifier("catalog.rating")
                    }
                } header: { AppleUIText(extensionCatalogue && !usesImdbRating ? "Minimum catalogue rating" : "Minimum IMDb Rating") }
                Section {
                    Button("Clear filters") { onClear(); dismiss() }
                }

                Section("Runtime") {
                    ForEach(0..<runtimeOptions.count, id: \.self) { index in
                        let option = runtimeOptions[index]
                        Button {
                            runtimeFilter = option
                        } label: {
                            HStack {
                                AppleUIText(option?.label ?? "Any")
                                Spacer()
                                if runtimeFilter == option {
                                    Image(systemName: "checkmark").foregroundColor(SVColor.amber)
                                }
                            }
                        }
                        .foregroundColor(SVColor.onSurface)
                    }
                }
            }
            .localizedNavigationTitle("Filters")
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button("Cancel") { dismiss() }
                }
                ToolbarItem(placement: .confirmationAction) {
                    Button("Apply") {
                        let filter = CatalogFilter(
                            minRating: minRating.map { KotlinFloat(value: $0) },
                            ratingSource: .imdb,
                            year: Int32(yearFrom).map { KotlinInt(value: $0) },
                            yearTo: Int32(yearTo).map { KotlinInt(value: $0) },
                            runtimeFilter: runtimeFilter,
                            sortBy: sortBy
                        )
                        onApply(filter, genreId)
                        dismiss()
                    }
                    .foregroundColor(SVColor.amber)
                    .disabled(yearError != nil)
                }
            }
        }
    }

    private var yearError: String? {
        let upperBound = Calendar.current.component(.year, from: Date()) + 5
        for value in [yearFrom, yearTo] where !value.isEmpty {
            guard value.count == 4, let year = Int(value), (1874...upperBound).contains(year) else {
                return "Enter a four-digit year between 1874 and \(upperBound)."
            }
        }
        if let start = Int(yearFrom), let end = Int(yearTo), start > end {
            return "The end year must be the same as or later than the start year."
        }
        return nil
    }

    private func yearField(_ label: String, text: Binding<String>) -> some View {
        HStack {
            AppleUIText(label)
            TextField("Any", text: text)
                .multilineTextAlignment(.trailing)
                .accessibilityLabel(label + " year")
                #if os(iOS)
                .keyboardType(.numberPad)
                #endif
                .onChange(of: text.wrappedValue) { _, value in
                    text.wrappedValue = String(value.filter { $0.isNumber }.prefix(4))
                }
        }
    }
}
