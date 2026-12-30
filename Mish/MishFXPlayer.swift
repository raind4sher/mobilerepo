import AVFoundation

/// Shared values for the 9-band EQ and the pitch / speed controls.
enum MishAudioFX {
    /// Nine graphic EQ bands, from low to high.
    static let frequencies: [Float] = [60, 125, 250, 500, 1000, 2000, 4000, 8000, 16000]
    static let labels: [String] = ["60", "125", "250", "500", "1k", "2k", "4k", "8k", "16k"]
    static let bandCount = frequencies.count
    static let maxGain: Float = 12
    static let minSpeed: Double = 0.5
    static let maxSpeed: Double = 2.0
    static let minPitch: Double = -12
    static let maxPitch: Double = 12
    static let flat: [Float] = Array(repeating: 0, count: bandCount)

    struct Preset: Identifiable {
        let id: String
        let name: String
        let gains: [Float]
    }

    static let presets: [Preset] = [
        Preset(id: "flat", name: "Flat", gains: flat),
        Preset(id: "bass", name: "Bass", gains: [7, 6, 4, 2, 0, 0, 0, 0, 0]),
        Preset(id: "warm", name: "Warm", gains: [4, 3, 2, 1, 0, -1, -1, 0, 1]),
        Preset(id: "vocal", name: "Vocal", gains: [-1, 0, 1, 3, 4, 3, 1, 0, -1]),
        Preset(id: "rock", name: "Rock", gains: [4, 3, 1, -1, -2, 1, 3, 4, 4]),
        Preset(id: "air", name: "Air", gains: [-1, -1, 0, 0, 1, 2, 3, 5, 6]),
        Preset(id: "lofi", name: "Lo-fi", gains: [5, 4, 2, 0, -2, -4, -6, -8, -10])
    ]
}

protocol MishFXPlayerDelegate: AnyObject {
    func fxPlayerDidFinishPlaying(_ player: MishFXPlayer, successfully flag: Bool)
}

/// Drop-in replacement for AVAudioPlayer that runs the song through
/// AVAudioUnitTimePitch (speed + pitch) and AVAudioUnitEQ (9 bands).
/// Both units can change while the song plays; there is no restart.
final class MishFXPlayer {
    weak var delegate: MishFXPlayerDelegate?

    private let file: AVAudioFile
    let duration: TimeInterval
    private let format: AVAudioFormat
    private let sampleRate: Double

    private let engine = AVAudioEngine()
    private let node = AVAudioPlayerNode()
    private let timePitch = AVAudioUnitTimePitch()
    private let eq: AVAudioUnitEQ

    private(set) var isPlaying = false
    private var segmentStartFrame: AVAudioFramePosition = 0
    private var storedTime: TimeInterval = 0
    private var scheduleToken = 0
    private var fadeTimer: Timer?
    private var masterVolume: Float = 1

    init(contentsOf url: URL) throws {
        file = try AVAudioFile(forReading: url)
        format = file.processingFormat
        sampleRate = format.sampleRate
        duration = sampleRate > 0 ? Double(file.length) / sampleRate : 0
        eq = AVAudioUnitEQ(numberOfBands: MishAudioFX.bandCount)

        for (index, band) in eq.bands.enumerated() {
            band.filterType = .parametric
            band.frequency = index < MishAudioFX.frequencies.count
                ? MishAudioFX.frequencies[index]
                : 1000
            band.bandwidth = 1.0
            band.gain = 0
            band.bypass = true
        }

        engine.attach(node)
        engine.attach(timePitch)
        engine.attach(eq)
        engine.connect(node, to: timePitch, format: format)
        engine.connect(timePitch, to: eq, format: format)
        engine.connect(eq, to: engine.mainMixerNode, format: format)
        engine.mainMixerNode.outputVolume = masterVolume
        engine.prepare()
    }

    deinit {
        fadeTimer?.invalidate()
        engine.stop()
    }

    // MARK: - Volume

    var volume: Float {
        get { masterVolume }
        set {
            masterVolume = max(0, min(1, newValue))
            engine.mainMixerNode.outputVolume = masterVolume
        }
    }

