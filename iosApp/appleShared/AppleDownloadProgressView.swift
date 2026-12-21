import SwiftUI
import shared

struct AppleDownloadProgressSettingsView: View {
    @ObservedObject private var preferences = ApplePreferencesStore.shared
    @State private var connected: [AppleDownloadProgressService] = []
    private var owner: String { AppleViewModels.shared.nativeFeatures().owner() }
    var body: some View {
        #if os(tvOS)
        ScrollView {
            VStack(alignment: .leading, spacing: 28) {
                Text("Download progress").font(AppleTypography.title)
                if connected.isEmpty {
                    VStack(alignment: .leading, spacing: 18) {
                        Label("Connect from a source", systemImage: "arrow.down.circle")
                            .font(AppleTypography.title2)
                        Text("Open a source and connect its service when download status is available. Only that service’s setup is shown.")
                            .font(AppleTypography.body).foregroundStyle(AppleAccessTheme.muted)
                        Text("Playback does not require a separate progress connection.")
                            .font(AppleTypography.body).foregroundStyle(AppleAccessTheme.muted)
                    }.padding(32).frame(maxWidth: .infinity, alignment: .leading)
                        .background(AppleAccessTheme.surface, in: RoundedRectangle(cornerRadius: 24))
                } else {
                    Text("Connected services").font(AppleTypography.headline)
                    ForEach(connected, id: \.rawValue) { service in
                        NavigationLink { AppleDownloadConnectionView(service: service) } label: {
                            HStack { Label(service.name, systemImage: "checkmark.circle"); Spacer(); Image(systemName: "chevron.right") }
                        }.buttonStyle(TVSettingsButtonStyle())
                    }
                }
            }.padding(TVLayout.pageInset).frame(maxWidth: 1400, alignment: .leading)
        }.frame(maxWidth: .infinity, maxHeight: .infinity)
            .background(AppleAccessTheme.background.ignoresSafeArea())
            .accessibilityIdentifier("downloadProgress.settings")
            .task(id: owner) { loadConnections() }
        #else
        AppleSettingsForm {
            if connected.isEmpty {
                Section {
                    Label("Progress connects from a source", systemImage: "arrow.down.circle")
                    Text("Open a source, then connect its service if download status is available. Playback does not require a separate progress connection.")
                        .font(AppleTypography.subheadline).foregroundStyle(.secondary)
                }
            } else {
                Section("Connected services") {
                    ForEach(connected, id: \.rawValue) { service in
                        NavigationLink(service.name) { AppleDownloadConnectionView(service: service) }
                    }
                }
            }
        }.applePageTitle("Download progress")
            .task(id: owner) { loadConnections() }
        #endif
    }
    private func loadConnections() {
        connected = AppleDownloadProgressService.allCases.filter { AppleDownloadProgressConnections.read(owner: owner, service: $0) != nil }
    }
}

/// Context is taken from the selected source, never from a broad Usenet filter.
struct AppleSourceProgressContext {
    var service: AppleDownloadProgressService?
    var name: String?
    init(_ source: ParsedStream?) {
        guard let source else { return }
        if source.accelerationProvenanceKind == .usenetNzbdav { name = "Usenet gateway"; return }
        let directUsenet = ["nzbdav", "altmount", "sabnzbd", "easynews", "stremio_nntp", "stremthru_newz", "aiostreams"]
        guard SourceFilters.shared.matches(stream: source, filter: "USENET") || directUsenet.contains(source.downloadService ?? "") else { return }
        if let declared = source.downloadService?.lowercased(), !declared.isEmpty {
            service = AppleDownloadProgressService(rawValue: declared)
            name = service?.name ?? ["easynews":"Easynews", "aiostreams":"AIOStreams", "nzbdav":"NZBDav", "altmount":"AltMount",
                "stremthru_newz":"StremThru Newz", "stremio_nntp":"NNTP", "nzbget":"NZBGet"][declared]
            return
        }
        let label = source.addonName + " " + (source.source ?? "")
        service = AppleDownloadProgressService.allCases.first { value in
            label.range(of: "\\b" + value.rawValue + "\\b", options: [.regularExpression, .caseInsensitive]) != nil
        }
        name = service?.name
        if name == nil && label.localizedCaseInsensitiveContains("easynews") { name = "Easynews" }
    }
}

