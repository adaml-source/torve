#if DEBUG
import SwiftUI

struct TVContentRefinementsReview: View {
    @FocusState private var focus: String?
    @State private var long = false
    @State private var expanded = false
    @State private var truncated = false
    private let short = "On a perilous climb across Thailand's Mount Kwan, two climbers become trapped thousands of feet above the ground, where vertigo-inducing heights, sheer exposure, and impossible odds turn every moment into a fight for survival."
    var body: some View {
        VStack(alignment: .leading, spacing: 32) {
            HStack(spacing: 24) {
                Button("Short synopsis") { long = false }.focused($focus, equals: "short").accessibilityIdentifier("synopsisReview.short")
                Button("Long synopsis") { long = true }.focused($focus, equals: "long").accessibilityIdentifier("synopsisReview.long")
            }
            TVExpandableSynopsis(text: long ? Array(repeating: short, count: 5).joined(separator: " ") : short, focus: $focus,
                onTruncationChange: { truncated = $0 }) { expanded = true }
                .frame(width: 1140)
            Text("Synopsis navigation state").accessibilityIdentifier("synopsisReview.truncated").accessibilityValue(String(truncated))
            AppleMediaTitle(title: "Godzilla: King of the Monsters", logoURL: "http://127.0.0.1:18174/godzilla-logo.png",
                maximumWidth: 650, compact: true, artworkHeight: 128)
            Spacer()
        }.padding(64).frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .topLeading)
            .defaultFocus($focus, "short")
            .sheet(isPresented: $expanded) { Text("Full synopsis").accessibilityIdentifier("synopsisReview.expanded") }
    }
}
#endif
