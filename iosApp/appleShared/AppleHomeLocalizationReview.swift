#if DEBUG
import SwiftUI
import shared

/// Real populated imported cards, production renderers and live public metadata.
/// The stored French/English poster URLs intentionally remain populated.
struct AppleHomeLocalizationReview: View {
    @ObservedObject private var preferences = ApplePreferencesStore.shared
    #if os(iOS)
    @State private var router = AppRouter()
    @StateObject private var home = HomeViewModelWrapper()
    @StateObject private var watching = WatchingHubViewModelWrapper()
    @StateObject private var channels = ChannelsViewModelWrapper()
    #endif
    @State private var headings = false
    #if os(tvOS)
    @FocusState private var focus: String?
    #endif

    private static func item(_ id: String, _ title: String, _ poster: String) -> MediaItem {
        MediaItem(id: id, tmdbId: Int32(id).map { KotlinInt(int: $0) }, imdbId: nil, type: .movie,
                  title: title, adult: nil, year: nil, overview: "Previously saved overview", posterUrl: poster,
                  backdropUrl: nil, logoUrl: nil, rating: KotlinDouble(double: 8.1), voteCount: nil, runtime: nil,
                  genres: [], genreIds: [], cast: [], director: nil, directorId: nil, directorProfileUrl: nil,
                  studios: [], releaseDate: nil, status: nil, trailerKey: nil, seasons: [], tagline: nil,
                  popularity: nil, ratings: nil, isContentPlaceholder: false, catalogueNotice: nil, isStubDetail: false,
                  titlelessBackdropUrl: nil, creditCharacter: nil, creditJob: nil, creditIsCrew: false, collectionId: nil, collectionName: nil)
    }
    private static let imported = [
        item("46738", "Incendies", "https://image.tmdb.org/t/p/w500/i5GsLIII66LubmOai65cWiB4kZq.jpg"),
        item("240", "The Godfather Part II", "https://image.tmdb.org/t/p/w500/8a1lJs7mFyGhGhZZDT1azJUoQiZ.jpg")
    ]
    private static var reviewItems: [MediaItem] {
        guard ProcessInfo.processInfo.arguments.contains("--torve-metadata-live-review") else { return imported }
        return imported + [
            item("tmdb:11450", "Quiz Show (saved prefixed ID)", "https://image.tmdb.org/t/p/w500/retired.jpg"),
            item("tt0068646", "The Godfather (IMDb ID)", "https://image.tmdb.org/t/p/w500/retired.jpg")
        ]
    }
    private static func row(_ section: HomeSection, items: [MediaItem] = []) -> AppleHomeLayoutRow {
        AppleHomeLayoutRow(key: "review-\(section.name)", title: section.defaultTitle, section: section,
                           items: items, people: [], presetId: nil, seeAllSection: nil)
    }
    var body: some View {
        VStack(alignment: .leading, spacing: 20) {
            HStack(spacing: 24) {
                Button("English") { preferences.vm.setAppLanguage(language: .english) }
                    .accessibilityIdentifier("homeReview.english")
                    #if os(tvOS)
                    .focused($focus, equals: "english")
                    #endif
                Button("Deutsch") { preferences.vm.setAppLanguage(language: .german) }
                    .accessibilityIdentifier("homeReview.german")
                    #if os(tvOS)
                    .focused($focus, equals: "german")
                    #endif
                Button("Rows") { headings.toggle() }.accessibilityIdentifier("homeReview.rows")
                    #if os(tvOS)
                    .focused($focus, equals: "rows")
                    #endif
            }
            ScrollView {
                VStack(alignment: .leading, spacing: 24) {
                    if headings {
                        #if os(iOS)
                        if let upcoming = home.sectionConfigs.first(where: { $0.section.name == "NEW_RELEASES" }) {
                            HomeConfiguredRow(row: Self.row(upcoming.section), featured: [], home: home, watching: watching, channels: channels)
                        }
                        HomeConfiguredRow(row: Self.row(.topRated), featured: [], home: home, watching: watching, channels: channels)
                        #else
                        Text("Upcoming")
                        Text(LocalizedStringKey(HomeSection.topRated.defaultTitle))
                        #endif
                        ForEach(["Up Next", "Upcoming Schedule", "Recently Watched", "Popular Actors", "Hidden Gems", "Because You Watched (Movies)", "Because You Watched (TV Shows)"], id: \.self) {
                            Text(LocalizedStringKey($0))
                        }
                    } else {
                        #if os(iOS)
                        HomeConfiguredRow(row: Self.row(.watchlist, items: Self.reviewItems), featured: [], home: home, watching: watching, channels: channels)
                        if ProcessInfo.processInfo.arguments.contains("--torve-metadata-live-review") {
                            NavigationLink("Slow Horses · Season 3") {
                                DetailScreen(mediaId: "95480", mediaType: "tv", initialSeason: 3)
                            }.accessibilityIdentifier("metadataReview.slowHorses")
                        }
                        #else
                        Text(LocalizedStringKey(HomeSection.watchlist.defaultTitle)).font(.title2)
                        HStack(alignment: .top, spacing: 32) {
                            ForEach(Self.imported, id: \.id) { item in
                                AppleMediaCard(title: item.title, artwork: item.posterUrl, releaseYear: item.year?.intValue, width: 220,
                                    mediaID: item.id, mediaType: "movie") { }
                            }
                        }
                        #endif
                    }
                }
            }
        }.padding(24).environment(\.locale, Locale(identifier: preferences.state.appLanguage.code))
            #if os(iOS)
            .environment(router)
            #else
            .buttonStyle(AppleAccessButtonStyle()).onAppear { focus = "english" }
            #endif
    }
}

