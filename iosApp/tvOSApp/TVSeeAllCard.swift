import SwiftUI

/// A row's continuation is reachable with the same remote gesture as its posters.
struct TVSeeAllCard: View {
    let title: String
    let width: CGFloat
    let height: CGFloat
    var focus: FocusState<String?>.Binding
    let focusID: String
    let action: () -> Void
    var body: some View {
        Button(action: action) {
            VStack(spacing: 18) {
                Image(systemName: "arrow.right").font(.system(size: 32, weight: .medium))
                Text("See All").font(AppleTypography.title3)
                Text(title).font(AppleTypography.caption).foregroundStyle(AppleAccessTheme.muted)
                    .multilineTextAlignment(.center).lineLimit(2)
            }.padding(20).frame(width: width, height: height)
                .modifier(AppleGlassSurface(radius: 18, active: focus.wrappedValue == focusID, interactive: false))
                .overlay(RoundedRectangle(cornerRadius: 18).strokeBorder(focus.wrappedValue == focusID ? AppleAccessTheme.accent : .clear, lineWidth: 2))
        }.buttonStyle(.plain).focusEffectDisabled().focused(focus, equals: focusID).id(focusID)
            .accessibilityLabel("See All, " + title).accessibilityIdentifier("catalogue.seeAll." + focusID)
    }
}

struct TVPersonalRatingPicker: View {
    let title: String
    var currentRating: Int? = nil
    let submit: (Int) -> Void
    @Environment(\.dismiss) private var dismiss
    @State private var selected = 0
    @FocusState private var focus: Int?
    var body: some View {
        VStack(alignment: .leading, spacing: 24) {
            HStack {
                Text("Your rating").font(AppleTypography.title2)
                Spacer()
                Button("Cancel") { dismiss() }.accessibilityIdentifier("personalRating.cancel")
            }
            Text(title).font(AppleTypography.body).foregroundStyle(AppleAccessTheme.muted).lineLimit(2)
            LazyVGrid(columns: Array(repeating: GridItem(.flexible(), spacing: 16), count: 5), spacing: 16) {
                ForEach(1...10, id: \.self) { score in
                    Button { selected = score } label: { Text("\(score)").frame(maxWidth: .infinity) }
                        .buttonStyle(TVSettingsButtonStyle(selected: selected == score))
                        .focused($focus, equals: score).accessibilityLabel("\(score) out of 10")
                        .accessibilityIdentifier("personalRating.score.\(score)")
                }
            }
            HStack(spacing: 20) {
                Button("Clear rating") { submit(0); dismiss() }.accessibilityIdentifier("personalRating.clear")
                Spacer()
                Button(selected > 0 ? "Save \(selected)/10" : "Choose a score") { submit(selected); dismiss() }
                    .disabled(selected == 0).accessibilityIdentifier("personalRating.save")
            }
        }.padding(TVLayout.panelInset).frame(width: 1000)
            .modifier(AppleGlassSurface(radius: 28, interactive: false))
            .buttonStyle(AppleAccessButtonStyle(compact: true))
            .onAppear { selected = currentRating ?? 0; focus = selected > 0 ? selected : 5 }
    }
}
