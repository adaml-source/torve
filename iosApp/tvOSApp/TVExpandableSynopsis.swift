import SwiftUI

/// Compare the actual rendered text heights, using the same font and width.
/// A complete short synopsis must not offer an identical Read more page.
struct TVExpandableSynopsis: View {
    let text: String
    let focus: FocusState<String?>.Binding
    var onTruncationChange: (Bool) -> Void = { _ in }
    let readMore: () -> Void
    @State private var visible: CGFloat?
    @State private var complete: CGFloat?
    private var truncated: Bool {
        guard let visible, let complete else { return false }
        return complete > visible + 1
    }
    var body: some View {
        VStack(alignment: .leading, spacing: 12) {
            Text(text).font(AppleTypography.body).foregroundStyle(.white.opacity(0.92)).lineLimit(3)
                .fixedSize(horizontal: false, vertical: true)
                .accessibilityIdentifier("detail.overview.preview")
                .onGeometryChange(for: CGFloat.self) { $0.size.height } action: { visible = $0 }
                .background(alignment: .topLeading) {
                    Text(text).font(AppleTypography.body).lineLimit(nil)
                        .fixedSize(horizontal: false, vertical: true).hidden().accessibilityHidden(true)
                        .onGeometryChange(for: CGFloat.self) { $0.size.height } action: { complete = $0 }
                }
            if truncated {
                Button("Read more", action: readMore)
                    .buttonStyle(AppleAccessButtonStyle(compact: true)).focused(focus, equals: "detail_overview")
                    .accessibilityIdentifier("detail.overview.more")
                    .onMoveCommand { if $0 == .down { focus.wrappedValue = "play" } }
            }
        }.frame(maxWidth: .infinity, alignment: .leading)
            .onChange(of: truncated, initial: true) { _, value in
                onTruncationChange(value)
                if !value && focus.wrappedValue == "detail_overview" { focus.wrappedValue = "play" }
            }
    }
}
