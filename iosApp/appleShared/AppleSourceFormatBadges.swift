import SwiftUI
import shared

struct AppleSourceFormatBadges: View {
    let stream: ParsedStream
    private var badges: [AppleSourceFormatBadge] {
        AppleSourceBadgePolicy.badges(quality: stream.quality, codec: stream.codec, hdr: stream.hdr,
                                     audio: stream.audioCodec, title: stream.title)
    }
    var body: some View {
        if !badges.isEmpty {
        AppleBadgeFlow(spacing: 6) {
            ForEach(badges) { badge in AppleSourceFormatMark(badge: badge) }
        }.accessibilityElement(children: .combine)
            .accessibilityLabel("Source formats: " + badges.map(\.title).joined(separator: ", "))
            .accessibilityIdentifier("source.formatBadges")
        }
    }
}

private struct AppleSourceFormatMark: View {
    let badge: AppleSourceFormatBadge
    #if os(tvOS)
    private let size: CGFloat = 17
    #else
    @ScaledMetric(relativeTo: .caption2) private var size: CGFloat = 11
    #endif
    private var emphasis: Bool { badge.kind == .resolution || badge.kind == .range }
    var body: some View {
        HStack(spacing: 4) {
            if badge.kind == .source { Image(systemName: "arrow.down.to.line.compact").font(.system(size: size - 1, weight: .semibold)) }
            Text(badge.title).font(.system(size: size, weight: .semibold, design: .rounded)).fixedSize()
        }.padding(.horizontal, 8).padding(.vertical, 5)
            .foregroundStyle(emphasis ? AppleAccessTheme.action : AppleAccessTheme.text.opacity(0.85))
            .background(emphasis ? AppleAccessTheme.accent.opacity(0.08) : AppleAccessTheme.surface, in: RoundedRectangle(cornerRadius: 6))
            .overlay(RoundedRectangle(cornerRadius: 6).strokeBorder(emphasis ? AppleAccessTheme.accent.opacity(0.28) : AppleAccessTheme.border, lineWidth: 0.7))
    }
}

/// Wrap complete badges rather than truncating a codec or squeezing its lettering.
struct AppleBadgeFlow: Layout {
    var spacing: CGFloat = 6
    func sizeThatFits(proposal: ProposedViewSize, subviews: Subviews, cache: inout ()) -> CGSize {
        arrangement(width: proposal.width ?? .infinity, subviews: subviews).size
    }
    func placeSubviews(in bounds: CGRect, proposal: ProposedViewSize, subviews: Subviews, cache: inout ()) {
        let layout = arrangement(width: bounds.width, subviews: subviews)
        for (index, origin) in layout.origins.enumerated() {
            subviews[index].place(at: CGPoint(x: bounds.minX + origin.x, y: bounds.minY + origin.y), proposal: .unspecified)
        }
    }
    private func arrangement(width: CGFloat, subviews: Subviews) -> (size: CGSize, origins: [CGPoint]) {
        var x: CGFloat = 0, y: CGFloat = 0, height: CGFloat = 0, used: CGFloat = 0
        var origins: [CGPoint] = []
        for view in subviews {
            let size = view.sizeThatFits(.unspecified)
            if x > 0 && x + size.width > width { x = 0; y += height + spacing; height = 0 }
            origins.append(CGPoint(x: x, y: y)); used = max(used, x + size.width)
            x += size.width + spacing; height = max(height, size.height)
        }
        return (CGSize(width: width.isFinite ? min(width, used) : used, height: origins.isEmpty ? 0 : y + height), origins)
    }
}
