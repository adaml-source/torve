import Foundation
import shared

struct ApplePlaylistSourceDraft {
    let id: String
    let isXtream: Bool
    var name: String
    var address: String
    var username: String
    var password = ""

    init(_ playlist: ChannelPlaylist) {
        id = playlist.id
        isXtream = playlist.type == .xtream
        name = playlist.name
        address = isXtream ? (playlist.server ?? "") : playlist.url
        username = playlist.username ?? ""
    }

    var canSave: Bool {
        !name.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty &&
            !address.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty &&
            (!isXtream || !username.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty)
    }

    @MainActor func save(using model: ChannelsViewModel) async throws -> String? {
        try await model.savePlaylistEdits(id: id, name: name, address: address,
            username: isXtream ? username : nil, newPassword: password.isEmpty ? nil : password)
    }

    static func isGuideURL(_ value: String) -> Bool {
        guard let url = URLComponents(string: value.trimmingCharacters(in: .whitespacesAndNewlines)),
              let scheme = url.scheme?.lowercased(), let host = url.host, !host.isEmpty else { return false }
        return scheme == "http" || scheme == "https"
    }
}
