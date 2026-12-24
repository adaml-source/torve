import SwiftUI
struct AppleCompanionScreen: View {
    @ObservedObject private var sync = iOSSyncCoordinator.shared
    @State private var target = ""
    @State private var query = ""
    @State private var entry: TVCompanionCode
    @State private var message: String?
    @State private var scanError: String?
    @State private var scanner = false
    init(initialAction: TVCompanionCode.Action = .signIn) {
        var entry = TVCompanionCode()
        entry.choose(initialAction)
        _entry = State(initialValue: entry)
    }

    var body: some View {
        Form {
            Section("TV companion") {
                Picker("TV companion", selection: Binding(get: { entry.action }, set: {
                    entry.choose($0)
                    scanError = nil
                    sync.clearTVCodeFeedback()
                })) {
                    Text("Sign in a TV").tag(TVCompanionCode.Action.signIn)
                    Text("Pair device").tag(TVCompanionCode.Action.pair)
                }.pickerStyle(.menu)
                if !sync.state.isAuthenticated {
                    Text("Sign in to your Torve account").foregroundStyle(.secondary)
                }
                TextField(LocalizedStringKey(entry.action == .signIn ? "TV sign-in code" : "Pairing code"), text: $entry.value)
                    .textInputAutocapitalization(.characters)
                    .autocorrectionDisabled()
                Button { scanner = true } label: { Label("Scan TV code", systemImage: "qrcode.viewfinder") }
                    .disabled(!sync.state.isAuthenticated)
                if let scanError { AppleUIText(scanError).foregroundStyle(.red) }
                Button(LocalizedStringKey(entry.action == .signIn ? "Sign in a TV" : "Pair device")) {
                    guard let code = entry.code else { return }
                    scanError = nil
                    if entry.action == .signIn { sync.signInTV(code) } else { sync.claimPairingCode(code) }
                }.disabled(entry.code == nil || !sync.state.isAuthenticated)
                if sync.state.claimingTVCode { ProgressView() }
                if let status = sync.state.pairingStatus { AppleUIText(status).font(.callout).foregroundStyle(.secondary) }
                if let error = sync.state.error { AppleUIText(error).foregroundStyle(.red) }
            }.disabled(sync.state.claimingTVCode)
            Section("Search on TV") {
                Picker("Device", selection: $target) {
                    Text("Choose a device").tag("")
                    ForEach(sync.targetDevices()) { device in Text(device.deviceName).tag(device.id) }
                }
                TextField("Search on TV", text: $query)
                Button("Send search") {
                    Task { let result = await sync.sendSearchPush(targetDeviceId: target, query: query); switch result { case .success: message = "Search sent"; case .failure(let error): message = error.localizedDescription } }
                }.disabled(target.isEmpty || query.trimmingCharacters(in: .whitespaces).isEmpty)
                if let message { AppleUIText(message).font(.callout).foregroundStyle(.secondary) }
                Text("Remote search and playback use your local Wi-Fi network. Sign in to your Torve account on both devices.").font(.footnote).foregroundStyle(.secondary)
                NavigationLink(value: Route.devices) { Label("Manage paired devices", systemImage: "desktopcomputer") }
            }
        }.localizedNavigationTitle("TV companion").task { await sync.loadDevices() }
        .onChange(of: sync.state.userId) { _, _ in entry.value = ""; scanner = false; scanError = nil }
        .onChange(of: sync.state.pairingStatus) { _, status in if status != nil { entry.value = "" } }
        .sheet(isPresented: $scanner) {
            NavigationStack {
                QrScannerView(onQrDetected: { value in
                    guard scanner else { return }
                    scanner = false
                    sync.clearTVCodeFeedback()
                    scanError = entry.scan(value) ? nil : "This is not a Torve TV code. Enter the code shown on the TV."
                }, onUnavailable: { _ in scanner = false; scanError = "Camera unavailable. Enter the TV code manually." })
                    .localizedNavigationTitle("Scan TV code").toolbar { Button("Cancel") { scanner = false } }
            }
        }
    }
}
