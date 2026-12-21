import SwiftUI
import shared

final class AddonViewModelWrapper: ObservableObject {
    let viewModel = KoinViewModelFactory.addonViewModel()
    @Published var state: AddonUiState
    private var collector: Closeable?
    init() {
        state = viewModel.state.value as! AddonUiState
        collector = FlowCollectorHelper.shared.collect(flow: viewModel.state) { [weak self] value in
            DispatchQueue.main.async { if let value = value as? AddonUiState { self?.state = value } }
        }
    }
    deinit { collector?.close() }
    @MainActor func install(_ url: URL, owner: String) async throws {
        guard owner == AppleViewModels.shared.nativeFeatures().owner() else { throw CancellationError() }
        let text = url.absoluteString
        if state.addons.contains(where: { $0.manifestUrl == text }) { return }
        guard viewModel.isInstallAllowed(manifestUrl: text) else { throw ExtensionLinkError.message("This extension is not available on this platform.") }
        viewModel.setInstallUrl(url: text)
        viewModel.installAddon()
        let deadline = Date().addingTimeInterval(45)
        while Date() < deadline {
            try Task.checkCancellation()
            guard owner == AppleViewModels.shared.nativeFeatures().owner() else { throw CancellationError() }
            let current = viewModel.state.value as! AddonUiState
            if !current.isInstalling {
                if current.addons.contains(where: { $0.manifestUrl == text }) { return }
                if current.installError != nil { throw ExtensionLinkError.message("The extension could not be installed. Check its configured manifest URL and try again.") }
            }
            try await Task.sleep(for: .milliseconds(100))
        }
        throw ExtensionLinkError.message("Installation is taking longer than expected. Check Installed before trying again.")
    }
}

private struct ExtensionPreview: Identifiable {
    let id = UUID()
    let document: ExtensionLinkDocument
    let installed: Bool
}

struct AddonManagerScreen: View {
    var initialURL = ""
    var initialURLConsumed: () -> Void = {}
    @StateObject private var wrapper = AddonViewModelWrapper()
    @ObservedObject private var preferences = ApplePreferencesStore.shared
    @State private var link = ""
    @FocusState private var linkFocused: Bool
    @State private var loading = false
    @State private var message: String?
    @State private var error: String?
    @State private var preview: ExtensionPreview?
    @State private var task: Task<Void, Never>?
    @State private var removeTarget: InstalledAddon?
    @State private var didHandleInitialURL = false

