import SwiftUI
import UIKit

/// Shared controls for the provider's short-lived device authorization code.
struct DeviceAuthorizationView: View {
    let serviceName: String
    let userCode: String
    let verificationURL: String
    let isPolling: Bool
    @State private var copied = false

    private var activationURL: URL? {
        guard let url = URL(string: verificationURL),
              ["https", "http"].contains(url.scheme?.lowercased() ?? ""),
              url.host != nil else { return nil }
        return url
    }

    var body: some View {
        VStack(alignment: .leading, spacing: 16) {
            Text("Open the authorization page and enter this code:")
                .font(.subheadline)
                .foregroundStyle(.secondary)

            HStack(spacing: 16) {
                Text(userCode)
                    .font(.system(.title, design: .monospaced).bold())
                    .foregroundStyle(SVColor.amber)
                    .textSelection(.enabled)
                    .minimumScaleFactor(0.7)
                    .lineLimit(1)
                    .accessibilityIdentifier("authorization.code")
                Spacer(minLength: 0)
                Button {
                    UIPasteboard.general.string = userCode
                    copied = true
                } label: {
                    AppleUILabel(copied ? "Copied" : "Copy code", systemImage: copied ? "checkmark" : "doc.on.doc")
                        .font(.subheadline)
                }
                .buttonStyle(.bordered)
                .accessibilityIdentifier("authorization.copy")
            }

            if let url = activationURL {
                Link(destination: url) {
                    Label("Open \(serviceName)", systemImage: "arrow.up.right.square")
                        .frame(maxWidth: .infinity)
                }
                .buttonStyle(.borderedProminent)
                .tint(SVColor.amber)
                .foregroundStyle(.black)
                .accessibilityIdentifier("authorization.open")

                Link(verificationURL, destination: url)
                    .font(.caption)
                    .textSelection(.enabled)
            }

            if isPolling {
                HStack(spacing: 10) {
                    ProgressView()
                    Text("Waiting for authorization...")
                        .font(.subheadline)
                        .foregroundStyle(.secondary)
                }
            }
        }
        .padding(.vertical, 4)
        .onChange(of: userCode) { _, _ in copied = false }
    }
}
