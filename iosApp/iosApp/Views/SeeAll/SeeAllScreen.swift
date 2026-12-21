import SwiftUI

struct SeeAllScreen: View {
    let title: String
    let category: String
    let mediaType: String
    var body: some View { AppleSeeAllScreen(title: title, category: category, mediaType: mediaType) }
}