    var body: some View {
        List {
            Section {
                Label("Add an extension", systemImage: "puzzlepiece.extension").font(.headline)
                Text("Paste a manifest or collection link supplied by the extension provider you choose. Preview it before installing.").font(.subheadline).foregroundStyle(.secondary)
                TextField("JSON or manifest URL", text: $link)
                    .focused($linkFocused)
                    .keyboardType(.URL).textInputAutocapitalization(.never).autocorrectionDisabled()
                    .submitLabel(.go).onSubmit(loadLink).accessibilityIdentifier("extensions.url")
                Button(action: loadLink) {
                    HStack { Label("Preview link", systemImage: "arrow.down.doc"); Spacer(); if loading { ProgressView() } }
                }.disabled(loading || link.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty).accessibilityIdentifier("extensions.preview")
                NavigationLink("How extensions work") { ExtensionInstructionsScreen() }
                    .accessibilityIdentifier("extensions.instructions")
            }
            if let error { Section { AppleUILabel(error, systemImage: "exclamationmark.circle").foregroundStyle(.red) }.accessibilityIdentifier("extensions.error") }
            if let message { Section { AppleUILabel(message, systemImage: "checkmark.circle").foregroundStyle(.secondary) }.accessibilityIdentifier("extensions.message") }
            Section("Your metadata providers") {
                Text("Torve starts without a metadata provider. Install a compatible metadata extension to add movies, shows, artwork and descriptions.")
                    .font(.subheadline).foregroundStyle(.secondary)
                Text("Choose the metadata language in the extension’s configuration, then install its personal manifest URL.")
                    .font(.footnote).foregroundStyle(.secondary)
            }.accessibilityIdentifier("extensions.userMetadata")
            Section("Playback status") {
                NavigationLink { AppleDownloadProgressSettingsView() } label: {
                    Label("Download progress", systemImage: "chart.bar.xaxis")
                }.accessibilityIdentifier("extensions.downloadProgress")
            }
            Section("Installed extensions") {
                if wrapper.state.isLoading { ProgressView() }
                else if wrapper.state.addons.isEmpty {
                    VStack(alignment: .leading, spacing: 8) {
                        Text("No external extensions installed").font(.body.weight(.medium))
                        Text("Add a provider’s manifest or collection URL for additional catalogues, subtitles or playback sources.").font(.subheadline).foregroundStyle(.secondary)
                    }.padding(.vertical, 8).accessibilityIdentifier("extensions.empty")
                }
                ForEach(wrapper.state.addons, id: \.manifestUrl) { addon in
                    VStack(alignment: .leading, spacing: 10) {
                        HStack {
                            VStack(alignment: .leading, spacing: 4) {
                                HStack(alignment: .firstTextBaseline, spacing: 8) {
                                    Text(addon.manifest.name).font(.body.weight(.semibold))
                                    ExtensionOriginBadge(origin: .external)
                                }
                                AppleUIText(URL(string: addon.manifestUrl)?.host ?? "Extension provider").font(.caption).foregroundStyle(.secondary)
                            }
                            Spacer()
                            Toggle("Enable \(addon.manifest.name)", isOn: Binding(get: { addon.isEnabled }, set: { wrapper.viewModel.toggleAddon(manifestUrl: addon.manifestUrl, enabled: $0) })).labelsHidden()
                        }
                        HStack {
                            Button("Details & configuration") { loadInstalled(addon) }
                                .buttonStyle(.borderless).font(.subheadline).disabled(loading)
                                .accessibilityIdentifier("extensions.details.\(addon.manifest.id)")
                            Spacer()
                            Button("Remove", role: .destructive) { removeTarget = addon }
                                .buttonStyle(.borderless).font(.subheadline)
                                .accessibilityIdentifier("extensions.remove.\(addon.manifest.id)")
                        }
                    }.padding(.vertical, 6)
                }
            }
        }
        .localizedNavigationTitle("Extensions")
        .sheet(item: $preview) { item in
            ExtensionImportSheet(preview: item, wrapper: wrapper) { summary in message = summary; link = "" }
        }
        .confirmationDialog("Remove extension?", isPresented: Binding(get: { removeTarget != nil }, set: { if !$0 { removeTarget = nil } }), titleVisibility: .visible) {
            Button("Remove", role: .destructive) {
                if let addon = removeTarget { wrapper.viewModel.removeAddonOnly(manifestUrl: addon.manifestUrl) }
                removeTarget = nil
            }
        } message: { Text("This removes the extension from your Torve account. Its provider account and configuration are kept.") }
        .onAppear {
            guard !didHandleInitialURL else { return }
            didHandleInitialURL = true
            let suppliedURL = initialURL
            initialURLConsumed()
            if !suppliedURL.isEmpty && link.isEmpty { link = suppliedURL; loadLink() }
        }
        .onChange(of: preferences.state.personalDataUserId) { _, _ in task?.cancel(); preview = nil; link = ""; error = nil; message = nil; loading = false }
        .onDisappear { task?.cancel() }
    }
    private func loadLink() {
        linkFocused = false
        guard !loading else { return }
        error = nil; message = nil
        do { load(try ExtensionLinkDecoder.url(link), installed: false) }
        catch { self.error = error.localizedDescription }
    }
    private func loadInstalled(_ addon: InstalledAddon) {
        error = nil; message = nil
        do { load(try ExtensionLinkDecoder.manifestURL(addon.manifestUrl), installed: true) }
        catch { self.error = error.localizedDescription }
    }
    private func load(_ url: URL, installed: Bool) {
        loading = true
        let owner = AppleViewModels.shared.nativeFeatures().owner()
        task?.cancel()
        task = Task { @MainActor in
            defer { loading = false }
            do {
                let document = try await ExtensionLinkLoader().load(url)
                try Task.checkCancellation()
                guard owner == AppleViewModels.shared.nativeFeatures().owner() else { return }
                preview = ExtensionPreview(document: document, installed: installed)
            } catch is CancellationError { }
            catch { if !Task.isCancelled && owner == AppleViewModels.shared.nativeFeatures().owner() { self.error = error.localizedDescription } }
        }
    }
}

