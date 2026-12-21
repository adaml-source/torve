import SwiftUI

/// Branded splash screen with animated fade-in.
/// Auto-dismisses after ~2 seconds via the onFinished callback.
struct SplashScreen: View {
    let onFinished: () -> Void

    @State private var logoOpacity: Double = 0
    @State private var subtitleOpacity: Double = 0

    var body: some View {
        ZStack {
            SVColor.obsidian.ignoresSafeArea()

            VStack(spacing: 20) {
                TorveBrandmark().frame(width: 180, height: 52)
                .opacity(logoOpacity)

                // Tagline
                Text("Browse. Pick. Watch.")
                    .font(.system(size: 16, weight: .medium))
                    .foregroundColor(SVColor.onSurfaceVariant)
                    .opacity(subtitleOpacity)
            }
        }
        .onAppear {
            withAnimation(.easeIn(duration: 0.5)) {
                logoOpacity = 1.0
            }
            withAnimation(.easeIn(duration: 0.5).delay(0.6)) {
                subtitleOpacity = 1.0
            }

            DispatchQueue.main.asyncAfter(deadline: .now() + 2.0) {
                onFinished()
            }
        }
    }
}
