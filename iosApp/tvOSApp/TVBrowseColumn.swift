import SwiftUI

/// Catalogue shelves stay measured so a row can be positioned before its
/// horizontally lazy posters receive focus. Home keeps lazy vertical loading.
struct TVBrowseColumn<Content: View>: View {
    let measured: Bool
    let spacing: CGFloat
    @ViewBuilder let content: () -> Content
    var body: some View {
        if measured { VStack(alignment: .leading, spacing: spacing, content: content) }
        else { LazyVStack(alignment: .leading, spacing: spacing, content: content) }
    }
}
