import SwiftUI

struct SectionHeader: View {
    let title: String
    var onSeeAll: (() -> Void)? = nil

    var body: some View {
        HStack(spacing: 10) {
            Text(LocalizedStringKey(title))
                .font(.title3.bold())
                .foregroundColor(SVColor.onSurface)
                .accessibilityAddTraits(.isHeader)
            Spacer()
            if let action = onSeeAll {
                Button(action: action) {
                    PhoneShelfAction()
                }
                .accessibilityLabel(Text("See All") + Text(verbatim: " ") + Text(LocalizedStringKey(title)))
                .accessibilityIdentifier("shelf.seeAll.\(title)")
            }
        }
        .padding(.horizontal)
    }
}


struct PhoneShelfAction: View {
    var body: some View {
        HStack(spacing: 4) {
            Text("See All")
            Image(systemName: "chevron.right").font(.caption.bold())
        }.foregroundStyle(AppleAccessTheme.action).font(.subheadline.weight(.medium))
            .frame(minHeight: 44).contentShape(Rectangle())
    }
}

struct PhoneGenreLabel: ViewModifier {
    var selected = false
    func body(content: Content) -> some View {
        content.font(.subheadline.weight(.semibold))
            .foregroundStyle(selected ? .black : Color.primary)
            .padding(.horizontal, 15).frame(height: 34)
            .background(selected ? AppleAccessTheme.accent : Color.primary.opacity(0.065), in: Capsule())
            .overlay(Capsule().stroke(Color.primary.opacity(selected ? 0 : 0.13)))
            .frame(minHeight: 44).contentShape(Rectangle())
    }
}