#if os(iOS)
/// Restore a populated screen using public cached title records, never user data.
/// Production Home rows / See All grid retain mixed numeric, prefixed and IMDb IDs.
struct AppleMetadataWorkloadReview: View {
    @ObservedObject private var preferences = ApplePreferencesStore.shared
    @StateObject private var home = HomeViewModelWrapper()
    @StateObject private var watching = WatchingHubViewModelWrapper()
    @StateObject private var channels = ChannelsViewModelWrapper()
    private static let titles: [MediaItem] = [
        #"{"id":"tmdb:1416","tmdbId":1416,"imdbId":"tt0413573","type":"SERIES","title":"Grey's Anatomy","posterUrl":"https://image.tmdb.org/t/p/w500/retired.jpg","backdropUrl":null,"year":2005}"#,
        #"{"id":"tt0203259","tmdbId":2734,"imdbId":"tt0203259","type":"SERIES","title":"Law & Order: Special Victims Unit","posterUrl":"https://api.torve.app/apple-metadata/v1/images/c880626bf377f9246a44064680d6462d3c7805a15c1b9b29da8919de3839ca22","backdropUrl":"https://api.torve.app/apple-metadata/v1/images/058caf58af0306877c39a8951c9cfe5000d09eb86b5c1ec564342a01a7522f37","year":1999}"#,
        #"{"id":"4057","tmdbId":4057,"imdbId":"tt0452046","type":"SERIES","title":"Criminal Minds","posterUrl":"https://image.tmdb.org/t/p/w500/retired.jpg","backdropUrl":null,"year":2005}"#,
        #"{"id":"tmdb:2190","tmdbId":2190,"imdbId":"tt0121955","type":"SERIES","title":"South Park","posterUrl":"https://api.torve.app/apple-metadata/v1/images/abdd2d5f3f58c0b7aa5988a13dc90446efafcb91490f3e765ae3eef6484b3266","backdropUrl":"https://api.torve.app/apple-metadata/v1/images/266eb20eb5407528a7e150cfca6dc0781047ef432c0a9353acadb882498c39ad","year":1997}"#,
        #"{"id":"tt36849871","tmdbId":290856,"imdbId":"tt36849871","type":"SERIES","title":"Marshals","posterUrl":"https://image.tmdb.org/t/p/w500/retired.jpg","backdropUrl":null,"year":2026}"#,
        #"{"id":"1398","tmdbId":1398,"imdbId":"tt0141842","type":"SERIES","title":"The Sopranos","posterUrl":"https://api.torve.app/apple-metadata/v1/images/4d603c494df8e112db788456f8925189b74e5ec53aef3ff263cbaa9c6b12d3a9","backdropUrl":"https://api.torve.app/apple-metadata/v1/images/0d5a43c7fa8855947b52af0c5b70a107ddd31fa1d4017925d48b639e1dde9cf8","year":1999}"#,
        #"{"id":"tmdb:76479","tmdbId":76479,"imdbId":"tt1190634","type":"SERIES","title":"The Boys","posterUrl":"https://image.tmdb.org/t/p/w500/retired.jpg","backdropUrl":null,"year":2019}"#,
        #"{"id":"tt33265765","tmdbId":262280,"imdbId":"tt33265765","type":"SERIES","title":"Legends (2026)","posterUrl":"https://api.torve.app/apple-metadata/v1/images/3569bc71c1acdd2674004b48a9c2d03fbb9c253c100641e46c8fe1b1dd7575fd","backdropUrl":"https://api.torve.app/apple-metadata/v1/images/8c9972ebc0b05fda111e2d281b8dcf6d9d5bf52327cadcba2f7428e8ca59fb2b","year":2026}"#,
        #"{"id":"223386","tmdbId":223386,"imdbId":"tt27331527","type":"SERIES","title":"Man on Fire","posterUrl":"https://image.tmdb.org/t/p/w500/retired.jpg","backdropUrl":null,"year":2026}"#,
        #"{"id":"tmdb:73319","tmdbId":73319,"imdbId":"tt7252812","type":"SERIES","title":"90 Day Fianc\u00e9: Before the 90 Days","posterUrl":"https://api.torve.app/apple-metadata/v1/images/cd2c839a67a52d205f7d6b1f56f6726ecea59f77fb3cc3357eb521d63c66a1ac","backdropUrl":"https://api.torve.app/apple-metadata/v1/images/e62d71bf9892add254dbeccb30ece924e4fe3a1259857afa63660fcac4d09cd2","year":2017}"#,
        #"{"id":"tt0903747","tmdbId":1396,"imdbId":"tt0903747","type":"SERIES","title":"Breaking Bad","posterUrl":"https://image.tmdb.org/t/p/w500/retired.jpg","backdropUrl":null,"year":2008}"#,
        #"{"id":"67757","tmdbId":67757,"imdbId":"tt6142940","type":"SERIES","title":"90 Day Fianc\u00e9: Happily Ever After?","posterUrl":"https://api.torve.app/apple-metadata/v1/images/12e15a1bbfe8026f59ef7537293edec809a971ada9edde8d9c76cf017e380053","backdropUrl":"https://api.torve.app/apple-metadata/v1/images/d1b2b24656ba30630fadd6f26ddfe49c607651bfd8eae1d2f82bbc8206a462dc","year":2016}"#,
        #"{"id":"tmdb:254528","tmdbId":254528,"imdbId":"tt27550719","type":"SERIES","title":"The Hawk","posterUrl":"https://image.tmdb.org/t/p/w500/retired.jpg","backdropUrl":null,"year":2026}"#,
        #"{"id":"tt9813792","tmdbId":124364,"imdbId":"tt9813792","type":"SERIES","title":"FROM","posterUrl":"https://api.torve.app/apple-metadata/v1/images/17682115159f2d4d2e151ad5c216b122d60ca5314898cd521acc20f290ba75c4","backdropUrl":"https://api.torve.app/apple-metadata/v1/images/9cec3ef0ea826ca4152319debf98f1a5003682cc2cacc552d4d2bfd2518cb91a","year":2022}"#,
        #"{"id":"97456","tmdbId":97456,"imdbId":"tt10394706","type":"SERIES","title":"Deathstroke: Knights & Dragons","posterUrl":"https://image.tmdb.org/t/p/w500/retired.jpg","backdropUrl":null,"year":2020}"#,
        #"{"id":"tmdb:61575","tmdbId":61575,"imdbId":"tt3469050","type":"SERIES","title":"90 Day Fianc\u00e9","posterUrl":"https://api.torve.app/apple-metadata/v1/images/c3e009b40458b733099c7e4085a4f370628580c3e1ab1d936007a9e504d1e069","backdropUrl":"https://api.torve.app/apple-metadata/v1/images/954c6cacdfeb3ad75d74453fdd043d7d0cbbff0c1456fa6b590572b2d603ea51","year":2014}"#,
        #"{"id":"tt0898266","tmdbId":1418,"imdbId":"tt0898266","type":"SERIES","title":"The Big Bang Theory","posterUrl":"https://image.tmdb.org/t/p/w500/retired.jpg","backdropUrl":null,"year":2007}"#,
        #"{"id":"94997","tmdbId":94997,"imdbId":"tt11198330","type":"SERIES","title":"House of the Dragon","posterUrl":"https://api.torve.app/apple-metadata/v1/images/6e9efbebeb5576cebae3a7867cf04e53ca0706fabbdf680ca7b7ae68022d8da4","backdropUrl":"https://api.torve.app/apple-metadata/v1/images/04f2abf8a2228f082832fb1374f0a251ba3e155e361996dc459bd8f4b2b8fd23","year":2022}"#,
        #"{"id":"tmdb:14188","tmdbId":14188,"imdbId":"tt1230180","type":"SERIES","title":"Angry Video Game Nerd","posterUrl":"https://image.tmdb.org/t/p/w500/retired.jpg","backdropUrl":null,"year":2004}"#,
        #"{"id":"tt10946316","tmdbId":253372,"imdbId":"tt10946316","type":"SERIES","title":"The Institute","posterUrl":"https://api.torve.app/apple-metadata/v1/images/6675872ce1bfbec0d4972f761f51628f226d505c635452f19c85673db7b88d02","backdropUrl":"https://api.torve.app/apple-metadata/v1/images/3dbe331c863e5c61be435bcb72551883cafce31982b0e3bc8a4e41d89b83ea71","year":2025}"#,
        #"{"id":"97173","tmdbId":97173,"imdbId":"tt9698442","type":"SERIES","title":"Behind Her Eyes","posterUrl":"https://image.tmdb.org/t/p/w500/retired.jpg","backdropUrl":null,"year":2021}"#,
        #"{"id":"tmdb:60694","tmdbId":60694,"imdbId":"tt3530232","type":"SERIES","title":"Last Week Tonight with John Oliver","posterUrl":"https://api.torve.app/apple-metadata/v1/images/4cd7085a8d4735fae3f410b0068330c6d15675a58d3f50154da25c59cfb5135e","backdropUrl":"https://api.torve.app/apple-metadata/v1/images/5f7f230cc88c10d88d4509fd5e9751088ddfbf93cfe2076e1e79be257cd808b3","year":2014}"#,
        #"{"id":"tt0096697","tmdbId":456,"imdbId":"tt0096697","type":"SERIES","title":"The Simpsons","posterUrl":"https://image.tmdb.org/t/p/w500/retired.jpg","backdropUrl":null,"year":1989}"#,
        #"{"id":"153312","tmdbId":153312,"imdbId":"tt16358384","type":"SERIES","title":"Tulsa King","posterUrl":"https://api.torve.app/apple-metadata/v1/images/ce8dfa1cbaea927c7a45091773b83d2b7eb2101bc1169c1ed44ed46bd59cdea5","backdropUrl":"https://api.torve.app/apple-metadata/v1/images/6e387aada86a99f83a7d5102f6c564e13b102e89bb424139116e80634fc939f5","year":2022}"#,
        #"{"id":"tmdb:247718","tmdbId":247718,"imdbId":"tt31510819","type":"SERIES","title":"MobLand","posterUrl":"https://image.tmdb.org/t/p/w500/retired.jpg","backdropUrl":null,"year":2025}"#,
        #"{"id":"tt32550889","tmdbId":196950,"imdbId":"tt32550889","type":"SERIES","title":"Witch Hat Atelier","posterUrl":"https://api.torve.app/apple-metadata/v1/images/3a62fb679c82224999886d44a26f02b2b5778445bc0faf4094dd8d6563f0fa27","backdropUrl":"https://api.torve.app/apple-metadata/v1/images/ffd6cf3215e6280f20ed1618fb1297d6ea57831633da35071bfc0955c5a6e6ee","year":2026}"#,
        #"{"id":"33827","tmdbId":33827,"imdbId":"tt1832668","type":"SERIES","title":"How the Universe Works","posterUrl":"https://image.tmdb.org/t/p/w500/retired.jpg","backdropUrl":null,"year":2010}"#,
        #"{"id":"tmdb:4239","tmdbId":4239,"imdbId":"tt0092400","type":"SERIES","title":"Married... with Children","posterUrl":"https://api.torve.app/apple-metadata/v1/images/a9a2d25dc21c28f3be829d3c2233c0ec4642e908014bd24928399f811698b94e","backdropUrl":"https://api.torve.app/apple-metadata/v1/images/f62f380ba0467af4f8ad9d345636674eee3d69a975ff105146bade1f79075bbc","year":1987}"#,
        #"{"id":"tt1266020","tmdbId":8592,"imdbId":"tt1266020","type":"SERIES","title":"Parks and Recreation","posterUrl":"https://image.tmdb.org/t/p/w500/retired.jpg","backdropUrl":null,"year":2009}"#,
        #"{"id":"10160","tmdbId":10160,"imdbId":"tt0251497","type":"SERIES","title":"Big Brother (US)","posterUrl":"https://api.torve.app/apple-metadata/v1/images/8ce5ae7ec7dbd386c03cdb7fc4a7cd91a91a4d72cb3e81cf6bb2131acccf06cb","backdropUrl":"https://api.torve.app/apple-metadata/v1/images/2699bf53388945b72d38224697394abb8760d7a336213da4e7c341306eaf2fa2","year":2000}"#,
        #"{"id":"tmdb:97546","tmdbId":97546,"imdbId":"tt10986410","type":"SERIES","title":"Ted Lasso","posterUrl":"https://image.tmdb.org/t/p/w500/retired.jpg","backdropUrl":null,"year":2020}"#,
        #"{"id":"tt14688458","tmdbId":125988,"imdbId":"tt14688458","type":"SERIES","title":"Silo","posterUrl":"https://api.torve.app/apple-metadata/v1/images/5c63feb11ba102edcb870292f06480eace9010285c4b73229961e28dfd7e9ed6","backdropUrl":"https://api.torve.app/apple-metadata/v1/images/a7708c38bbad71c79ed7fb3fe569c4d56573ccab0857a067476d1fb0e33b85c5","year":2023}"#,
        #"{"id":"12940","tmdbId":12940,"imdbId":"tt0446622","type":"SERIES","title":"Hard Knocks","posterUrl":"https://image.tmdb.org/t/p/w500/retired.jpg","backdropUrl":null,"year":2001}"#,
        #"{"id":"tmdb:126929","tmdbId":126929,"imdbId":"tt14674086","type":"SERIES","title":"Welcome to Wrexham","posterUrl":"https://api.torve.app/apple-metadata/v1/images/61e6cdb727852d2cc897eb0594b666d65b4b6c8b2880b7fc03347d9601212abf","backdropUrl":"https://api.torve.app/apple-metadata/v1/images/c8f780f8508e5ded075e703b174d5b310faabf2ec8981080effb5a86750f56da","year":2022}"#,
        #"{"id":"tt12637874","tmdbId":106379,"imdbId":"tt12637874","type":"SERIES","title":"Fallout","posterUrl":"https://image.tmdb.org/t/p/w500/retired.jpg","backdropUrl":null,"year":2024}"#,
        #"{"id":"95350","tmdbId":95350,"imdbId":"tt26545992","type":"SERIES","title":"Lanterns","posterUrl":"https://api.torve.app/apple-metadata/v1/images/6f022f6cd2ad48a75db346eabe754f6c6a61d82e052f874a112a55aa00404ad7","backdropUrl":"https://api.torve.app/apple-metadata/v1/images/0cab89a2502030f8ffab427428a56b02a08e19fee8cfe7c04cc0058e4db186af","year":2026}"#,
        #"{"id":"tmdb:1765072","tmdbId":1765072,"imdbId":"tt45368240","type":"MOVIE","title":"You Can See Everything","posterUrl":"https://image.tmdb.org/t/p/w500/retired.jpg","backdropUrl":null,"year":2026}"#,
        #"{"id":"tt1254207","tmdbId":10378,"imdbId":"tt1254207","type":"MOVIE","title":"Big Buck Bunny","posterUrl":"https://api.torve.app/apple-metadata/v1/images/8c34468739731448fcd5abe38d4b1d7c1a9d87ffbd5bab3b34df851790de7478","backdropUrl":"https://api.torve.app/apple-metadata/v1/images/c021b6e3e4c558ac5314a4ab12dead1ff39940f48ecacfedf3552cd7671dcf8b","year":2008}"#,
        #"{"id":"1301421","tmdbId":1301421,"imdbId":"tt32565993","type":"MOVIE","title":"The Sheep Detectives","posterUrl":"https://image.tmdb.org/t/p/w500/retired.jpg","backdropUrl":null,"year":2026}"#,
        #"{"id":"tmdb:11450","tmdbId":11450,"imdbId":"tt0110932","type":"MOVIE","title":"Quiz Show","posterUrl":"https://api.torve.app/apple-metadata/v1/images/9946ec3baf4dae07cc5f57639f5cf9cc2bae7246eba9cd71812ff039a1ee0f9e","backdropUrl":"https://api.torve.app/apple-metadata/v1/images/5d13bd07ec13665b11e6ad961cb1748d73376ac137f88e98f395c4ea4a6d42e4","year":1994}"#,
        #"{"id":"tt35396529","tmdbId":1417059,"imdbId":"tt35396529","type":"MOVIE","title":"Mountainhead","posterUrl":"https://image.tmdb.org/t/p/w500/retired.jpg","backdropUrl":null,"year":2025}"#,
        #"{"id":"769","tmdbId":769,"imdbId":"tt0099685","type":"MOVIE","title":"GoodFellas","posterUrl":"https://api.torve.app/apple-metadata/v1/images/d800927eb3cca422bb272cbef75f272acec59d00d0c63d48dff49adc47a0439e","backdropUrl":"https://api.torve.app/apple-metadata/v1/images/a7d150478e1b0da213bfe2cac1a90f42dcec7902a60efa3e291e4fa5ef7bb996","year":1990}"#,
        #"{"id":"tmdb:1263337","tmdbId":1263337,"imdbId":"tt7526136","type":"MOVIE","title":"Heart of the Beast","posterUrl":"https://image.tmdb.org/t/p/w500/retired.jpg","backdropUrl":null,"year":2026}"#,
        #"{"id":"tt22084616","tmdbId":969681,"imdbId":"tt22084616","type":"MOVIE","title":"Spider-Man: Brand New Day","posterUrl":"https://api.torve.app/apple-metadata/v1/images/e73abd97545d6edff9572470cb9f77c83538ac312de91585fa46ac48374f393b","backdropUrl":"https://api.torve.app/apple-metadata/v1/images/5ef4c551502a3cc568866e0794aa17be536c82a39747d46453c59f9bd330237c","year":2026}"#,
        #"{"id":"1423191","tmdbId":1423191,"imdbId":"tt35538033","type":"MOVIE","title":"Resident Evil","posterUrl":"https://image.tmdb.org/t/p/w500/retired.jpg","backdropUrl":null,"year":2026}"#,
        #"{"id":"tmdb:1032863","tmdbId":1032863,"imdbId":"tt22526100","type":"MOVIE","title":"The Love Hypothesis","posterUrl":"https://api.torve.app/apple-metadata/v1/images/4a6867ec525e2275ca3a46a447d7a1639512737213d756698117e1f146df51ac","backdropUrl":"https://api.torve.app/apple-metadata/v1/images/de604a6b48a30f747dfcae2c6b791e8f6c0c18157072df147eda62c2ef937e51","year":2026}"#,
        #"{"id":"tt13186306","tmdbId":755898,"imdbId":"tt13186306","type":"MOVIE","title":"War of the Worlds","posterUrl":"https://image.tmdb.org/t/p/w500/retired.jpg","backdropUrl":null,"year":2025}"#,
        #"{"id":"1368337","tmdbId":1368337,"imdbId":"tt33764258","type":"MOVIE","title":"The Odyssey","posterUrl":"https://api.torve.app/apple-metadata/v1/images/23d81f78d244fa407357ca770639b278850e52e8a84318a304734bc7ca4bc0f2","backdropUrl":"https://api.torve.app/apple-metadata/v1/images/1f930567030e874ffb4f96fd7cf4c6a09dbcb1a137c8afb0a22af42228e0e5f6","year":2026}"#,
        #"{"id":"tmdb:1283515","tmdbId":1283515,"imdbId":"tt32261958","type":"MOVIE","title":"Verity","posterUrl":"https://image.tmdb.org/t/p/w500/retired.jpg","backdropUrl":null,"year":2026}"#,
        #"{"id":"tt4034228","tmdbId":334541,"imdbId":"tt4034228","type":"MOVIE","title":"Manchester by the Sea","posterUrl":"https://api.torve.app/apple-metadata/v1/images/a021dd468450129bdebc2c0591f841295953acd5154d0efc2967b2e8737ba600","backdropUrl":"https://api.torve.app/apple-metadata/v1/images/13bf6006451c3c3dc2f95e7201d65ae03a40ef5f265abad51028eb1228e9892d","year":2016}"#,
        #"{"id":"334533","tmdbId":334533,"imdbId":"tt3553976","type":"MOVIE","title":"Captain Fantastic","posterUrl":"https://image.tmdb.org/t/p/w500/retired.jpg","backdropUrl":null,"year":2016}"#,
        #"{"id":"tmdb:440608","tmdbId":440608,"imdbId":"tt6864496","type":"MOVIE","title":"Becoming Who I Was","posterUrl":"https://api.torve.app/apple-metadata/v1/images/d927ce576a074ff2df41766c92ea6ebc97a4f8b2cfe7d6f405aec68e8577765b","backdropUrl":"https://api.torve.app/apple-metadata/v1/images/2eee69d1590b7ae1eea8ed9606ffa37dedd1c4a8d58b2d95f97fcfc1f79fafac","year":2017}"#
    ].map { AppleCatalogueDetail.shared.decode(value: $0) }
    private static var shows: [MediaItem] { titles.filter { $0.type == .series } }
    private static var movies: [MediaItem] { titles.filter { $0.type == .movie } }
    private func row(_ key: String, _ title: String, _ items: [MediaItem]) -> AppleHomeLayoutRow {
        AppleHomeLayoutRow(key: "addon:workload-" + key, title: title, section: nil,
            items: items, people: [], presetId: nil, seeAllSection: nil)
    }
    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 24) {
                HStack {
                    Button("English") { preferences.vm.setAppLanguage(language: .english) }
                        .accessibilityIdentifier("workload.english")
                    Button("Deutsch") { preferences.vm.setAppLanguage(language: .german) }
                        .accessibilityIdentifier("workload.german")
                    Button("Retry artwork") {
                        AppleLibraryBackendIsolation.releaseArtworkFailure()
                        AppleArtworkCache.retryFailed()
                    }
                        .accessibilityIdentifier("workload.retry")
                }
                NavigationLink("36 shows · populated grid") {
                    AppleSeeAllScreen(title: "Populated TV grid", category: "shelf:metadata-workload", mediaType: "tv")
                }.accessibilityIdentifier("workload.grid")
                Button("Türkçe") { preferences.vm.setAppLanguage(language: .turkish) }
                    .accessibilityIdentifier("workload.turkish")
                Menu("All artwork languages") {
                    ForEach([AppLanguage.english, .german, .spanish, .french, .italian, .portuguese, .turkish], id: \.code) { language in
                        Button(language.displayName) { preferences.vm.setAppLanguage(language: language) }
                    }
                }.accessibilityIdentifier("workload.languageMenu")
                NavigationLink("Slow Horses · Season 3") {
                    DetailScreen(mediaId: "95480", mediaType: "tv", initialSeason: 3)
                }.accessibilityIdentifier("metadataReview.slowHorses")
                DisclosureGroup("All title pages") {
                    NavigationLink("Search") { SearchScreen() }.accessibilityIdentifier("workload.search")
                    NavigationLink("Watchlist / progress / history") { WatchlistScreen() }.accessibilityIdentifier("workload.watchlist")
                    NavigationLink("Calendar") { CalendarScreen() }.accessibilityIdentifier("workload.calendar")
                    NavigationLink("Cast / filmography") { PersonScreen(personId: 64) }.accessibilityIdentifier("workload.person")
                    NavigationLink("Library") { LibraryScreen() }.accessibilityIdentifier("workload.library")
                    NavigationLink("Downloads") { DownloadCatalogueScreen() }.accessibilityIdentifier("workload.downloads")
                }.padding(.horizontal).accessibilityIdentifier("workload.pages")
                HomeConfiguredRow(row: row("movies", "Popular · Movies", Self.movies), featured: [], home: home, watching: watching, channels: channels)
                HomeConfiguredRow(row: row("tv", "Popular · TV shows", Self.shows), featured: [], home: home, watching: watching, channels: channels)
                HomeConfiguredRow(row: row("year", "Year · Movies", Array(Self.movies.reversed())), featured: [], home: home, watching: watching, channels: channels)
                HomeConfiguredRow(row: row("trending", "Trending TV", Array(Self.shows.reversed())), featured: [], home: home, watching: watching, channels: channels)
            }.padding(.vertical)
        }.task {
            AppleViewModels.shared.nativeFeatures().retainHomeShelf(key: "metadata-workload", title: "Populated TV grid", items: Self.shows)
            let watchlist = KoinViewModelFactory.watchlistViewModel()
            for item in Self.titles.prefix(12) { watchlist.addToWatchlist(mediaItem: item, syncTrakt: false, syncSimkl: false) }
        }.environment(\.locale, Locale(identifier: preferences.state.appLanguage.code))
    }
}
#endif
#endif