    /// Fades the volume over `fadeDuration` real seconds (used by AutoMix).
    func setVolume(_ value: Float, fadeDuration: TimeInterval) {
        fadeTimer?.invalidate()
        fadeTimer = nil
        let target = max(0, min(1, value))
        guard fadeDuration > 0 else {
            volume = target
            return
        }
        let start = masterVolume
        let startDate = Date()
        let timer = Timer(timeInterval: 1.0 / 30.0, repeats: true) { [weak self] timer in
            guard let self else {
                timer.invalidate()
                return
            }
            let progress = min(1, Date().timeIntervalSince(startDate) / fadeDuration)
            self.volume = start + (target - start) * Float(progress)
            if progress >= 1 {
                self.volume = target
                timer.invalidate()
                if self.fadeTimer === timer { self.fadeTimer = nil }
            }
        }
        RunLoop.main.add(timer, forMode: .common)
        fadeTimer = timer
    }

    // MARK: - Effects

    /// Playback speed. 1 is normal. Does not change the pitch.
    func setRate(_ rate: Float) {
        timePitch.rate = max(1.0 / 32.0, min(32.0, rate))
    }

    /// Pitch shift in semitones (-12 ... +12). Does not change the speed.
    func setPitch(semitones: Float) {
        timePitch.pitch = max(-2400, min(2400, semitones * 100))
    }

    /// Nine band gains in dB (-12 ... +12). Flat bands are bypassed.
    func setEQ(gains: [Float], enabled: Bool) {
        var anyActive = false
        for (index, band) in eq.bands.enumerated() {
            let raw = index < gains.count ? gains[index] : 0
            let gain = max(-MishAudioFX.maxGain, min(MishAudioFX.maxGain, raw))
            let active = enabled && abs(gain) >= 0.05
            band.gain = gain
            band.bypass = !active
            if active { anyActive = true }
        }
        eq.bypass = !anyActive
    }

    // MARK: - Transport

    func prepareToPlay() {
        engine.prepare()
    }

    @discardableResult
    func play() -> Bool {
        if isPlaying { return true }
        if !engine.isRunning {
            do {
                try engine.start()
            } catch {
                print("Mish FX engine failed to start:", error)
                return false
            }
        }
        startSegment(from: storedTime)
        node.play()
        isPlaying = true
        return true
    }

    func pause() {
        if isPlaying {
            storedTime = currentTime
        }
        scheduleToken += 1
        node.stop()
        isPlaying = false
        if engine.isRunning { engine.stop() }
    }

    func stop() {
        scheduleToken += 1
        node.stop()
        storedTime = 0
        isPlaying = false
        if engine.isRunning { engine.stop() }
        fadeTimer?.invalidate()
        fadeTimer = nil
        volume = 1
    }

    /// Where the song is, in file seconds (not real seconds).
    var currentTime: TimeInterval {
        get {
            guard isPlaying,
                  let nodeTime = node.lastRenderTime,
                  let playerTime = node.playerTime(forNodeTime: nodeTime),
                  sampleRate > 0 else {
                return storedTime
            }
            let position = Double(segmentStartFrame) / sampleRate
                + Double(playerTime.sampleTime) / sampleRate
            return min(max(position, 0), duration)
        }
        set { seek(to: newValue) }
    }

    func seek(to time: TimeInterval) {
        let wasPlaying = isPlaying
        let clamped = min(max(time, 0), duration)
        scheduleToken += 1
        node.stop()
        storedTime = clamped
        if wasPlaying {
            startSegment(from: clamped)
            node.play()
        }
    }

    private func startSegment(from time: TimeInterval) {
        scheduleToken += 1
        let token = scheduleToken
        node.stop()

        let total = file.length
        guard total > 0 else { return }

        let wanted = AVAudioFramePosition(time * sampleRate)
        let startFrame = max(0, min(wanted, total - 1))
        let remaining = total - startFrame
        let frameCount = AVAudioFrameCount(min(remaining, AVAudioFramePosition(UInt32.max)))
        segmentStartFrame = startFrame
        storedTime = Double(startFrame) / sampleRate

        node.scheduleSegment(
            file,
            startingFrame: startFrame,
            frameCount: frameCount,
            at: nil,
            completionCallbackType: .dataPlayedBack
        ) { [weak self] _ in
            DispatchQueue.main.async {
                guard let self, self.scheduleToken == token else { return }
                self.storedTime = self.duration
                self.isPlaying = false
                self.delegate?.fxPlayerDidFinishPlaying(self, successfully: true)
            }
        }
    }
}
