import SwiftUI
import shared

struct IntegrationsScreen: View {
    @StateObject private var wrapper = SettingsViewModelWrapper()

    @State private var jellyfinUrl: String = ""
    @State private var jellyfinApiKey: String = ""
    @State private var omdbApiKey: String = ""

    // Kodi add host
    @State private var showAddKodiSheet = false
    @State private var newKodiName: String = ""
    @State private var newKodiIp: String = ""
    @State private var newKodiPort: String = "8080"

    var body: some View {
        List {
            traktSection
            Section("Jellyfin playback servers") {
                AppleJellyfinServerSettings().id(wrapper.state.personalDataUserId)
            }
            jellyfinSection
            plexSection
            Section("Emby") {
                AppleEmbyConnectionFields().id(wrapper.state.personalDataUserId)
            }
            NavigationLink(value: Route.automationConnections) {
                Label("Media automation", systemImage: "externaldrive.badge.plus")
            }.accessibilityIdentifier("integrations.automation")
            omdbSection
            kodiSection
        }
        .localizedNavigationTitle("Integrations")
        .onAppear {
            jellyfinUrl = wrapper.state.jellyfinServerUrl
            jellyfinApiKey = wrapper.state.jellyfinApiKey
            omdbApiKey = wrapper.state.omdbApiKey
            wrapper.viewModel.refreshSettings()
        }
        // Restore finishes in the background. Update untouched fields when its real values arrive.
        // A user's edits stay intact if the field differs from the previous saved value.
        .onChange(of: wrapper.state.jellyfinServerUrl) { old, value in if jellyfinUrl == old { jellyfinUrl = value } }
        .onChange(of: wrapper.state.jellyfinApiKey) { old, value in if jellyfinApiKey == old { jellyfinApiKey = value } }
        .onChange(of: wrapper.state.omdbApiKey) { old, value in if omdbApiKey == old { omdbApiKey = value } }
        .onChange(of: wrapper.state.personalDataUserId) { _, _ in
            jellyfinUrl = wrapper.state.jellyfinServerUrl
            jellyfinApiKey = wrapper.state.jellyfinApiKey
            omdbApiKey = wrapper.state.omdbApiKey
        }
    }

    // Trackers always open their dedicated settings pages, including from this hub.
    private var traktSection: some View {
        Section("Tracking accounts") {
            NavigationLink(value: Route.traktSettings) {
                Label("Trakt.tv", systemImage: "list.bullet")
            }.accessibilityIdentifier("integrations.trakt")
            NavigationLink(value: Route.simklSettings) {
                Label("SIMKL", systemImage: "chart.bar")
            }.accessibilityIdentifier("integrations.simkl")
        }
    }

    // MARK: - Jellyfin

    private var jellyfinSection: some View {
        Section("Jellyfin browsing and account connection") {
            TextField("Server URL", text: $jellyfinUrl)
                .textInputAutocapitalization(.never)
                .autocorrectionDisabled()
                .keyboardType(.URL)
                .accessibilityIdentifier("jellyfin.server")

            SecureField("API Key", text: $jellyfinApiKey)
                .textInputAutocapitalization(.never)
                .autocorrectionDisabled()
                .accessibilityIdentifier("jellyfin.key")

            Button("Connect") {
                wrapper.viewModel.setJellyfinServerUrl(url: jellyfinUrl)
                wrapper.viewModel.setJellyfinApiKey(key: jellyfinApiKey)
                wrapper.viewModel.saveAndTestJellyfinConnection(storageMode: .account)
            }
            .disabled(jellyfinUrl.isEmpty || jellyfinApiKey.isEmpty)
            .accessibilityIdentifier("jellyfin.connect")

            if wrapper.state.jellyfinSaved {
                Button("Remove browsing connection", role: .destructive) {
                    wrapper.viewModel.disconnectJellyfin(onCompleted: {})
                }.disabled(wrapper.state.jellyfinBusy)
            }

            if !wrapper.state.jellyfinProfiles.isEmpty {
                ForEach(wrapper.state.jellyfinProfiles, id: \.id) { profile in
                    HStack {
                        Text(profile.name)
                        Spacer()
                        if wrapper.state.selectedJellyfinUserId == profile.id {
                            Image(systemName: "checkmark")
                                .foregroundColor(SVColor.amber)
                        }
                    }
                    .contentShape(Rectangle())
                    .onTapGesture {
                        wrapper.viewModel.selectJellyfinProfile(userId: profile.id)
                    }
                }
            }

            if let status = wrapper.state.jellyfinStatusMessage {
                AppleUIText(status)
                    .font(.caption)
                    .foregroundColor(.secondary)
            }
        }
    }