struct AppleDownloadConnectionView: View {
    let service: AppleDownloadProgressService
    @ObservedObject private var preferences = ApplePreferencesStore.shared
    @State private var key = ""
    @State private var address = ""
    @State private var connected = false
    @State private var saving = false
    @State private var message: String?
    @State private var task: Task<Void, Never>?
    @State private var showPrivacy = false
    private var owner: String { AppleViewModels.shared.nativeFeatures().owner() }

    var body: some View {
        AppleSettingsForm {
            Section {
                AppleUILabel(connected ? "Connected on this device" : "Optional download status", systemImage: connected ? "checkmark.circle" : "arrow.down.circle")
                AppleUIText("Show \(service.name)’s preparation status while your source opens.").font(AppleTypography.subheadline).foregroundStyle(.secondary)
            }
            Section { manualFields }
            if connected {
                Section {
                    Button("Disconnect", role: .destructive) {
                        task?.cancel(); key = ""
                        if AppleDownloadProgressConnections.remove(owner: owner, service: service) { connected = false; message = nil }
                        else { message = "Could not disconnect. Try again." }
                    }.accessibilityIdentifier("download.status.disconnect")
                }
            }
            if let message { Section { AppleUIText(message).font(AppleTypography.subheadline).accessibilityIdentifier("download.status.message") } }
            Section {
                #if os(tvOS)
                Button("Connection details") { showPrivacy.toggle() }
                if showPrivacy { connectionPrivacy }
                #else
                DisclosureGroup("Connection details") {
                    connectionPrivacy
                }
                #endif
            }.font(AppleTypography.subheadline).foregroundStyle(.secondary)
        }.applePageTitle("\(service.name) progress")
            #if os(tvOS)
            .frame(maxWidth: .infinity, maxHeight: .infinity)
            .background(AppleAccessTheme.background.ignoresSafeArea())
            #endif
            .task(id: "\(owner):\(service.rawValue)") {
                task?.cancel(); key = ""; message = nil; saving = false
                let account = owner, current = AppleDownloadProgressConnections.read(owner: account, service: service)
                connected = current != nil; address = current?.address ?? ""
            }
            .onDisappear { task?.cancel(); key = "" }
    }
    private var connectionPrivacy: some View {
        AppleUIText("Reads status only from \(service.name). Credentials stay in this device’s Keychain and are excluded from cloud backups and sync. Playback remains with your extension.")
    }
    @ViewBuilder private var manualFields: some View {
        TextField("Server address", text: $address).appleTVTextEntry("Server address", text: $address).autocorrectionDisabled()
            #if os(iOS)
            .textInputAutocapitalization(.never).keyboardType(.URL)
            #endif
        SecureField(connected ? "New API key (optional)" : "API key", text: $key).appleTVTextEntry(connected ? "New API key (optional)" : "API key", text: $key, secure: true)
            .textContentType(.password).autocorrectionDisabled()
            #if os(iOS)
            .textInputAutocapitalization(.never)
            #endif
            .accessibilityIdentifier("download.status.key")
        Button(saving ? "Connecting…" : "Connect") { connect() }
            .disabled(saving || (!connected && key.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty) || address.isEmpty)
            .accessibilityIdentifier("download.status.connect")
    }
    private func connect() {
        let account = owner
        let value = key.trimmingCharacters(in: .whitespacesAndNewlines)
        let connection = AppleDownloadProgressConnection(service: service,
            apiKey: value.isEmpty ? AppleDownloadProgressConnections.read(owner: account, service: service)?.apiKey ?? "" : value,
            address: address.trimmingCharacters(in: .whitespacesAndNewlines))
        saving = true; message = nil; key = ""
        task = Task { @MainActor in
            defer { if account == owner { saving = false } }
            do {
                _ = try await AppleDownloadProgressClient().downloads(connection)
                try Task.checkCancellation(); guard owner == account else { return }
                try AppleDownloadProgressConnections.save(connection, owner: account)
                connected = true; message = "Connected."
            } catch is CancellationError { }
              catch AppleDownloadStatusError.accessDenied { if !Task.isCancelled && account == owner { message = "The service refused this API key. Check it and try again." } }
              catch { if !Task.isCancelled && account == owner { message = "Could not read progress. Check the connection and try again." } }
        }
    }
}

