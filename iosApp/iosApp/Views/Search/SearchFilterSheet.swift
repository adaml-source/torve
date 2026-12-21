import SwiftUI
import shared

struct SearchFilterSheet: View {
    @ObservedObject var wrapper: SearchViewModelWrapper
    @Environment(\.dismiss) private var dismiss
    @State private var type = "all"
    @State private var minimum: Float = 0
    @State private var tmdb: Float = 0
    @State private var genres: Set<Int32> = []
    @State private var showAllGenres = false
    @State private var runtime = ""
    @State private var certification = ""
    @State private var country = "US"
    @State private var from = ""
    @State private var to = ""
    @State private var sort = "RELEVANCE"
    init(wrapper: SearchViewModelWrapper) {
        self.wrapper = wrapper
        let f = wrapper.state.filter
        _type = State(initialValue: f.mediaType ?? "all")
        _minimum = State(initialValue: f.minImdbScore?.floatValue ?? 0)
        _tmdb = State(initialValue: f.minTmdbScore?.floatValue ?? 0)
        _genres = State(initialValue: Set(f.genreIds.map { $0.int32Value }))
        _runtime = State(initialValue: f.runtimeFilter?.name ?? "")
        _certification = State(initialValue: f.certification ?? "")
        _country = State(initialValue: f.certificationCountry)
        _from = State(initialValue: f.yearFrom?.stringValue ?? "")
        _to = State(initialValue: f.yearTo?.stringValue ?? "")
        _sort = State(initialValue: f.sortBy.name)
    }
    private var allGenres: [Genre] { AppleViewModels.shared.nativeFeatures().searchGenres(type: type) }
    private var visibleGenres: [Genre] { showAllGenres ? allGenres : allGenres.enumerated().filter { $0.offset < 6 || genres.contains($0.element.id) }.map(\.element) }
    private var validYears: Bool {
        let start = from.isEmpty ? 1 : Int(from) ?? -1
        let end = to.isEmpty ? 9999 : Int(to) ?? -1
        return start > 0 && end > 0 && start <= end && start <= 9999 && end <= 9999
    }
    var body: some View {
        NavigationStack {
            Form {
                Picker("Content", selection: $type) { Text("All").tag("all"); Text("Movies").tag("movie"); Text("TV Shows").tag("tv") }.pickerStyle(.segmented)
                Section("Minimum rating") {
                    ratingChoices("TMDB", value: $tmdb)
                    ratingChoices("IMDb", value: $minimum)
                    if minimum > 0 { Text("IMDb filtering requires data from your rating provider. TMDB ratings work with the catalogue.").font(.caption).foregroundStyle(.secondary) }
                }
                Section("Genres · match any selected") {
                    LazyVGrid(columns: [GridItem(.adaptive(minimum: 100))], spacing: 8) {
                        ForEach(visibleGenres, id: \.id) { genre in
                            Button { if genres.contains(genre.id) { genres.remove(genre.id) } else { genres.insert(genre.id) } } label: {
                                Text(LocalizedStringKey(genre.name)).font(.caption.weight(.medium)).frame(maxWidth: .infinity, minHeight: 44)
                                    .background(genres.contains(genre.id) ? AppleAccessTheme.accent.opacity(0.2) : Color.primary.opacity(0.05), in: Capsule())
                            }.buttonStyle(.plain).foregroundStyle(genres.contains(genre.id) ? AppleAccessTheme.accent : Color.primary)
                                .accessibilityAddTraits(genres.contains(genre.id) ? .isSelected : [])
                        }
                    }
                    Button(showAllGenres ? "Show fewer genres" : "All genres (\(allGenres.count))") { showAllGenres.toggle() }.font(.subheadline)
                }
                Section("Release years") {
                    HStack { TextField("From", text: $from).keyboardType(.numberPad); Text("to").foregroundStyle(.secondary); TextField("To", text: $to).keyboardType(.numberPad) }
                    if !validYears { Text("Enter a valid year range, with From before To.").font(.caption).foregroundStyle(.red) }
                }
                Section("Certification") {
                    Picker("Country", selection: $country) { Text("United States").tag("US"); Text("Germany").tag("DE"); Text("United Kingdom").tag("GB"); Text("France").tag("FR"); Text("Australia").tag("AU") }
                    Picker("Rating", selection: $certification) { Text("Any certification").tag(""); ForEach(AppleViewModels.shared.nativeFeatures().searchCertifications(type: type, country: country), id: \.self) { Text($0).tag($0) } }
                }
                Picker("Runtime", selection: $runtime) { Text("Any length").tag(""); Text("Under 90 minutes").tag("SHORT"); Text("90–150 minutes").tag("STANDARD"); Text("Over 150 minutes").tag("LONG") }
                Picker("Sort by", selection: $sort) {
                    Text("Best match").tag("RELEVANCE")
                    Text("Highest IMDb rating").tag("IMDB_SCORE_DESC"); Text("Popularity").tag("POPULARITY_DESC")
                    Text("Highest TMDB rating").tag("VOTE_AVERAGE_DESC"); Text("Newest").tag("RELEASE_DATE_DESC"); Text("Oldest").tag("RELEASE_DATE_ASC")
                }
                Button("Reset filters") { wrapper.viewModel.clearFilters(); dismiss() }
            }.localizedNavigationTitle("Search filters").navigationBarTitleDisplayMode(.inline).tint(AppleAccessTheme.accent).toolbar {
                ToolbarItem(placement: .cancellationAction) { Button("Cancel") { dismiss() } }
                ToolbarItem(placement: .confirmationAction) { Button("Apply") {
                    AppleViewModels.shared.nativeFeatures().searchFilterAdvanced(vm: wrapper.viewModel, type: type, imdb: minimum, tmdb: tmdb, from: Int32(from) ?? 0, to: Int32(to) ?? 0, sort: sort, genres: genres.sorted().map(String.init).joined(separator: ","), runtime: runtime, certification: certification, country: country); dismiss()
                }.disabled(!validYears) }
            }.onChange(of: country) { _, _ in certification = "" }.onChange(of: type) { _, _ in certification = "" }
        }
    }
    private func ratingChoices(_ title: String, value: Binding<Float>) -> some View {
        VStack(alignment: .leading, spacing: 6) {
            Text(title).font(.subheadline.weight(.medium))
            ScrollView(.horizontal, showsIndicators: false) {
                HStack(spacing: 6) {
                    ForEach([Float(0), 5, 6, 7, 8, 9, 9.5], id: \.self) { score in
                        Button { value.wrappedValue = score } label: {
                            AppleUIText(score == 0 ? "Any" : String(format: "%g+", score)).font(.caption.weight(.medium)).frame(minWidth: 44, minHeight: 44)
                                .background(value.wrappedValue == score ? AppleAccessTheme.accent.opacity(0.2) : Color.primary.opacity(0.05), in: Capsule())
                        }.buttonStyle(.plain).foregroundStyle(value.wrappedValue == score ? AppleAccessTheme.accent : Color.primary)
                            .accessibilityLabel(title + (score == 0 ? " any rating" : String(format: " %g or higher", score)))
                            .accessibilityAddTraits(value.wrappedValue == score ? .isSelected : [])
                    }
                }
            }
        }.padding(.vertical, 4)
    }
}
