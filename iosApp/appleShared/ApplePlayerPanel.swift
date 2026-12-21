import SwiftUI
import shared

enum ApplePlayerPanel: String, Identifiable {
    #if os(iOS)
    case quality
    #endif
    case settings, audio, subtitles, video, equalizer, picture, speed, info, synopsis, subtitleStyle, subtitleSearch, channels
    var id: String { rawValue }
    var title: String {
        switch self {
        #if os(iOS)
        case .quality: "Playback quality"
        #endif
        case .settings: "Playback settings"
        case .audio: "Audio"
        case .subtitles: "Subtitles"
        case .video: "Video"
        case .equalizer: "Equalizer"
        case .picture: "Picture format"
        case .speed: "Playback speed"
        case .info: "Stream information"
        case .synopsis: "Synopsis"
        case .subtitleStyle: "Subtitle appearance"
        case .subtitleSearch: "Find subtitles"
        case .channels: "Live TV"
        }
    }
}

/// One compact drawer, rather than nested full-screen system sheets over the picture.
struct ApplePlayerPanelContent: View {
    @ObservedObject var engine: ApplePlaybackEngine
    let panel: ApplePlayerPanel
    var canSearch = false
    var changePanel: (ApplePlayerPanel) -> Void
    var timing: (Bool) -> Void
    var close: () -> Void
    var stop: (() -> Void)? = nil
    @State private var subtitleDraft = ApplePlaybackSettings()
    #if os(tvOS)
    private let labelFont = TVLayout.controlFont
    private let detailFont = AppleTypography.caption
    private let sectionFont = AppleTypography.caption.weight(.semibold)
    #else
    private let labelFont = Font.callout.weight(.medium)
    private let detailFont = Font.caption
    private let sectionFont = Font.caption2.weight(.semibold)
    #endif