@MainActor private final class AppleDownloadProgressModel: ObservableObject {
    @Published var jobs: [AppleProviderDownload] = []
    @Published var connected = false
    @Published var message: String?
    @Published var selectedID: String?
    private var release: String?
    var selected: AppleProviderDownload? {
        if let selectedID { return jobs.first { $0.id == selectedID } }
        return AppleProviderDownload.match(release: release, jobs: jobs)
    }
    func follow(owner: String, release: String?, service: AppleDownloadProgressService) async {
        self.release = release; jobs = []; selectedID = nil; message = nil
        guard let connection = AppleDownloadProgressConnections.read(owner: owner, service: service) else { connected = false; return }
        connected = true
        let client = AppleDownloadProgressClient()
        while !Task.isCancelled && owner == AppleViewModels.shared.nativeFeatures().owner() {
            var delay: UInt64 = 10
            do {
                let result = try await client.downloads(connection)
                guard !Task.isCancelled, owner == AppleViewModels.shared.nativeFeatures().owner() else { return }
                jobs = result; message = nil
            } catch is CancellationError { return }
              catch AppleDownloadStatusError.accessDenied {
                  guard !Task.isCancelled, owner == AppleViewModels.shared.nativeFeatures().owner() else { return }
                  jobs = []; message = "Reconnect \(service.name) to read progress."; return
              }
              catch AppleDownloadStatusError.rateLimited(let retryAfter) {
                  guard !Task.isCancelled, owner == AppleViewModels.shared.nativeFeatures().owner() else { return }
                  message = "Status checks are temporarily limited. Checking again shortly."; delay = UInt64(retryAfter)
              }
              catch {
                  guard !Task.isCancelled, owner == AppleViewModels.shared.nativeFeatures().owner() else { return }
                  message = "Status is temporarily unavailable. Playback preparation continues."
              }
            do { try await Task.sleep(nanoseconds: delay * 1_000_000_000) } catch { return }
        }
        jobs = []
    }
}

/// Progress for the selected source or a connected queue.
struct AppleSourceOpeningCard: View {
    let releaseTitle: String?
    let context: AppleSourceProgressContext
    var startedAt: Int64? = nil
    var onCancel: (() -> Void)? = nil

    var body: some View {
        Group {
            if let service = context.service {
                AppleDownloadProgressView(releaseTitle: releaseTitle, service: service, onCancel: onCancel)
            } else {
                AppleOpeningProgressSurface(onCancel: onCancel) {
                    HStack(spacing: 12) {
                        ProgressView().frame(width: 40, height: 40)
                        VStack(alignment: .leading, spacing: 3) {
                            AppleUIText(startedAt == nil ? "Opening source" : "Preparing video").font(AppleTypography.headline)
                            AppleUIText(context.name.map { "Waiting for \($0)" } ?? "Waiting for your provider").foregroundStyle(.secondary)
                        }
                        Spacer(minLength: 0)
                    }
                    if let releaseTitle { Text(releaseTitle).foregroundStyle(.secondary).lineLimit(2) }
                    Text("Playback will start automatically when the video is ready.")
                        .foregroundStyle(.secondary).fixedSize(horizontal: false, vertical: true)
                    if let startedAt {
                        Label {
                            Text(Date(timeIntervalSince1970: Double(startedAt) / 1000), style: .timer).monospacedDigit()
                        } icon: { Image(systemName: "clock") }
                            .font(AppleTypography.footnote).foregroundStyle(.secondary)
                            .accessibilityIdentifier("sources.preparingElapsed")
                    }
                }
            }
        }.accessibilityElement(children: .contain).accessibilityIdentifier("sources.opening")
    }
}

