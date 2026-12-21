import Foundation
import Combine

enum AppleLibraryKindFilter: String, CaseIterable { case all, movies, shows }
enum AppleDownloadKind: String {
    case all, movies, shows, sports

    static func category(movie: Bool, replay: Bool) -> Self {
        if replay { return .sports }
        return movie ? .movies : .shows
    }
}
enum AppleEpisodeFilter: String, CaseIterable { case all, resume, next }
enum AppleBacklogFilter: String, CaseIterable { case all, short, medium, long }
enum AppleLibrarySort: String { case automatic, title, imdb, mostRemaining, fewestRemaining, newest, oldest, largest, smallest, progress }

/// Page choices survive section changes, scoped to the owning Library session.
final class AppleLibraryViewOptions: ObservableObject {
    @Published var kind = AppleLibraryKindFilter.all
    @Published var downloadKind = AppleDownloadKind.all
    @Published var episode = AppleEpisodeFilter.all
    @Published var backlog = AppleBacklogFilter.all
    @Published var sort = AppleLibrarySort.automatic
}

struct AppleLibraryItemFacts {
    let title: String
    var movie = false
    var resume = false
    var remaining = 0
    var createdAt: Int64 = 0
    var size: Int64? = nil
    var progress: Double = 0
    var imdb: Double? = nil
}

/// Filter and sort the displayed records; ties retain their original order.
enum AppleLibraryPresentation {
    static func select<T>(_ values: [T], kind: AppleLibraryKindFilter = .all,
                          episode: AppleEpisodeFilter = .all, backlog: AppleBacklogFilter = .all,
                          sort: AppleLibrarySort = .automatic,
                          facts: (T) -> AppleLibraryItemFacts) -> [T] {
        let records = values.enumerated().map { (offset: $0.offset, value: $0.element, facts: facts($0.element)) }
        return records.filter { entry in
            let value = entry.facts
            if kind == .movies && !value.movie || kind == .shows && value.movie { return false }
            if episode == .resume && !value.resume || episode == .next && value.resume { return false }
            switch backlog {
            case .all: return true
            case .short: return (1...5).contains(value.remaining)
            case .medium: return (6...20).contains(value.remaining)
            case .long: return value.remaining > 20
            }
        }.sorted { left, right in
            let a = left.facts, b = right.facts
            switch sort {
            case .automatic: break
            case .title:
                let order = a.title.localizedStandardCompare(b.title)
                if order != .orderedSame { return order == .orderedAscending }
            case .mostRemaining: if a.remaining != b.remaining { return a.remaining > b.remaining }
            case .fewestRemaining: if a.remaining != b.remaining { return a.remaining < b.remaining }
            case .newest: if a.createdAt != b.createdAt { return a.createdAt > b.createdAt }
            case .oldest: if a.createdAt != b.createdAt { return a.createdAt < b.createdAt }
            case .progress: if a.progress != b.progress { return a.progress > b.progress }
            case .imdb:
                if a.imdb != b.imdb { return (a.imdb ?? -1) > (b.imdb ?? -1) }
            case .largest, .smallest:
                if a.size != b.size {
                    guard let aSize = a.size else { return false }
                    guard let bSize = b.size else { return true }
                    return sort == .largest ? aSize > bSize : aSize < bSize
                }
            }
            return left.offset < right.offset
        }.map(\.value)
    }
}