    var body: some View {
        VStack(alignment: .leading, spacing: 24) {
            switch panel {
            #if os(iOS)
            case .quality:
                if let quality = engine.plexQuality { plexOptions(quality) }
                else { note("Quality choices are unavailable for this source.") }
            #endif
            case .settings:
                if engine.sourceCapabilities.isLocalVideo { playerChoices }
                group("PICTURE & PLAYBACK") {
                    #if os(iOS)
                    if let quality = engine.plexQuality {
                        action("Playback quality", icon: "rectangle.stack", detail: quality.label, destination: .quality, id: "player.settings.quality")
                    }
                    #endif
                    action("Picture format", icon: "aspectratio", detail: engine.settings.picture.shortTitle, destination: .picture, id: "player.settings.picture")
                    action("Playback speed", icon: "speedometer", detail: speedLabel, destination: .speed, id: "player.settings.speed")
                    action("Video", icon: "slider.horizontal.3", detail: "Picture adjustments", destination: .video, id: "player.settings.video")
                }
                group("SOUND & CAPTIONS") {
                    action("Audio", icon: "speaker.wave.2", detail: engine.audioTracks.first(where: \.selected)?.title ?? "Default", destination: .audio, id: "player.settings.audio")
                    action("Subtitles", icon: "captions.bubble", detail: engine.subtitleTracks.first(where: \.selected)?.title ?? "Off", destination: .subtitles, id: "player.settings.subtitles")
                    action("Equalizer", icon: "slider.vertical.3", detail: engine.mode == .compatibility && engine.equalizerEnabled ? engine.settings.eqPreset : "Off", destination: .equalizer, id: "player.settings.equalizer")
                }
                if !engine.sourceCapabilities.isLocalVideo { playerChoices }
                if let stop { Button(action: stop) { Label("Stop playback", systemImage: "stop.circle") }.foregroundStyle(.red).accessibilityIdentifier("player.stop") }
            case .audio:
                group("AUDIO TRACK") {
                    ForEach(engine.audioTracks) { track in
                        choice(trackLabel(track.title), selected: track.selected, id: "player.audio.track.\(track.id)") { engine.selectAudio(track.id) }
                    }
                    if engine.audioTracks.isEmpty { note(engine.buffering ? "Reading audio tracks…" : "This source has no selectable audio tracks.") }
                }
                group("SOUND") {
                    #if os(iOS)
                    adjustment("Volume", value: value(\.volume), range: 0...1, label: "\(Int(engine.settings.volume * 100))%", id: "player.audio.volume")
                    #endif
                    action("Equalizer", icon: "slider.vertical.3", detail: engine.mode == .compatibility && engine.equalizerEnabled ? engine.settings.eqPreset : "Off", destination: .equalizer, id: "player.audio.equalizer")
                    if engine.mode == .compatibility { delayButton(audio: true) }
                    else { compatibilityAction("Audio delay uses the VLC player.") }
                }
            case .subtitles:
                group("SUBTITLE TRACK") {
                    choice("Off", selected: !engine.subtitleTracks.contains(where: \.selected), id: "player.subtitles.off") { engine.selectSubtitle(nil) }
                    ForEach(engine.subtitleTracks) { track in
                        choice(trackLabel(track.title), selected: track.selected, id: "player.subtitles.track.\(track.id)") { engine.selectSubtitle(track.id) }
                    }
                    if engine.subtitleTracks.isEmpty { note("No embedded subtitles in this source.") }
                    if engine.subtitleTracks.contains(where: { $0.selected && $0.title.localizedCaseInsensitiveContains("forced") }) {
                        note("Forced subtitles appear only in selected scenes. Choose a full subtitle track for all dialogue.")
                    }
                }
                group("CUSTOMISE") {
                    action("Appearance", icon: "textformat.size", detail: "Size, colour & position", destination: .subtitleStyle, id: "player.subtitles.appearance")
                    if engine.mode == .compatibility {
                        delayButton(audio: false)
                        if canSearch { action("Find subtitles", icon: "magnifyingglass", destination: .subtitleSearch, id: "player.subtitles.search") }
                    } else { compatibilityAction("Subtitle delay and external files use the VLC player.") }
                }
            case .picture:
                group("ASPECT RATIO") {
                    ForEach(ApplePlaybackSettings.Picture.selectable, id: \.self) { picture in
                        choice(picture.title, selected: engine.settings.picture == picture, id: "player.picture.\(picture.rawValue)") { engine.setPicture(picture) }
                    }
                }
                note("Source fits the complete picture. Fullscreen fills the screen and may crop edges. Fixed ratios fit inside the screen in either orientation.")
            case .speed:
                group("PLAYBACK SPEED") {
                    ForEach([0.25, 0.5, 0.75, 1, 1.25, 1.5, 1.75, 2, 2.5, 3], id: \.self) { speed in
                        choice(String(format: "%g×", speed), selected: engine.settings.speed == speed, id: "player.speed.\(Int(speed * 100))") { engine.update { $0.speed = speed } }
                    }
                }
                note("Some live sources restrict speed changes.")
            case .video:
                action("Picture format", icon: "aspectratio", detail: engine.settings.picture.shortTitle, destination: .picture, id: "player.video.picture")
                if engine.mode == .compatibility {
                    #if os(iOS)
                    if engine.allowsPictureAdjustments {
                        group("PICTURE ADJUSTMENTS") {
                            adjustment("Brightness", value: value(\.brightness), range: 0...2, label: percent(engine.settings.brightness), id: "player.video.brightness")
                            adjustment("Contrast", value: value(\.contrast), range: 0...2, label: percent(engine.settings.contrast), id: "player.video.contrast")
                            adjustment("Saturation", value: value(\.saturation), range: 0...3, label: percent(engine.settings.saturation), id: "player.video.saturation")
                            adjustment("Gamma", value: value(\.gamma), range: 0.1...3, label: String(format: "%.1f", engine.settings.gamma), id: "player.video.gamma")
                        }
                    } else {
                        note("Plex uses the original picture. Your saved colour settings still apply to other sources.")
                    }
                    #endif
                    group(engine.sourceCapabilities == .plexUHD ? "STREAMING" : "LIVE VIDEO") {
                        if engine.sourceCapabilities != .plexUHD {
                            Toggle("Deinterlace", isOn: Binding(get: { engine.settings.deinterlace }, set: { enabled in engine.update { $0.deinterlace = enabled } })).accessibilityIdentifier("player.video.deinterlace")
                            note("Smooths interlaced broadcasts. Leave off for movies and progressive video.")
                        }
                        #if os(tvOS)
                        group("NETWORK BUFFER") {
                            ForEach([500, 1500, 3000, 5000], id: \.self) { duration in
                                choice(String(format: "%g seconds", Double(duration) / 1000), selected: engine.settings.bufferMs == duration,
                                    id: "player.buffer.\(duration)") { engine.applyBuffer(duration) }
                            }
                        }
                        #else
                        Menu {
                            ForEach([500, 1500, 3000, 5000], id: \.self) { duration in
                                Button(String(format: "%g seconds", Double(duration) / 1000)) { engine.applyBuffer(duration) }
                            }
                        } label: { row("Network buffer", icon: "wifi", detail: String(format: "%g s", Double(engine.settings.bufferMs) / 1000)) }
                        #endif
                        note("Changing the buffer reconnects the current stream.")
                    }
                    if engine.allowsPictureAdjustments {
                        Button("Reset picture adjustments") { engine.resetVideo() }.accessibilityIdentifier("player.video.reset")
                    }
                } else { compatibilityAction("Picture filters and network-buffer controls use the VLC player.") }
            case .equalizer:
                #if os(tvOS)
                if engine.mode == .compatibility {
                    Toggle("Equalizer", isOn: Binding(get: { engine.equalizerEnabled }, set: { enabled in engine.updateEqualizer { $0.eqEnabled = enabled } }))
                        .accessibilityIdentifier("player.equalizer.enabled")
                    group("PRESET") {
                        ForEach(engine.eqPresets, id: \.self) { preset in
                            choice(preset, selected: engine.settings.eqPreset == preset, id: "player.equalizer.preset.\(preset)") { engine.setEqualizerPreset(preset) }
                        }
                    }
                    Button("Dialogue boost") { engine.setEqualizerPreset("Dialogue") }.accessibilityIdentifier("player.equalizer.dialogue")
                    Button("Reset to Flat") { engine.setEqualizerPreset("Flat") }.accessibilityIdentifier("player.equalizer.reset")
                } else { compatibilityAction("The equalizer uses the VLC player. Switch to adjust frequency bands and apply presets.") }
                #else
                EmptyView() // The iOS editor fills the player instead of the drawer.
                #endif
            case .subtitleStyle:
                VStack(spacing: 10) {
                    Text("Your media, together.")
                        .font(.system(size: 19 * subtitleDraft.subtitleScale, weight: subtitleDraft.subtitleBold ? .bold : .medium))
                        .foregroundStyle(subtitleDraft.subtitleColor.color)
                        .padding(8).background(.black.opacity(subtitleDraft.subtitleBackground ? 0.65 : 0), in: RoundedRectangle(cornerRadius: 4))
                    Text("Text subtitle preview").font(detailFont).foregroundStyle(.secondary)
                }.frame(maxWidth: .infinity, minHeight: 88)
                    .background(.white.opacity(0.04), in: RoundedRectangle(cornerRadius: 16))
                #if os(iOS)
                adjustment("Size", value: $subtitleDraft.subtitleScale, range: 0.5...2, label: percent(subtitleDraft.subtitleScale), id: "player.subtitles.size")
                #else
                group("TEXT SIZE") {
                    LazyVGrid(columns: [GridItem(.flexible()), GridItem(.flexible())], spacing: 12) {
                        ForEach([0.75, 1.0, 1.25, 1.5], id: \.self) { scale in
                            choice(percent(scale), selected: subtitleDraft.subtitleScale == scale, id: "player.subtitles.size.\(Int(scale * 100))") { subtitleDraft.subtitleScale = scale }
                        }
                    }
                }
                #endif
                group("STYLE") {
                    #if os(tvOS)
                    LazyVGrid(columns: [GridItem(.flexible()), GridItem(.flexible())], spacing: 12) {
                        ForEach(ApplePlaybackSettings.SubtitleColor.allCases, id: \.self) { color in
                            choice(color.rawValue.capitalized, selected: subtitleDraft.subtitleColor == color, id: "player.subtitles.color.\(color.rawValue)") { subtitleDraft.subtitleColor = color }
                        }
                    }
                    #else
                    Picker("Colour", selection: $subtitleDraft.subtitleColor) {
                        ForEach(ApplePlaybackSettings.SubtitleColor.allCases, id: \.self) { Text($0.rawValue.capitalized).tag($0) }
                    }.pickerStyle(.segmented).accessibilityIdentifier("player.subtitles.color")
                    #endif
                    Toggle("Background", isOn: $subtitleDraft.subtitleBackground).accessibilityIdentifier("player.subtitles.background")
                    Toggle("Bold text", isOn: $subtitleDraft.subtitleBold).accessibilityIdentifier("player.subtitles.bold")
                    #if os(tvOS)
                    ForEach(ApplePlaybackSettings.SubtitlePosition.allCases, id: \.self) { position in
                        choice(position.rawValue.capitalized, selected: subtitleDraft.subtitlePosition == position, id: "player.subtitles.position.\(position.rawValue)") { subtitleDraft.subtitlePosition = position }
                    }
                    #else
                    Picker("Position", selection: $subtitleDraft.subtitlePosition) {
                        ForEach(ApplePlaybackSettings.SubtitlePosition.allCases, id: \.self) { Text($0.rawValue.capitalized).tag($0) }
                    }.accessibilityIdentifier("player.subtitles.position")
                    #endif
                }
                note("Applies to text subtitles; authored styling may take precedence. Image-based subtitles keep their original appearance. Colour and position changes in VLC reopen the source at your current position.")
                Button("Apply appearance") { engine.applySubtitleAppearance(subtitleDraft); changePanel(.subtitles) }
                    .accessibilityIdentifier("player.subtitles.apply")
            case .synopsis:
                note("Synopsis is unavailable for this source.")
            case .info:
                group("CURRENT STREAM") {
                    if !engine.externalVideoAvailable { note("This source authenticates on this device. AirPlay video is unavailable for this source.") }
                    ForEach(engine.streamInfo, id: \.0) { label, detail in
                        VStack(alignment: .leading, spacing: 5) {
                            AppleUIText(label).font(detailFont).foregroundStyle(.secondary)
                            AppleUIText(detail).font(labelFont)
                                #if os(iOS)
                                .textSelection(.enabled)
                                #endif
                        }.frame(maxWidth: .infinity, alignment: .leading).padding(.vertical, 5)
                    }
                }
            case .subtitleSearch, .channels: EmptyView()
            }
        }.font(labelFont).foregroundStyle(.white).buttonStyle(ApplePlayerMenuButtonStyle())
            #if os(tvOS)
            .toggleStyle(ApplePlayerMenuToggleStyle())
            #endif
            .onAppear { subtitleDraft = engine.settings }
    }
    private func trackLabel(_ title: String) -> String {
        #if os(tvOS)
        let parts = title.components(separatedBy: " - [")
        if parts.count == 2, parts[1].hasSuffix("]"),
           parts[0].trimmingCharacters(in: .whitespaces).lowercased() == String(parts[1].dropLast()).trimmingCharacters(in: .whitespaces).lowercased() {
            return parts[0]
        }
        #endif
        return title
    }
    private var speedLabel: String { String(format: "%g×", engine.settings.speed) }
    private func percent(_ value: Double) -> String { "\(Int((value * 100).rounded()))%" }
    private func value(_ key: WritableKeyPath<ApplePlaybackSettings, Double>) -> Binding<Double> {
        Binding(get: { engine.settings[keyPath: key] }, set: { amount in engine.update { $0[keyPath: key] = amount } })
    }
    private func group<Content: View>(_ title: String, @ViewBuilder content: () -> Content) -> some View {
        VStack(alignment: .leading, spacing: 14) {
            AppleUIText(title).font(sectionFont).tracking(1).foregroundStyle(.white.opacity(0.65))
            content()
        }
    }
    private func note(_ text: String) -> some View { AppleUIText(text).font(detailFont).foregroundStyle(.white.opacity(0.7)).fixedSize(horizontal: false, vertical: true) }
    private func row(_ title: String, icon: String, detail: String? = nil) -> some View {
        HStack(spacing: 12) {
            Image(systemName: icon).font(.system(size: 18)).foregroundStyle(.white.opacity(0.75)).frame(width: 22)
            VStack(alignment: .leading, spacing: 4) {
                AppleUIText(title).font(labelFont)
                if let detail { AppleUIText(detail).font(detailFont).foregroundStyle(.white.opacity(0.65)).lineLimit(2) }
            }
            Spacer(minLength: 8)
            Image(systemName: "chevron.right").font(AppleTypography.caption2.weight(.bold)).foregroundStyle(.white.opacity(0.35))
        }.frame(minHeight: 48).contentShape(Rectangle())
    }
    private func action(_ title: String, icon: String, detail: String? = nil, destination: ApplePlayerPanel, id: String) -> some View {
        Button { changePanel(destination) } label: { row(title, icon: icon, detail: detail) }.accessibilityIdentifier(id)
    }
    private func choice(_ title: String, selected: Bool, id: String, action: @escaping () -> Void) -> some View {
        Button(action: action) {
            HStack(spacing: 12) {
                AppleUIText(title).font(labelFont).frame(maxWidth: .infinity, alignment: .leading)
                if selected { Image(systemName: "checkmark.circle.fill").foregroundStyle(AppleAccessTheme.accent) }
            }
                #if os(iOS)
                .padding(.horizontal, 14).frame(minHeight: 48)
                .background(.white.opacity(selected ? 0.09 : 0.03), in: RoundedRectangle(cornerRadius: 14))
                #endif
                .contentShape(Rectangle())
        }.accessibilityIdentifier(id).accessibilityValue(selected ? "Selected" : "")
    }
    private func delayButton(audio: Bool) -> some View {
        Button { timing(audio) } label: {
            row(audio ? "Audio delay" : "Subtitle delay", icon: "plusminus", detail: "\(audio ? engine.audioDelay : engine.subtitleDelay) ms")
        }.accessibilityIdentifier(audio ? "player.audio.delay" : "player.subtitles.delay")
    }
    #if os(iOS)
    private func plexOptions(_ quality: ApplePlexQuality) -> some View {
        VStack(alignment: .leading, spacing: 20) {
            group("PLEX") {
                VStack(spacing: 6) {
                    qualityButton(nil, title: "Automatic", detail: "Starts at \(ApplePlexQuality.title(quality.plan.initialHeight))", state: quality)
                    ForEach(quality.plan.options, id: \.height) { option in
                        let rate = option.bitrateKbps > 0 ? String(format: " · %.1f Mbps", Double(option.bitrateKbps) / 1000) : ""
                        let format = option.transcoded ? "Plex conversion" : "Original file"
                        let detail = quality.policy.unavailable.contains(option.height) ? "Unavailable · Tap to retry" : format + rate
                        qualityButton(option.height, title: ApplePlexQuality.title(option.height), detail: detail, state: quality)
                    }
                }
                if let message = quality.notice {
                    note(message).accessibilityIdentifier("player.quality.notice")
                }
            }
            group("AUTOMATIC") {
                PlexQualityToggle(owner: AppleViewModels.shared.nativeFeatures().owner())
                    .font(labelFont)
                note(quality.policy.manual ? "The quality you chose stays fixed for this video. Select Automatic to allow changes." :
                        "If playback stalls, Torve can try a lower quality. Conversion requires support from your Plex server.")
            }
        }
    }

