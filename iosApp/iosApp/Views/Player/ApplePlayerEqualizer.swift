import SwiftUI

/// Shares the playing engine with the transport controls below the editor.
struct ApplePlayerEqualizer: View {
    @ObservedObject var engine: ApplePlaybackEngine
    let back: () -> Void
    let close: () -> Void
    private let accent = AppleAccessTheme.accent
    private var settings: ApplePlaybackSettings { engine.settings }
    private var canEdit: Bool { engine.mode == .compatibility }

    var body: some View {
        GeometryReader { geometry in
            let wide = geometry.size.width >= 540
            let compact = geometry.size.height < 420
            VStack(spacing: compact ? 2 : 12) {
                header
                if canEdit {
                    let layout = wide ? AnyLayout(HStackLayout(spacing: 28)) : AnyLayout(VStackLayout(spacing: 4))
                    layout {
                        presets
                        preamp
                    }.padding(.horizontal, 12)
                    bands.padding(.horizontal, wide ? 16 : 6)
                    footer.padding(.horizontal, 12)
                } else {
                    nativeMessage
                }
            }
            .padding(.vertical, compact ? 0 : 6)
            .padding(.horizontal, wide ? 12 : 4)
            .frame(width: geometry.size.width, height: geometry.size.height)
            .background(Color(red: 0.105, green: 0.116, blue: 0.13), in: RoundedRectangle(cornerRadius: 22))
            .font(.subheadline.weight(.medium))
            .tint(accent)
            .lineLimit(1).minimumScaleFactor(0.75)
            .accessibilityElement(children: .contain)
            .accessibilityIdentifier("player.equalizer.editor")
        }
    }

    private var header: some View {
        HStack(spacing: 6) {
            Button(action: back) {
                Image(systemName: "chevron.left").frame(width: 44, height: 44).contentShape(Rectangle())
            }.accessibilityLabel("Back to previous playback settings").accessibilityIdentifier("player.panel.back")
            if canEdit {
                Toggle("Equalizer", isOn: Binding(get: { engine.equalizerEnabled }, set: { enabled in
                    engine.updateEqualizer { $0.eqEnabled = enabled }
                })).font(.headline).fixedSize(horizontal: true, vertical: false)
                    .accessibilityIdentifier("player.equalizer.enabled")
                Spacer(minLength: 0)
                if settings.eqPreset == "Custom" && settings.savedEqualizer != settings.equalizerCurve {
                    Button("Save") {
                        engine.updateEqualizer {
                            $0.savedEqualizer = $0.equalizerCurve
                            $0.eqPreset = "Saved preset"
                        }
                    }.foregroundStyle(accent).frame(minWidth: 44, minHeight: 44)
                        .accessibilityIdentifier("player.equalizer.save")
                }
                Button("Reset") {
                    engine.updateEqualizer {
                        $0.eqPreset = "Flat"
                        $0.eqBands = Array(repeating: 0, count: 10)
                        $0.eqPreamp = 0
                    }
                }
                    .foregroundStyle(accent).frame(minWidth: 44, minHeight: 44)
                    .accessibilityIdentifier("player.equalizer.reset")
            } else {
                Text("Equalizer").font(.headline)
                Spacer()
            }
            Button(action: close) {
                Image(systemName: "xmark").font(.headline).frame(width: 44, height: 44).contentShape(Rectangle())
            }.accessibilityLabel("Done").accessibilityIdentifier("player.panel.done")
        }
    }

    private var presets: some View {
        Menu {
            if let saved = settings.savedEqualizer {
                Button("Saved preset") {
                    engine.updateEqualizer {
                        $0.eqEnabled = true; $0.eqPreset = "Saved preset"
                        $0.eqBands = saved.bands; $0.eqPreamp = saved.preamp
                    }
                }
            }
            ForEach(engine.eqPresets, id: \.self) { name in
                Button { engine.setEqualizerPreset(name) } label: {
                    if name == settings.eqPreset { AppleUILabel(name, systemImage: "checkmark") }
                    else { AppleUIText(name) }
                }
            }
        } label: {
            HStack(spacing: 8) {
                Image(systemName: "waveform")
                AppleUIText(settings.eqPreset).font(.headline)
                Image(systemName: "chevron.down").font(.caption.bold())
            }.frame(minWidth: 120, minHeight: 44).contentShape(Rectangle()).foregroundStyle(accent)
        }.accessibilityLabel("Preset").accessibilityValue(Text(LocalizedStringKey(settings.eqPreset)))
            .accessibilityIdentifier("player.equalizer.presets")
    }

    private var preamp: some View {
        HStack(spacing: 10) {
            Text("Preamp")
            Slider(value: Binding(get: { settings.eqPreamp }, set: { gain in
                engine.updateEqualizer(preview: true) {
                    $0.eqPreamp = abs(gain) < 0.5 ? 0 : gain
                    $0.eqEnabled = true; $0.eqPreset = "Custom"
                }
            }), in: -20...20, onEditingChanged: { editing in
                if !editing { engine.settings.save() }
            }).accessibilityLabel("Preamp").accessibilityValue(decibels(settings.eqPreamp))
                .accessibilityIdentifier("player.equalizer.preamp")
            Text(decibels(settings.eqPreamp)).monospacedDigit().foregroundStyle(.secondary)
                .frame(width: 74, alignment: .trailing)
        }.frame(minHeight: 44)
    }

