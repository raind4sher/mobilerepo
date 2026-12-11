import SwiftUI

struct MishAutoMixSettingsView: View {
    @AppStorage(MishAutoMixKeys.enabled) private var enabled = false
    @AppStorage(MishAutoMixKeys.style) private var styleRaw = MishTransitionStyle.auto.rawValue

    var body: some View {
        Form {
            Section {
                Toggle("AutoMix", isOn: $enabled)
            } footer: {
                Text("Mish analyzes your songs (tempo, loudness, brightness) and picks a transition between them. Songs with similar tempo and energy get a crossfade; clashing ones get a filter sweep or an echo freeze so the change sounds intentional.")
            }

            Section {
                Picker("Transition", selection: $styleRaw) {
                    ForEach(MishTransitionStyle.allCases) { style in
                        Text(style.title).tag(style.rawValue)
                    }
                }
                .pickerStyle(.inline)
                .disabled(!enabled)
            } header: {
                Text("Style")
            } footer: {
                Text("Auto chooses per song pair. The other options force one transition every time. AutoMix is skipped when Repeat One is on, and the first plays of a song need a few seconds for analysis.")
            }
        }
        .navigationTitle("AutoMix")
        .navigationBarTitleDisplayMode(.inline)
    }
}