    private func qualityButton(_ height: Int32?, title: String, detail: String, state: ApplePlexQuality) -> some View {
        let selected = state.policy.manual ? height == state.policy.current : height == nil
        let current = height == state.policy.current
        let pending = state.pending != nil && state.pending == height
        let value = pending ? "Connecting…" : current ? "Playing · \(detail)" : detail
        return Button { engine.choosePlexQuality(height) } label: {
            HStack(spacing: 12) {
                VStack(alignment: .leading, spacing: 4) {
                    AppleUIText(title).font(labelFont)
                    AppleUIText(value).font(detailFont).foregroundStyle(.secondary).fixedSize(horizontal: false, vertical: true)
                }
                Spacer(minLength: 4)
                if pending { ProgressView() }
                else if selected { Image(systemName: "checkmark.circle.fill").foregroundStyle(AppleAccessTheme.accent) }
            }
            .padding(.horizontal, 14).padding(.vertical, 10).frame(minHeight: 52)
            .background(.white.opacity(selected ? 0.1 : 0.035), in: RoundedRectangle(cornerRadius: 14))
            .contentShape(Rectangle())
        }
        .disabled(state.pending != nil || engine.seeking)
        .accessibilityIdentifier("player.quality." + (height.map { String($0) } ?? "auto"))
        .accessibilityAddTraits(selected ? .isSelected : [])
    }
    #endif