    private var bands: some View {
        let frequencies = engine.eqFrequencies
        return HStack(spacing: 0) {
            VStack(spacing: 0) {
                Text("+20")
                Spacer()
                Text("0 dB")
                Spacer()
                Text("−20")
            }.font(.caption2.monospacedDigit()).foregroundStyle(.secondary)
                .padding(.vertical, 28).frame(width: 34).accessibilityHidden(true)
            ForEach(frequencies.indices, id: \.self) { index in
                AppleEqualizerBand(engine: engine, index: index, frequency: frequencies[index])
            }
        }.environment(\.layoutDirection, .leftToRight)
    }

    private var footer: some View {
        HStack(spacing: 12) {
            Button { engine.setEqualizerPreset("Dialogue") } label: {
                Label("Dialogue boost", systemImage: "quote.bubble").frame(minHeight: 44)
            }.foregroundStyle(accent).accessibilityIdentifier("player.equalizer.dialogue")
            Spacer(minLength: 0)
            HStack(spacing: 8) {
                Text("Snap bands").onTapGesture {
                    engine.updateEqualizer { $0.eqSnapBands = $0.eqSnapBands != true }
                }.accessibilityHidden(true)
                Toggle("Snap bands", isOn: Binding(get: { settings.eqSnapBands == true }, set: { snap in
                    engine.updateEqualizer { $0.eqSnapBands = snap }
                })).labelsHidden().accessibilityIdentifier("player.equalizer.snap")
            }
        }
    }

    private var nativeMessage: some View {
        VStack(spacing: 18) {
            AppleUIText(engine.sourceCapabilities.allowsVLC
                ? "The equalizer uses the VLC player. Switch to adjust frequency bands and apply presets."
                : "The equalizer is unavailable for this source.")
                .lineLimit(nil).multilineTextAlignment(.center)
            if engine.sourceCapabilities.allowsVLC {
                Button("Use VLC player") { engine.changeMode(.compatibility) }
                    .buttonStyle(.borderedProminent).foregroundStyle(.black)
            }
        }.padding(.horizontal, 24).frame(maxWidth: 420, maxHeight: .infinity)
    }
}

private func decibels(_ gain: Double) -> String {
    String(format: "%.1f dB", abs(gain) < 0.05 ? 0 : gain)
}

private struct AppleEqualizerBand: View {
    @ObservedObject var engine: ApplePlaybackEngine
    let index: Int
    let frequency: Double
    @State private var initial: [Double]?
    @GestureState private var dragging = false
    private var gain: Double { engine.settings.eqBands[index] }
    private var label: String { frequency >= 1000 ? "\(Int(frequency / 1000))K" : "\(Int(frequency))" }

    var body: some View {
        VStack(spacing: 0) {
            Text(String(format: "%.1f", abs(gain) < 0.05 ? 0 : gain))
                .font(.caption.weight(.semibold).monospacedDigit())
                .foregroundStyle(dragging ? AppleAccessTheme.accent : .white)
                .frame(height: 22)
            GeometryReader { geometry in
                let length = max(1, geometry.size.height - 24)
                let level = length * CGFloat((gain + 20) / 40)
                ZStack(alignment: .bottom) {
                    Capsule().fill(.white.opacity(0.15)).frame(width: 5, height: length)
                    Capsule().fill(AppleAccessTheme.accent).frame(width: 5, height: level)
                    Circle().fill(.white).frame(width: 20, height: 20)
                        .shadow(color: .black.opacity(0.25), radius: 2, y: 1)
                        .scaleEffect(dragging ? 1.18 : 1)
                        .offset(y: 10 - level)
                }
                .frame(maxWidth: .infinity, maxHeight: .infinity)
                .contentShape(Rectangle())
                .gesture(DragGesture(minimumDistance: 0, coordinateSpace: .local)
                    .updating($dragging) { _, value, _ in value = true }
                    .onChanged { event in
                        let start = initial ?? engine.settings.eqBands
                        if initial == nil { initial = start }
                        let thumb = 12 + length * CGFloat((20 - start[index]) / 40)
                        let y = abs(event.startLocation.y - thumb) < 16 ? thumb + event.translation.height : event.location.y
                        adjust(from: start, to: 20 - 40 * Double((y - 12) / length), preview: true)
                    }
                    .onEnded { _ in finishDrag() })
            }
            Text(label).font(.caption.monospacedDigit()).foregroundStyle(.white.opacity(0.85)).frame(height: 22)
        }
        .frame(maxWidth: .infinity)
        .onChange(of: dragging) { _, active in
            if !active { finishDrag() }
        }
        .accessibilityElement(children: .ignore)
        .accessibilityLabel("\(Int(frequency)) Hz")
        .accessibilityValue(decibels(gain))
        .accessibilityIdentifier("player.equalizer.band.\(index)")
        .accessibilityAdjustableAction { direction in
            adjust(from: engine.settings.eqBands, to: gain + (direction == .increment ? 1 : -1), preview: false)
        }
    }

    private func finishDrag() {
        guard initial != nil else { return }
        initial = nil
        engine.settings.save()
    }

    private func adjust(from start: [Double], to target: Double, preview: Bool) {
        engine.updateEqualizer(preview: preview) {
            $0.eqBands = AppleEqualizerCurve.adjusting(start, band: index, gain: target, snap: $0.eqSnapBands == true)
            $0.eqEnabled = true; $0.eqPreset = "Custom"
        }
    }
}
