import SwiftUI

/// Sheet with the 9-band EQ, pitch shifter and speed control.
struct MishAudioFXView: View {
    @EnvironmentObject private var player: PlayerModel
    @Environment(\.dismiss) private var dismiss

    private let trackColor = Color.white.opacity(0.12)
    private let panelColor = Color.white.opacity(0.07)

    var body: some View {
        NavigationStack {
            ScrollView(showsIndicators: false) {
                VStack(alignment: .leading, spacing: 16) {
                    pitchCard
                    speedCard
                    eqCard
                }
                .padding(.horizontal, 16)
                .padding(.top, 8)
                .padding(.bottom, 28)
            }
            .background(Color(hex: 0x101014).ignoresSafeArea())
            .navigationTitle("Audio FX")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .confirmationAction) {
                    Button("Done") { dismiss() }
                        .foregroundStyle(Color.mishGreen)
                }
                ToolbarItem(placement: .topBarLeading) {
                    Button("Reset") { player.resetAudioFX() }
                        .foregroundStyle(Color.mishGreen)
                }
            }
        }
        .preferredColorScheme(.dark)
    }

    // MARK: - Pitch

    private var pitchCard: some View {
        card {
            header(
                title: "PITCH",
                value: String(format: "%+.1f st", player.pitchSemitones)
            )

            HStack(spacing: 10) {
                stepButton("−") { player.setPitch(player.pitchSemitones - 1) }
                Slider(
                    value: Binding(
                        get: { player.pitchSemitones },
                        set: { player.setPitch($0) }
                    ),
                    in: MishAudioFX.minPitch...MishAudioFX.maxPitch,
                    step: 0.5
                )
                .tint(Color.mishGreen)
                stepButton("+") { player.setPitch(player.pitchSemitones + 1) }
            }

            HStack(spacing: 6) {
                Text("SEMITONES")
                    .font(.system(size: 9, weight: .semibold))
                    .tracking(0.8)
                    .foregroundStyle(Color.white.opacity(0.45))
                Spacer()
                ForEach([-12.0, -6.0, -3.0, 0.0, 3.0, 6.0, 12.0], id: \.self) { value in
                    chip(
                        label: value == 0 ? "0" : String(format: "%+.0f", value),
                        active: abs(player.pitchSemitones - value) < 0.01
                    ) {
                        player.setPitch(value)
                    }
                }
            }
        }
    }

    // MARK: - Speed

    private var speedCard: some View {
        card {
            header(
                title: "SPEED",
                value: String(format: "%.2f×", player.playbackSpeed)
            )

            HStack(spacing: 10) {
                stepButton("−") { player.setSpeed(player.playbackSpeed - 0.05) }
                Slider(
                    value: Binding(
                        get: { player.playbackSpeed },
                        set: { player.setSpeed($0) }
                    ),
                    in: MishAudioFX.minSpeed...MishAudioFX.maxSpeed,
                    step: 0.05
                )
                .tint(Color.mishGreen)
                stepButton("+") { player.setSpeed(player.playbackSpeed + 0.05) }
            }

            HStack(spacing: 6) {
                ForEach([0.5, 0.75, 1.0, 1.25, 1.5, 2.0], id: \.self) { value in
                    chip(
                        label: value == 1 ? "1×" : String(format: "%g×", value),
                        active: abs(player.playbackSpeed - value) < 0.001
                    ) {
                        player.setSpeed(value)
                    }
                }
            }

            Text("Speed keeps the pitch the same. Pitch keeps the speed the same.")
                .font(.system(size: 10))
                .foregroundStyle(Color.white.opacity(0.45))
        }
    }

    // MARK: - EQ

    private var eqCard: some View {
        card {
            HStack(alignment: .center) {
                Text("EQUALIZER")
                    .font(.system(size: 10, weight: .heavy))
                    .tracking(1.4)
                    .foregroundStyle(Color.white.opacity(0.62))
                Spacer()
                Toggle("", isOn: Binding(
                    get: { player.eqEnabled },
                    set: { player.setEQEnabled($0) }
                ))
                .labelsHidden()
                .tint(Color.mishGreen)
                .scaleEffect(0.8)
            }

            ScrollView(.horizontal, showsIndicators: false) {
                HStack(spacing: 6) {
                    ForEach(MishAudioFX.presets) { preset in
                        let active = isActivePreset(preset)
                        chip(label: preset.name, active: active) {
                            player.setEQBands(preset.gains)
                        }
                    }
                }
                .padding(.vertical, 2)
            }

            HStack(alignment: .bottom, spacing: 2) {
                ForEach(0..<MishAudioFX.bandCount, id: \.self) { index in
                    VStack(spacing: 5) {
                        Text(bandGainLabel(index))
                            .font(.system(size: 8, weight: .medium))
                            .monospacedDigit()
                            .foregroundStyle(
                                player.eqBands.indices.contains(index)
                                    && abs(player.eqBands[index]) >= 0.05
                                    ? Color.mishGreen
                                    : Color.white.opacity(0.35)
                            )
                            .frame(height: 10)

                        VerticalSlider(
                            value: Binding(
                                get: {
                                    player.eqBands.indices.contains(index)
                                        ? player.eqBands[index]
                                        : 0
                                },
                                set: { player.setEQBand(index, gain: $0) }
                            ),
                            range: -MishAudioFX.maxGain...MishAudioFX.maxGain,
                            trackColor: trackColor
                        )
                        .frame(height: 140)
                        .opacity(player.eqEnabled ? 1 : 0.35)

                        Text(MishAudioFX.labels[index])
                            .font(.system(size: 9, weight: .semibold))
                            .foregroundStyle(Color.white.opacity(0.6))
                    }
                    .frame(maxWidth: .infinity)
                }
            }
            .padding(.top, 4)
        }
    }

    private func bandGainLabel(_ index: Int) -> String {
        guard player.eqBands.indices.contains(index) else { return "0" }
        let gain = player.eqBands[index]
        if abs(gain) < 0.05 { return "0" }
        return String(format: "%+.0f", gain)
    }

    private func isActivePreset(_ preset: MishAudioFX.Preset) -> Bool {
        guard player.eqBands.count == preset.gains.count else { return false }
        for (a, b) in zip(player.eqBands, preset.gains) where abs(a - b) > 0.05 {
            return false
        }
        return true
    }

    // MARK: - Shared pieces

    private func card<Content: View>(@ViewBuilder content: () -> Content) -> some View {
        VStack(alignment: .leading, spacing: 12) { content() }
            .padding(14)
            .frame(maxWidth: .infinity, alignment: .leading)
            .background(
                RoundedRectangle(cornerRadius: 18, style: .continuous)
                    .fill(panelColor)
                    .background(.ultraThinMaterial, in: RoundedRectangle(cornerRadius: 18, style: .continuous))
            )
            .overlay(
                RoundedRectangle(cornerRadius: 18, style: .continuous)
                    .strokeBorder(Color.white.opacity(0.10), lineWidth: 1)
            )
    }

    private func header(title: String, value: String) -> some View {
        HStack(alignment: .firstTextBaseline) {
            Text(title)
                .font(.system(size: 10, weight: .heavy))
                .tracking(1.4)
                .foregroundStyle(Color.white.opacity(0.62))
            Spacer()
            Text(value)
                .font(.system(size: 13, weight: .semibold))
                .monospacedDigit()
                .foregroundStyle(Color.mishGreen)
        }
    }

    private func stepButton(_ title: String, action: @escaping () -> Void) -> some View {
        Button(action: action) {
            Text(title)
                .font(.system(size: 17, weight: .semibold))
                .foregroundStyle(.white)
                .frame(width: 32, height: 32)
                .background(Circle().fill(Color.white.opacity(0.10)))
        }
        .buttonStyle(.plain)
    }

    private func chip(label: String, active: Bool, action: @escaping () -> Void) -> some View {
        Button(action: action) {
            Text(label)
                .font(.system(size: 11, weight: .semibold))
                .foregroundStyle(active ? Color.black : Color.white.opacity(0.82))
                .padding(.horizontal, 10)
                .padding(.vertical, 6)
                .background(
                    Capsule().fill(active ? Color.mishGreen : Color.white.opacity(0.10))
                )
        }
        .buttonStyle(.plain)
    }
}