    // MARK: - Plex

    private var plexSection: some View {
        Section("Plex servers") { ApplePlexServerSettings().id(wrapper.state.personalDataUserId) }
    }

    // MARK: - OMDB

    private var omdbSection: some View {
        Section {
            SecureField("OMDB API Key", text: $omdbApiKey)
                .textInputAutocapitalization(.never)
                .autocorrectionDisabled()

            Button("Save & Verify") {
                wrapper.viewModel.setOmdbApiKey(key: omdbApiKey)
            }
            .disabled(omdbApiKey.isEmpty)

            if wrapper.state.omdbValidating {
                HStack {
                    ProgressView()
                    Text("Validating...")
                        .foregroundColor(.secondary)
                        .padding(.leading, 8)
                }
            }

            if let result = wrapper.state.omdbValidationResult {
                Label(
                    result == "valid" ? "Key is valid" : result,
                    systemImage: result == "valid" ? "checkmark.circle.fill" : "xmark.circle.fill"
                )
                .foregroundColor(result == "valid" ? SVColor.emerald : SVColor.error)
            }
        } header: {
            Text("OMDB")
        } footer: {
            Text("OMDB provides additional ratings data (IMDb, Rotten Tomatoes, Metacritic). Get a free key at omdbapi.com.")
        }
    }

    // MARK: - Kodi

    private var kodiSection: some View {
        Section {
            if wrapper.state.kodiHosts.isEmpty {
                Text("No Kodi hosts configured")
                    .foregroundColor(.secondary)
            } else {
                ForEach(wrapper.state.kodiHosts, id: \.ip) { host in
                    HStack {
                        VStack(alignment: .leading) {
                            Text(host.name)
                                .fontWeight(.medium)
                            Text("\(host.ip):\(host.port)")
                                .font(.caption)
                                .foregroundColor(.secondary)
                        }
                        Spacer()

                        let testKey = "\(host.ip):\(host.port)"
                        if let resultBool = wrapper.state.kodiTestResult[testKey] as? KotlinBoolean {
                            Image(systemName: resultBool.boolValue ? "checkmark.circle.fill" : "xmark.circle.fill")
                                .foregroundColor(resultBool.boolValue ? SVColor.emerald : SVColor.error)
                        }

                        Button {
                            wrapper.viewModel.testKodiHost(host: host)
                        } label: {
                            Image(systemName: "antenna.radiowaves.left.and.right")
                                .foregroundColor(SVColor.amber)
                        }
                        .buttonStyle(.plain)
                    }
                    .swipeActions(edge: .trailing) {
                        Button(role: .destructive) {
                            wrapper.viewModel.removeKodiHost(host: host)
                        } label: {
                            Label("Delete", systemImage: "trash")
                        }
                    }
                }
            }

            Button {
                newKodiName = ""
                newKodiIp = ""
                newKodiPort = "8080"
                showAddKodiSheet = true
            } label: {
                Label("Add Kodi Host", systemImage: "plus")
            }
        } header: {
            Text("Kodi")
        } footer: {
            Text("Send playback to Kodi instances on your network via JSON-RPC.")
        }
        .sheet(isPresented: $showAddKodiSheet) {
            NavigationStack {
                Form {
                    TextField("Name (e.g. Living Room)", text: $newKodiName)
                    TextField("IP Address", text: $newKodiIp)
                        .textInputAutocapitalization(.never)
                        .autocorrectionDisabled()
                        .keyboardType(.decimalPad)
                    TextField("Port", text: $newKodiPort)
                        .keyboardType(.numberPad)
                }
                .localizedNavigationTitle("Add Kodi Host")
                .navigationBarTitleDisplayMode(.inline)
                .toolbar {
                    ToolbarItem(placement: .cancellationAction) {
                        Button("Cancel") { showAddKodiSheet = false }
                    }
                    ToolbarItem(placement: .confirmationAction) {
                        Button("Add") {
                            let port = Int32(newKodiPort) ?? 8080
                            wrapper.viewModel.addKodiHost(name: newKodiName, ip: newKodiIp, port: port)
                            showAddKodiSheet = false
                        }
                        .disabled(newKodiName.isEmpty || newKodiIp.isEmpty)
                    }
                }
            }
            .presentationDetents([.medium])
        }
    }

}