private struct ExtensionImportSheet: View {
    let preview: ExtensionPreview
    @ObservedObject var wrapper: AddonViewModelWrapper
    let completed: (String) -> Void
    @Environment(\.dismiss) private var dismiss
    @Environment(\.openURL) private var openURL
    @State private var selected = Set<String>()
    @State private var busy = false
    @State private var progress = ""
    @State private var failures: [String] = []
    @State private var installTask: Task<Void, Never>?
    @State private var configureTarget: URL?
    @State private var imported = Set<String>()
    @State private var reviewed: [String: ExtensionLinkEntry] = [:]
    private var document: ExtensionLinkDocument { preview.document }
    private var pendingReview: Bool {
        document.isCollection && selectedEntries.contains { reviewed[$0.id] == nil }
    }
    private func installed(_ entry: ExtensionLinkEntry) -> Bool {
        imported.contains(entry.id) || wrapper.state.addons.contains { $0.manifestUrl == entry.id }
    }
    private var selectedEntries: [ExtensionLinkEntry] {
        document.entries.map { reviewed[$0.id] ?? $0 }.filter {
            selected.contains($0.id) && !installed($0) && !$0.requiresConfiguration
        }
    }
    private var installButtonTitle: String {
        if document.entries.allSatisfy(installed) { return document.isCollection ? "All extensions installed" : "Installed" }
        if selectedEntries.isEmpty { return document.isCollection ? "Select extensions to install" : "Configure with provider first" }
        if pendingReview { return "Review selected extensions" }
        return document.isCollection ? "Install selected (\(selectedEntries.count))" : "Install extension"
    }
    var body: some View {
        NavigationStack {
            List {
                Section {
                    Text(document.name).font(.title3.weight(.semibold))
                    if !document.summary.isEmpty { Text(document.summary).font(.subheadline).foregroundStyle(.secondary) }
                    if !document.isCollection && !preview.installed { Text("Review this extension before installing it.").font(.subheadline).foregroundStyle(.secondary) }
                }
                Section(document.isCollection ? "Available in this collection" : "Extension") {
                    ForEach(document.entries) { item in
                        let entry = reviewed[item.id] ?? item
                        VStack(alignment: .leading, spacing: 8) {
                            if document.isCollection && !installed(entry) {
                                Toggle(isOn: Binding(get: { selected.contains(entry.id) }, set: { if $0 { selected.insert(entry.id) } else { selected.remove(entry.id) } })) { entryLabel(entry) }.disabled(busy)
                            } else { entryLabel(entry) }
                            if installed(entry) { Label("Installed", systemImage: "checkmark.circle").font(.caption).foregroundStyle(.secondary) }
                            if installed(entry) && !entry.catalogues.isEmpty {
                                NavigationLink("Browse catalogue") { ExtensionCatalogueScreen(entry: entry, wrapper: wrapper) }
                                    .buttonStyle(.borderless).font(.subheadline).accessibilityIdentifier("extensions.catalogue")
                            }
                            if entry.requiresConfiguration { Text("Configure this extension with its provider, then add the personal manifest URL it supplies.").font(.subheadline).foregroundStyle(.secondary) }
                            if (!document.isCollection || reviewed[entry.id] != nil), let url = entry.configurationURL {
                                Button("Configure with provider") { configureTarget = url }.buttonStyle(.borderless).font(.subheadline).disabled(busy).accessibilityIdentifier("extensions.configure")
                            }
                        }.padding(.vertical, 4)
                    }
                }
                Section { Text("Installed providers receive requests for the titles you browse or play, according to their capabilities. Torve does not send saved service credentials to an extension automatically.").font(.footnote).foregroundStyle(.secondary) }
                if busy { Section { HStack { ProgressView(); AppleUIText(progress).font(.subheadline) } }.accessibilityIdentifier("extensions.installing") }
                if !failures.isEmpty { Section("Could not install") { ForEach(failures, id: \.self) { Text($0).font(.subheadline).foregroundStyle(.red) } } }
            }
            .safeAreaInset(edge: .bottom) {
                if !preview.installed {
                    Button(installButtonTitle, action: installSelected)
                        .buttonStyle(AppleAccessButtonStyle(tone: .primary, expanded: true))
                        .disabled(busy || selectedEntries.isEmpty || wrapper.state.isInstalling)
                        .accessibilityIdentifier("extensions.install")
                        .padding(.horizontal, 20).padding(.vertical, 12).background(.ultraThinMaterial)
                }
            }
            .navigationTitle(preview.installed ? "Extension details" : document.isCollection ? "Source collection" : "Extension preview").navigationBarTitleDisplayMode(.inline)
            .toolbar { ToolbarItem(placement: .confirmationAction) { Button("Done") { dismiss() }.disabled(busy).accessibilityIdentifier("extensions.done") } }
            .interactiveDismissDisabled(busy)
            .onAppear { if !document.isCollection && !preview.installed { selected = Set(document.entries.filter { !$0.requiresConfiguration }.map(\.id)) } }
            .onDisappear { installTask?.cancel() }
            .confirmationDialog("Open provider configuration?", isPresented: Binding(get: { configureTarget != nil }, set: { if !$0 { configureTarget = nil } }), titleVisibility: .visible) {
                Button("Continue in browser") { if let url = configureTarget { openURL(url) }; configureTarget = nil }
            } message: { AppleUIText("Configuration opens at \(configureTarget?.host ?? "the extension provider"). Provider credentials are entered there.") }
        }
    }
    private func entryLabel(_ entry: ExtensionLinkEntry) -> some View {
        VStack(alignment: .leading, spacing: 4) {
            HStack(alignment: .firstTextBaseline, spacing: 8) {
                Text(entry.name).font(.body.weight(.medium))
                ExtensionOriginBadge(origin: .external)
            }
            Text(entry.provider).font(.caption).foregroundStyle(.secondary)
            if !entry.summary.isEmpty { Text(entry.summary).font(.subheadline).foregroundStyle(.secondary) }
            if document.isCollection && reviewed[entry.id] == nil {
                Text("Review the provider’s manifest to see what it supplies.").font(.caption).foregroundStyle(.secondary)
            } else if !entry.capabilities.isEmpty {
                Text(entry.capabilities.joined(separator: " · ")).font(.caption.weight(.medium)).foregroundStyle(SVColor.amber)
                if entry.capabilities.contains("Playback") {
                    Text("This provider can return video links for titles you select.").font(.caption)
                }
            }
        }
    }
    private func installSelected() {
        let entries = selectedEntries
        guard !busy, !entries.isEmpty else { return }
        busy = true; failures = []
        let owner = AppleViewModels.shared.nativeFeatures().owner()
        let reviewOnly = pendingReview
        installTask = Task { @MainActor in
            defer { busy = false }
            var successes = 0
            for entry in entries {
                do {
                    try Task.checkCancellation()
                    guard owner == AppleViewModels.shared.nativeFeatures().owner() else { return }
                    if reviewOnly {
                        if reviewed[entry.id] == nil {
                            progress = "Reviewing \(entry.name)…"
                            let manifest = try await ExtensionLinkLoader().review(entry)
                            try Task.checkCancellation()
                            guard owner == AppleViewModels.shared.nativeFeatures().owner() else { return }
                            reviewed[entry.id] = manifest
                            if manifest.requiresConfiguration { selected.remove(entry.id) }
                        }
                        continue
                    }
                    progress = "Installing \(entry.name)…"
                    try await wrapper.install(entry.manifestURL, owner: owner)
                    imported.insert(entry.id); selected.remove(entry.id); successes += 1
                } catch is CancellationError { return }
                catch { failures.append("\(entry.name): \(error.localizedDescription)") }
            }
            guard !reviewOnly, owner == AppleViewModels.shared.nativeFeatures().owner() else { return }
            if successes > 0 { completed(successes == 1 ? "Extension installed." : "\(successes) extensions installed.") }
            if failures.isEmpty { dismiss() }
        }
    }
}