#if DEBUG && os(iOS)
/// Reproduce the screenshot's actual identities with no usable source image and
/// no presentation/image priming before the production card becomes visible.
struct AppleColdLocaleArtworkReview: View {
    @ObservedObject private var preferences = ApplePreferencesStore.shared
    @State private var ready = false
    private var language: String {
        ProcessInfo.processInfo.arguments.first { $0.hasPrefix("--cold-locale=") }.map { String($0.dropFirst("--cold-locale=".count)) } ?? "de"
    }
    private var items: [MediaItem] {
        let targets:[(Int,String,String,Int)] = ProcessInfo.processInfo.arguments.contains("--cold-locale-home-titles") ?
            [(113962,"SERIES","Lioness",2023),(252107,"SERIES","Star City",2026),(232018,"SERIES","Has Fallen",2024),(286171,"SERIES","Tigers Sniff the Rose",2026),(289892,"SERIES","Helluva Boss",2020)] :
            [(155,"MOVIE","The Dark Knight",2008),(1101412,"MOVIE","Fall 2: Deadpoint",2026),(312359,"SERIES","Dragon Ball Super: Beerus",2026)]
        return targets.map { id,type,title,year in
            AppleCatalogueDetail.shared.decode(value:"{\"id\":\"tmdb:\(id)\",\"tmdbId\":\(id),\"type\":\"\(type)\",\"title\":\"\(title)\",\"year\":\(year),\"posterUrl\":\"https://image.tmdb.org/t/p/w500/retired.jpg\"}")
        }
    }
    var body: some View {
        NavigationStack {
            if ready {
                LazyVGrid(columns:[GridItem(.fixed(110)),GridItem(.fixed(110)),GridItem(.fixed(110))],spacing:12) {
                    ForEach(items,id:\.id) { item in PosterCard(item:item).frame(width:110) }
                }.accessibilityIdentifier("coldLocale.cards")
            } else { Text("Preparing isolated language preferences") }
        }.task {
            // The account bootstrap refreshes saved settings asynchronously.
            try? await Task.sleep(for:.milliseconds(500))
            let languages:[AppLanguage] = [.english,.german,.spanish,.french,.italian,.portuguese,.turkish]
            if let selected=languages.first(where:{$0.code==language}) { preferences.vm.setAppLanguage(language:selected) }
            for _ in 0..<100 {
                if preferences.state.appLanguage.code == language { break }
                try? await Task.sleep(for:.milliseconds(20))
            }
            AppleScrollPerformanceMetrics.event("coldLocale.cards",id:language)
            ready = true
            if ProcessInfo.processInfo.arguments.contains("--cold-locale-partial-repair-check") {
                _ = try? await AppleMediaLocalization.checkRetainedRepair(id:"286171",type:"tv",language:language,partialRefresh:true)
            }
        }.environment(\.locale,Locale(identifier:preferences.state.appLanguage.code)).preferredColorScheme(.dark)
    }
}