private struct AppleOpeningProgressSurface<Content: View>: View {
    var onCancel: (() -> Void)?
    @ViewBuilder let content: () -> Content
    private var cancelLabelHeight: CGFloat {
        #if os(tvOS)
        0
        #else
        44
        #endif
    }
    var body: some View {
        VStack(alignment: .leading, spacing: 14) {
            content()
            if let onCancel {
                Divider()
                Button(action: onCancel) {
                    Text("Cancel opening").frame(maxWidth: .infinity, minHeight: cancelLabelHeight).contentShape(Rectangle())
                }.font(AppleTypography.subheadline.weight(.medium))
                    #if os(tvOS)
                    .buttonStyle(TVSettingsButtonStyle())
                    #else
                    .buttonStyle(.plain).foregroundStyle(.primary)
                    #endif
                    .accessibilityIdentifier("sources.cancelOpening")
            }
        }.font(AppleTypography.subheadline).padding(16).frame(maxWidth: .infinity, alignment: .leading)
            .background(AppleAccessTheme.surface, in: RoundedRectangle(cornerRadius: 22, style: .continuous))
            .overlay(RoundedRectangle(cornerRadius: 22, style: .continuous).strokeBorder(AppleAccessTheme.border, lineWidth: 0.5))
    }
}

struct AppleDownloadProgressView: View {
    let releaseTitle: String?
    let service: AppleDownloadProgressService
    var onCancel: (() -> Void)? = nil
    @ObservedObject private var preferences = ApplePreferencesStore.shared
    @StateObject private var model = AppleDownloadProgressModel()
    @State private var showConnection = false
    @State private var showDetails = false
    @State private var showOptions = false
    @State private var revision = UUID()
    @Environment(\.dynamicTypeSize) private var dynamicTypeSize
    private var owner: String { AppleViewModels.shared.nativeFeatures().owner() }

    var body: some View {
        AppleOpeningProgressSurface(onCancel: onCancel) {
            if dynamicTypeSize.isAccessibilitySize {
                HStack { stageIcon; Spacer(); options }
                stageHeading
            } else {
                HStack(spacing: 12) { stageIcon; stageHeading; options }
            }
            if let job = model.selected {
                download(job)
            } else {
                if let releaseTitle { Text(releaseTitle).lineLimit(1).truncationMode(.middle).foregroundStyle(.secondary) }
                ProgressView().frame(maxWidth: .infinity, alignment: .leading)
                AppleUIText(model.connected ? "Waiting for a matching job in \(service.name)." : "Connect \(service.name) to see preparation status.")
                    .foregroundStyle(.secondary)
                if model.connected && !model.jobs.isEmpty { chooseDownload }
                if !model.connected {
                    Button("Show progress") { showConnection = true }
                        .buttonStyle(AppleAccessButtonStyle(tone: .primary))
                        .accessibilityIdentifier("sources.download.connection")
                }
            }
            if let message = model.message {
                AppleUILabel(message, systemImage: "info.circle").font(AppleTypography.footnote).foregroundStyle(.secondary)
            }
        }.accessibilityElement(children: .contain).accessibilityIdentifier("sources.download.status")
        .task(id: "\(owner):\(service.rawValue):\(releaseTitle ?? ""):\(revision)") { await model.follow(owner: owner, release: releaseTitle, service: service) }
        .sheet(isPresented: $showConnection, onDismiss: { revision = UUID() }) {
            NavigationStack { AppleDownloadConnectionView(service: service).toolbar { Button("Done") { showConnection = false } } }
        }
        .appleAlert("About download progress", isPresented: $showDetails) {
            Button("Done", role: .cancel) { }
        } message: {
            AppleUIText((model.selected.map(explanation) ?? "Playback starts when your extension returns a video link.") +
                "\n\nProgress comes from the selected service, not your device’s playback buffer. Byte amounts are estimated only for full downloads. Streaming gateways may report preparation instead of a complete download. Playback starts when the extension supplies a video link.")
        }
    }

