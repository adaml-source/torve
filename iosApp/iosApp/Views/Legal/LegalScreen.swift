import SwiftUI

struct LegalScreen: View {
    var body: some View {
        List {
            Section("Licenses") {
                NavigationLink {
                    licenseDetail(
                        title: "Torve",
                        text: "Torve source code is licensed under AGPL-3.0-or-later.\n\nApple app access is offered through a monthly App Store subscription when the subscription service is available. The App Store shows the price for your region before purchase. Android and Fire TV access remain free. A Torve subscription does not include subscriptions or content rights from connected media services."
                    )
                } label: {
                    Label("Torve", systemImage: "doc.text")
                }

                NavigationLink {
                    licenseDetail(
                        title: "Kotlin Multiplatform",
                        text: "Apache License 2.0\n\nCopyright JetBrains s.r.o.\n\nLicensed under the Apache License, Version 2.0. You may obtain a copy of the License at http://www.apache.org/licenses/LICENSE-2.0"
                    )
                } label: {
                    Label("Kotlin Multiplatform", systemImage: "chevron.left.forwardslash.chevron.right")
                }

                NavigationLink {
                    licenseDetail(
                        title: "Ktor",
                        text: "Apache License 2.0\n\nCopyright JetBrains s.r.o.\n\nLicensed under the Apache License, Version 2.0."
                    )
                } label: {
                    Label("Ktor", systemImage: "network")
                }

                NavigationLink {
                    licenseDetail(
                        title: "Koin",
                        text: "Apache License 2.0\n\nCopyright Arnaud Giuliani, Laurent Music.\n\nLicensed under the Apache License, Version 2.0."
                    )
                } label: {
                    Label("Koin", systemImage: "shippingbox")
                }

                NavigationLink {
                    licenseDetail(
                        title: "SQLDelight",
                        text: "Apache License 2.0\n\nCopyright Square, Inc. / CashApp.\n\nLicensed under the Apache License, Version 2.0."
                    )
                } label: {
                    Label("SQLDelight", systemImage: "cylinder")
                }

                NavigationLink {
                    licenseDetail(
                        title: "Coil",
                        text: "Apache License 2.0\n\nCopyright Coil Contributors.\n\nLicensed under the Apache License, Version 2.0."
                    )
                } label: {
                    Label("Coil", systemImage: "photo")
                }
            }

            Section("Data Sources") {
                AppleMetadataAttribution()
                dataSourceRow(
                    name: "Trakt",
                    description: "Movie and show metadata, discovery, ratings and optional watch tracking. Torve uses Trakt but is not endorsed or certified by Trakt"
                )
                dataSourceRow(
                    name: "MDBList",
                    description: "Curated media lists from MDBList.com."
                )
            }

            Section("Disclaimer") {
                Text("Torve connects to media services you configure and can save selected media locally for offline playback. Connect only services and content you are authorized to use. Playback and download availability also depend on the connected service's permissions and terms.")
                    .font(.caption)
                    .foregroundColor(.secondary)
            }

            Section("Copyright") {
                Text("Copyright 2024-2026 Torve. Licensed under AGPL-3.0-or-later.")
                    .font(.caption)
                    .foregroundColor(.secondary)
            }
        }
        .localizedNavigationTitle("Legal")
    }

    private func licenseDetail(title: String, text: String) -> some View {
        ScrollView {
            Text(text)
                .font(.system(.body, design: .monospaced))
                .padding()
        }
        .navigationTitle(title)
        .navigationBarTitleDisplayMode(.inline)
    }

    private func dataSourceRow(name: String, description: String) -> some View {
        VStack(alignment: .leading, spacing: 4) {
            Text(name)
                .fontWeight(.medium)
            Text(description)
                .font(.caption)
                .foregroundColor(.secondary)
        }
        .padding(.vertical, 2)
    }
}