/// Exercise production routing/DetailScreen with a card-only cache entry.
struct AppleDetailOpeningReview: View {
    @State private var path = NavigationPath()
    @State private var item: MediaItem?
    @State private var failure = "Preparing selected card"
    @ObservedObject private var preferences = ApplePreferencesStore.shared
    private func argument(_ name: String, fallback: String) -> String {
        ProcessInfo.processInfo.arguments.first { $0.hasPrefix(name + "=") }.map { String($0.dropFirst(name.count + 1)) } ?? fallback
    }
    var body: some View {
        NavigationStack(path: $path) {
            VStack(spacing: 24) {
                if let item {
                    PosterCard(item: item).frame(width: 150)
                    Button("Open details") { path.append(Route.media(item)) }
                        .accessibilityIdentifier("detailReview.open")
                } else { Text(failure).accessibilityIdentifier("detailReview.status") }
            }.toolbar { ToolbarItem(placement: .topBarTrailing) { languageReviewControls } }.navigationDestination(for: Route.self) { route in
                switch route {
                case .detail(let id,let type): DetailScreen(mediaId: id,mediaType: type,initialSeason: Int32(argument("--detail-season",fallback:"")))
                    .safeAreaInset(edge: .bottom, spacing: 0) { languageReviewControls }
                case .catalogueDetail(let seed): DetailScreen(mediaId: "",mediaType: "",initialSeason: Int32(argument("--detail-season",fallback:"")),extensionJSON: seed,resolveCatalogue: true)
                    .safeAreaInset(edge: .bottom, spacing: 0) { languageReviewControls }
                default: Text("Unexpected review route")
                }
            }
        }.task {
            let type=argument("--detail-type",fallback:"movie"), id=argument("--detail-id",fallback:"155")
            let language=argument("--detail-language",fallback:"en")
            if let selected=[AppLanguage.english,.german,.turkish].first(where:{$0.code==language}) { preferences.vm.setAppLanguage(language:selected) }
            do {
                let controls=AppleViewModels.shared.familyControls()
                controls.updateSession();try await controls.initialize()
                let values=try await AppleViewModels.shared.nativeFeatures().cachedPresentations(mediaIds:[id],type:type,language:language)
                guard var selected=values.first else { failure="Missing cached card for " + id;return }
                if ProcessInfo.processInfo.arguments.contains("--torve-retained-card-repair-review") {
                    guard try await AppleMediaLocalization.checkRetainedRepair(id:id,type:type,language:language) else { failure="Retained card repair failed";return }
                }
                await ApplePosterPreparation.prepareCached([selected],language:language)
                if let url=selected.posterUrl.flatMap(URL.init(string:)) { await AppleArtworkCache.shared.prefetch([AppleArtworkRequest(url:url,maxPixelSize:640)]) }
                if argument("--detail-route",fallback:"numeric")=="extension" {
                    let encoded=AppleCatalogueDetail.shared.encode(item:selected)
                    var row=try JSONSerialization.jsonObject(with:Data(encoded.utf8)) as! [String:Any]
                    row["id"]=selected.imdbId ?? "provider:review:" + id
                    selected=AppleCatalogueDetail.shared.decode(value:String(data:try JSONSerialization.data(withJSONObject:row),encoding:.utf8)!)
                }
                item=selected
            } catch { failure="Card setup failed: " + String(describing:error) }
        }.preferredColorScheme(.dark)
        .environment(\.locale,Locale(identifier:preferences.state.appLanguage.code))
    }
    @ViewBuilder private var languageReviewControls: some View {
        if ProcessInfo.processInfo.arguments.contains("--torve-language-switch-review") {
            HStack {
                ForEach([AppLanguage.english,.german,.turkish],id:\.code) { selected in
                    Button(selected.code.uppercased()) {
                        AppleScrollPerformanceMetrics.event("language.tap",id:selected.code)
                        preferences.vm.setAppLanguage(language:selected)
                    }.accessibilityIdentifier("detailReview.language." + selected.code)
                }
            }.padding(8).background(.regularMaterial, in: Capsule())
        }
    }
}
#endif