    private var playerChoices: some View {
        group("PLAYER") {
            if engine.sourceCapabilities == .inspecting {
                note("Checking which players support this download…")
            }
            if engine.sourceCapabilities.allowsVLC {
                choice(engine.standardVLCName, selected: engine.mode == .compatibility && engine.vlcOutput == .standard, id: "player.mode.compatibility") { engine.changeMode(.compatibility) }
                if engine.sourceCapabilities == .plexUHD {
                    choice("VLC · Original output", selected: engine.vlcOutput == .original, id: "player.mode.original") {
                        engine.changeMode(.compatibility, output: .original)
                    }
                    note("4K compatibility can tone-map HDR. Original output uses VLC’s default colour format.")
                }
                if engine.switchedLiveToVLC { note("The Apple player couldn’t play this channel. Torve switched to VLC.") }
            }
            if engine.sourceCapabilities.allowsNative {
                choice("Apple player", selected: engine.mode == .native, id: "player.mode.native") { engine.changeMode(.native) }
            }
            if engine.sourceCapabilities.allowsSoftwareDecoding {
                choice("VLC · Software decoding", selected: engine.softwareDecoding, id: "player.mode.software") {
                    engine.changeMode(.compatibility, output: .software)
                }
                if !engine.sourceCapabilities.allowsNative { note("Apple’s player can’t play this download. Use VLC.") }
                note("Try software decoding if the picture breaks up. It may use more battery.")
                #if os(iOS)
                if let url = engine.localVideoURL {
                    OpenOfflineVideo(url: url) { if engine.playing { engine.toggle() } }
                }
                #endif
            }
            action("Stream information", icon: "info.circle", destination: .info, id: "player.settings.info")
        }
    }
    private func compatibilityAction(_ text: String) -> some View {
        VStack(alignment: .leading, spacing: 12) {
            if !engine.sourceCapabilities.allowsVLC {
                note("This download uses the Apple player.")
            } else {
                note(text)
                Button("Use VLC player") { engine.changeMode(.compatibility) }.foregroundStyle(AppleAccessTheme.accent)
            }
        }
    }
    #if os(iOS)
    private func adjustment(_ title: String, value: Binding<Double>, range: ClosedRange<Double>, label: String, id: String) -> some View {
        VStack(spacing: 4) {
            HStack { AppleUIText(title); Spacer(); AppleUIText(label).font(AppleTypography.caption.monospacedDigit()).foregroundStyle(.white.opacity(0.6)) }
            Slider(value: value, in: range).accessibilityLabel(title).accessibilityValue(label).accessibilityIdentifier(id)
        }
    }
    #endif
}

