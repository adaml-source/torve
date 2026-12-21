import SwiftUI
import shared

struct PersonScreen: View {
    let personId: Int32
    @StateObject private var wrapper = PersonViewModelWrapper()
    @Environment(AppRouter.self) private var router
    @State private var creditFilter = "roles"
    @State private var creditSort = "imdb"
    @State private var biographyExpanded = false

    var body: some View {
        Group {
            if wrapper.state.isLoading {
                VStack {
                    Spacer()
                    ProgressView().tint(SVColor.amber).scaleEffect(1.2)
                    Spacer()
                }
                .frame(maxWidth: .infinity)
            } else if let error = wrapper.state.error {
                VStack(spacing: 12) {
                    Image(systemName: "person.crop.circle.badge.exclamationmark")
                        .font(.largeTitle)
                        .foregroundColor(SVColor.error)
                    AppleUIText(error)
                        .foregroundColor(SVColor.error)
                        .multilineTextAlignment(.center)
                        .padding(.horizontal)
                    Button("Try again") { wrapper.retryPerson(personId: personId) }
                        .accessibilityIdentifier("person.retry")
                }
            } else {
                personContent()
            }
        }
        .navigationBarTitleDisplayMode(.inline)
        .navigationTitle(wrapper.state.personName)
        .applePersonalBackground()
        .task(id: personId) { wrapper.loadPerson(personId: personId) }
        .onChange(of: wrapper.state.isCreditsLoading) { _, loading in
            if !loading && wrapper.state.error == nil && !wrapper.state.credits.isEmpty && PersonFilmographyPolicy.shared.items(credits: wrapper.state.credits, filter: "roles", sort: "popular").isEmpty {
                creditFilter = "other"
            }
        }
    }

    // MARK: - Content

    @ViewBuilder
    private func personContent() -> some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 16) {
                // Profile header
                profileHeader()

                // Biography
                if !wrapper.state.biography.isEmpty {
                    VStack(alignment: .leading, spacing: 8) {
                        HStack {
                            Text("Biography").font(.headline)
                            Spacer()
                            if wrapper.state.biography.count > 240 {
                                Button(biographyExpanded ? "Show less" : "Read more") { biographyExpanded.toggle() }
                                    .accessibilityIdentifier("person.biography.toggle")
                            }
                        }.padding(.horizontal)
                        Text(wrapper.state.biography)
                            .font(.body)
                            .foregroundColor(SVColor.onSurfaceVariant)
                            .lineLimit(biographyExpanded ? nil : 6).fixedSize(horizontal: false, vertical: true)
                            .accessibilityIdentifier("person.biography.text")
                            .padding(.horizontal)
                    }
                }

                if wrapper.state.isCreditsLoading { ProgressView("Loading filmography…").padding(.horizontal) }
                if let error = wrapper.state.creditsError {
                    VStack(alignment: .leading, spacing: 8) {
                        AppleUIText(error).font(.callout).foregroundStyle(.secondary)
                        Button("Try again") { wrapper.retryPerson(personId: personId) }
                    }.padding(.horizontal)
                }
                // Filmography
                let credits = PersonFilmographyPolicy.shared.items(credits: wrapper.state.credits as? [MediaItem] ?? [], filter: creditFilter, sort: creditSort)
                HStack {
                    Picker("Credits", selection: $creditFilter) {
                        Text("Acting roles").tag("roles")
                        Text("Movies").tag("movies")
                        Text("TV shows").tag("tv")
                        Text("Appearances & extras").tag("other")
                    }.accessibilityIdentifier("person.filter")
                    Spacer()
                    Picker("Sort", selection: $creditSort) {
                        Text("Highest IMDb rating").tag("imdb")
                        Text("Popular").tag("popular")
                        Text("Newest").tag("newest")
                        Text("Highest TMDB rating").tag("rating")
                    }.accessibilityIdentifier("person.sort")
                }.pickerStyle(.menu).padding(.horizontal)
                if !credits.isEmpty {
                    VStack(alignment: .leading, spacing: 8) {
                        SectionHeader(title: "Filmography")
                        HorizontalShelf(items: credits) { item in
                            router.navigate(to: .media(item))
                        }
                    }
                } else if !wrapper.state.isCreditsLoading && wrapper.state.creditsError == nil {
                    Text("No credits match this filter.").foregroundStyle(.secondary).padding()
                }
            }
            .padding(.vertical)
        }
    }

    // MARK: - Profile Header

    @ViewBuilder
    private func profileHeader() -> some View {
        HStack(alignment: .top, spacing: 16) {
            // Profile image
            AppleCachedImage(url: URL(string: wrapper.state.profileUrl ?? "")) { phase in
                switch phase {
                case .success(let image):
                    image
                        .resizable()
                        .scaledToFill()
                default:
                    Circle()
                        .fill(SVColor.surfaceVariant)
                        .overlay {
                            Text(String(wrapper.state.personName.prefix(1)))
                                .font(.title)
                                .foregroundColor(SVColor.onSurfaceVariant)
                        }
                }
            }
            .frame(width: 100, height: 100)
            .clipShape(Circle())

            // Info
            VStack(alignment: .leading, spacing: 6) {
                Text(wrapper.state.personName)
                    .font(.title2)
                    .fontWeight(.bold)
                    .foregroundColor(SVColor.onSurface)

                if !wrapper.state.knownFor.isEmpty {
                    HStack(spacing: 4) {
                        Image(systemName: "star.circle.fill")
                            .font(.caption)
                            .foregroundColor(SVColor.amber)
                        Text(wrapper.state.knownFor)
                            .font(.subheadline)
                            .foregroundColor(SVColor.onSurfaceVariant)
                    }
                }

                let credits = PersonFilmographyPolicy.shared.items(credits: wrapper.state.credits as? [MediaItem] ?? [], filter: creditFilter, sort: creditSort)
                if !credits.isEmpty {
                    AppleUIText("\(credits.count) credits")
                        .font(.caption)
                        .foregroundColor(SVColor.onSurfaceVariant)
                }
            }

            Spacer()
        }
        .padding(.horizontal)
    }
}