    private var stageIcon: some View {
        Image(systemName: model.selected.map { symbol($0.stage) } ?? "icloud.and.arrow.down")
            .font(.system(size: 22, weight: .medium)).foregroundStyle(AppleAccessTheme.action)
            .frame(width: 40, height: 40)
            .background(AppleAccessTheme.accent.opacity(0.12), in: RoundedRectangle(cornerRadius: 12))
            .accessibilityHidden(true)
    }
    private var stageHeading: some View {
        VStack(alignment: .leading, spacing: 3) {
            AppleUIText(model.selected.map(title) ?? "Preparing video").font(AppleTypography.headline)
                .accessibilityIdentifier("sources.download.stage")
            AppleUIText("\(service.name) · Usenet").foregroundStyle(.secondary)
        }.fixedSize(horizontal: false, vertical: true).frame(maxWidth: .infinity, alignment: .leading)
    }

    private var options: some View {
        #if os(tvOS)
        Button { showOptions = true } label: {
            Image(systemName: "ellipsis").font(AppleTypography.body.weight(.semibold))
        }.buttonStyle(AppleAccessButtonStyle(compact: true))
            .accessibilityLabel("Download options").accessibilityIdentifier("sources.download.options")
            .sheet(isPresented: $showOptions) {
                TVSettingsDetailPage(title: "Download options", close: { showOptions = false }) {
                    if !model.jobs.isEmpty { chooseDownload }
                    Button("Connection settings") {
                        showOptions = false
                        DispatchQueue.main.asyncAfter(deadline: .now() + 0.3) { showConnection = true }
                    }
                    Button("About progress") {
                        showOptions = false
                        DispatchQueue.main.asyncAfter(deadline: .now() + 0.3) { showDetails = true }
                    }
                }
            }
        #else
        Menu {
            if !model.jobs.isEmpty { chooseDownload }
            Button("Connection settings", systemImage: "link") { showConnection = true }
                .accessibilityIdentifier("sources.download.connection")
            Button("About progress", systemImage: "info.circle") { showDetails = true }
        } label: {
            Image(systemName: "ellipsis").font(AppleTypography.body.weight(.semibold)).foregroundStyle(.secondary)
                .frame(width: 44, height: 44).contentShape(Circle())
        }
            #if os(tvOS)
            .buttonStyle(AppleAccessButtonStyle(compact: true))
            #else
            .buttonStyle(.plain)
            #endif
            .accessibilityLabel("Download options")
            .accessibilityIdentifier("sources.download.options")
        #endif
    }
    private var chooseDownload: some View {
        #if os(tvOS)
        TVValuePicker(title: "Download", identifier: "sources.download.chooseDownload",
            selection: Binding(get: { model.selectedID ?? "" }, set: { model.selectedID = $0.isEmpty ? nil : $0 }),
            options: [("", "Match selected release automatically")] + model.jobs.prefix(30).map { ($0.id, $0.name ?? "Download") })
        #else
        Menu("Choose download") {
            Button("Match selected release automatically") { model.selectedID = nil }
            ForEach(Array(model.jobs.prefix(30))) { job in
                Button(job.name ?? "Download") { model.selectedID = job.id }
            }
        }.accessibilityIdentifier("sources.download.chooseDownload")
        #endif
    }