#if os(tvOS)
private struct ApplePlayerMenuToggleStyle: ToggleStyle {
    func makeBody(configuration: Configuration) -> some View {
        Button { configuration.isOn.toggle() } label: {
            HStack(spacing: 16) {
                configuration.label.font(.system(size: 22))
                Spacer()
                Image(systemName: configuration.isOn ? "checkmark.circle.fill" : "circle")
                    .foregroundStyle(configuration.isOn ? AppleAccessTheme.accent : .white.opacity(0.5))
            }
        }.buttonStyle(ApplePlayerMenuButtonStyle()).accessibilityValue(configuration.isOn ? "On" : "Off")
    }
}
#endif

/// tvOS focus stays inside each row, without the system's oversized white highlight.
struct ApplePlayerMenuButtonStyle: ButtonStyle {
    var compact = false
    var expanded = true
    @Environment(\.isFocused) private var focused
    @Environment(\.isEnabled) private var enabled
    func makeBody(configuration: Configuration) -> some View {
        #if os(tvOS)
        configuration.label.font(compact ? TVLayout.compactFont : TVLayout.controlFont)
            .foregroundStyle(.white.opacity(enabled ? 1 : 0.4))
            .padding(.horizontal, compact ? 14 : 18).padding(.vertical, compact ? 10 : 14)
            .frame(maxWidth: expanded ? .infinity : nil, minHeight: compact ? TVLayout.compactHeight : TVLayout.controlHeight, alignment: .leading)
            .modifier(AppleGlassSurface(radius: 18, prominent: focused, active: focused, interactive: false))
            .opacity(configuration.isPressed ? 0.78 : 1)
            .focusEffectDisabled()
        #else
        configuration.label
        #endif
    }
}