// Origin describes how functionality is delivered. A manifest's publisher, host,
// "builtIn" claim or installedFrom (app/web/sync) cannot make an import built-in.
private enum ExtensionOrigin: String {
    case builtIn = "Built-in"
    case external = "External"
}

private struct ExtensionOriginBadge: View {
    let origin: ExtensionOrigin
    var body: some View {
        Text(origin.rawValue)
            .font(.caption2.weight(.semibold))
            .foregroundStyle(.secondary)
            .padding(.horizontal, 8).padding(.vertical, 4)
            .background(.quaternary, in: Capsule())
            .fixedSize()
            .accessibilityIdentifier("extensions.origin.\(origin == .builtIn ? "builtIn" : "external")")
    }
}

private struct ExtensionInstructionsScreen: View {
    var body: some View {
        List {
            Section("Add from a link") {
                Label("Get a manifest or collection URL from the extension provider you choose.", systemImage: "1.circle")
                Label("Paste it into Extensions and tap Preview link. A manifest usually ends in /manifest.json.", systemImage: "2.circle")
                Label("Review the provider and capabilities, then confirm installation. For a collection, choose the extensions you want first.", systemImage: "3.circle")
                Text("Opening a manifest in a browser displays JSON. Paste its URL into Torve to preview and install it.")
                    .font(.subheadline).foregroundStyle(.secondary)
            }
            Section("Provider configuration") {
                Text("If an extension needs setup, use Configure with provider in its preview. Complete setup on the provider’s website, then add the personal manifest URL it supplies.")
                Text("Manage your account with the provider. Playback extensions must supply playable video links.")
                    .font(.subheadline).foregroundStyle(.secondary)
            }
            Section("What extensions can add") {
                Label("Catalogues and title information", systemImage: "rectangle.stack")
                Label("Playback sources", systemImage: "play.circle")
                Label("Subtitles", systemImage: "captions.bubble")
                Text("Torve supports compatible HTTP/JSON extensions. Executable plug-ins and manifests for a different extension system are not supported.")
                    .font(.subheadline).foregroundStyle(.secondary)
            }
            Section("Add a metadata extension") {
                Label("Choose a compatible metadata extension and open its configuration page.", systemImage: "1.circle")
                Label("Choose your metadata language and any provider settings, then copy the configured manifest URL.", systemImage: "2.circle")
                Label("In Torve, open Extensions, paste the URL, tap Preview link, then Install.", systemImage: "3.circle")
                Text("Catalogue listings, artwork, translations, ratings and episodes come from your installed extensions. Availability depends on the provider and its configuration.")
                    .font(.subheadline).foregroundStyle(.secondary)
            }

        }
        .navigationTitle("How extensions work").navigationBarTitleDisplayMode(.inline)
        .accessibilityIdentifier("extensions.instructions.screen")
    }
}
