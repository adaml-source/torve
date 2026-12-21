import SwiftUI
struct AppleCompanionScreen: View {
    @ObservedObject private var sync = iOSSyncCoordinator.shared
    @State private var target = ""
    @State private var query = ""
    @State private var code = ""
    @State private var message: String?
    @State private var signIn = false
    @State private var scanner = false
    var body: some View {
        Form {
            Section("TV companion") {
                Picker("Device", selection: $target) {
                    Text("Choose a device").tag("")
                    ForEach(sync.targetDevices()) { device in Text(device.deviceName).tag(device.id) }
                }
                TextField("Search on TV", text: $query)
                Button("Send search") {
                    Task { let result = await sync.sendSearchPush(targetDeviceId: target, query: query); switch result { case .success: message = "Search sent"; case .failure(let error): message = error.localizedDescription } }
                }.disabled(target.isEmpty || query.trimmingCharacters(in: .whitespaces).isEmpty)
                if let message { AppleUIText(message).font(.callout).foregroundStyle(.secondary) }
            }
            Section("Pair a TV") {
                Toggle("Sign in a TV using its QR code", isOn: $signIn)
                TextField("Pairing code", text: $code).textInputAutocapitalization(.characters)
                Button { scanner = true } label: { Label("Scan TV code", systemImage: "qrcode.viewfinder") }.disabled(!sync.state.isAuthenticated)
                Button(signIn ? "Sign in TV" : "Pair device") { if signIn { sync.signInTV(code) } else { sync.claimPairingCode(code) } }.disabled(code.isEmpty || !sync.state.isAuthenticated)
                Text("Remote search and playback use your local Wi-Fi network. Sign in to your Torve account on both devices.").font(.footnote).foregroundStyle(.secondary)
                if let status = sync.state.pairingStatus { AppleUIText(status).font(.callout).foregroundStyle(.secondary) }
                if let error = sync.state.error { AppleUIText(error).foregroundStyle(.red) }
                NavigationLink(value: Route.devices) { Label("Manage paired devices", systemImage: "desktopcomputer") }
            }
        }.localizedNavigationTitle("TV companion").task { await sync.loadDevices() }
        .sheet(isPresented: $scanner) {
            NavigationStack {
                QrScannerView(onQrDetected: { value in
                    scanner = false
                    if value.hasPrefix("torve-signin:") { signIn = true; code = String(value.dropFirst("torve-signin:".count)); message = "Code scanned. Confirm “Sign in TV” to continue." }
                    else if value.hasPrefix("torve-pair:") { signIn = false; code = String(value.dropFirst("torve-pair:".count)); message = "Code scanned. Confirm “Pair device” to continue." }
                    else { message = "This is not a Torve TV code. Enter the code shown on the TV." }
                }, onUnavailable: { _ in scanner = false; message = "Camera unavailable. Enter the TV code manually." })
                    .localizedNavigationTitle("Scan TV code").toolbar { Button("Cancel") { scanner = false } }
            }
        }
    }
}
