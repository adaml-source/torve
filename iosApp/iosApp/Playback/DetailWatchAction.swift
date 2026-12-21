/// Playback availability is independent of catalogue metadata and watchlist membership.
enum DetailWatchAction: Equatable {
    case waitForLibrary, chooseLocation, library, sources, trailer, unavailable

    static func resolve(libraryCheckPending: Bool, libraryCopy: Bool, playbackSources: Bool, hasTrailer: Bool) -> Self {
        if libraryCheckPending { return .waitForLibrary }
        if libraryCopy && playbackSources { return .chooseLocation }
        if libraryCopy { return .library }
        if playbackSources { return .sources }
        return hasTrailer ? .trailer : .unavailable
    }
}