/// Vertical version of the EQ slider. 0 dB sits in the middle.
private struct VerticalSlider: View {
    @Binding var value: Float
    let range: ClosedRange<Float>
    let trackColor: Color

    var body: some View {
        GeometryReader { geo in
            let height = max(geo.size.height, 1)
            let width = max(geo.size.width, 1)
            let span = range.upperBound - range.lowerBound
            let fraction = CGFloat((value - range.lowerBound) / span)
            let knobY = height * (1 - min(max(fraction, 0), 1))
            let centerY = height * (1 - CGFloat((0 - range.lowerBound) / span))
            let fillTop = min(knobY, centerY)
            let fillHeight = abs(centerY - knobY)

            ZStack(alignment: .topLeading) {
                Capsule()
                    .fill(trackColor)
                    .frame(width: 4, height: height)
                    .position(x: width / 2, y: height / 2)

                Capsule()
                    .fill(Color.mishGreen)
                    .frame(width: 4, height: max(fillHeight, 1))
                    .position(x: width / 2, y: fillTop + fillHeight / 2)

                Circle()
                    .fill(Color.white)
                    .frame(width: 14, height: 14)
                    .shadow(color: .black.opacity(0.35), radius: 2, y: 1)
                    .position(x: width / 2, y: knobY)
            }
            .frame(width: width, height: height)
            .contentShape(Rectangle())
            .gesture(
                DragGesture(minimumDistance: 0)
                    .onChanged { gesture in
                        let f = 1 - min(max(gesture.location.y / height, 0), 1)
                        let raw = range.lowerBound + Float(f) * span
                        value = (raw * 2).rounded() / 2
                    }
            )
        }
    }
}