    @ViewBuilder private func download(_ job: AppleProviderDownload) -> some View {
        AppleUIText(job.name ?? releaseTitle ?? "Download").foregroundStyle(.secondary)
            .lineLimit(1).truncationMode(.middle)
        VStack(alignment: .leading, spacing: 8) {
            if let fraction = job.fraction {
                ProgressView(value: fraction).tint(AppleAccessTheme.action)
                    .accessibilityIdentifier("sources.download.progress")
                ViewThatFits(in: .horizontal) {
                    HStack(alignment: .firstTextBaseline) { percentage(fraction, wholeDownload: job.tracksWholeDownload); Spacer(minLength: 8); amount(job) }
                    VStack(alignment: .leading, spacing: 4) { percentage(fraction, wholeDownload: job.tracksWholeDownload); amount(job) }
                }
            } else { ProgressView() }
        }
        Text(explanation(job)).foregroundStyle(.secondary).fixedSize(horizontal: false, vertical: true)
    }
    private func percentage(_ fraction: Double, wholeDownload: Bool) -> some View {
        Text("\(Int((fraction * 100).rounded(.down)))% " + (wholeDownload ? "downloaded" : "prepared")).fontWeight(.semibold).monospacedDigit()
    }
    private func amount(_ job: AppleProviderDownload) -> some View {
        VStack(alignment: .trailing, spacing: 3) {
            if job.tracksWholeDownload, let downloaded = job.record.downloadedBytes, let total = job.record.size {
                Text("≈ \(bytes(downloaded)) of \(bytes(total))").monospacedDigit()
                    .accessibilityIdentifier("sources.download.amount")
            }
        }.font(AppleTypography.footnote).foregroundStyle(.secondary)
    }
    private func bytes(_ count: Int64) -> String {
        let formatter = ByteCountFormatter(); formatter.countStyle = .file
        formatter.allowsNonnumericFormatting = false
        return formatter.string(fromByteCount: count)
    }
    private func title(_ job: AppleProviderDownload) -> String {
        switch job.stage {
        case .queued: return job.record.downloadFinished == true || job.fraction == 1 ? "Waiting to process" : job.tracksWholeDownload ? "Queued for download" : "Preparing source"
        case .grabbing: return "Fetching NZB"
        case .downloading: return "Downloading video"
        case .checking: return "Checking files"
        case .repairing: return "Repairing files"
        case .unpacking: return "Unpacking video"
        case .finalizing: return "Finalizing video"
        case .processing: return "Preparing video"
        case .ready: return "Opening video"
        case .paused: return "Download paused"
        case .failed: return "Download failed"
        case .expired: return "Download expired"
        }
    }
    private func symbol(_ stage: AppleQueueItem.Stage) -> String {
        switch stage {
        case .checking: return "checkmark.shield"
        case .repairing: return "wrench.and.screwdriver"
        case .unpacking: return "shippingbox"
        case .finalizing, .processing, .grabbing: return "gearshape.2"
        case .ready: return "play.circle"
        case .paused: return "pause.circle"
        case .failed, .expired: return "exclamationmark.triangle"
        default: return "icloud.and.arrow.down"
        }
    }
    private func explanation(_ job: AppleProviderDownload) -> String {
        switch job.stage {
        case .queued: return job.record.downloadFinished == true || job.fraction == 1 ? "\(job.tracksWholeDownload ? "Downloaded" : "Prepared"). Waiting for \(service.name) to start processing." : "Waiting for \(service.name) to start preparing this source."
        case .grabbing: return "\(service.name) is retrieving the NZB file."
        case .downloading: return "Playback starts when your extension supplies a video link."
        case .checking: return "Verifying the downloaded data."
        case .repairing: return "Rebuilding missing or damaged data."
        case .unpacking: return "Extracting the video from its archive."
        case .finalizing: return "Making the video available for playback."
        case .processing: return job.tracksWholeDownload && (job.fraction == 1 || job.record.downloadFinished == true) ? "Downloaded. Waiting for \(service.name) to report the next step." : "\(service.name) is preparing the video for streaming."
        case .ready: return "Files are ready. Waiting for your extension’s video link."
        case .paused: return "Resume this download in \(service.name) to continue."
        case .failed: return "Try another source or check this download in \(service.name)."
        case .expired: return "Choose another source to continue."
        }
    }
}
