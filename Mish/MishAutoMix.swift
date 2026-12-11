import AVFoundation
import Foundation
import QuartzCore

// MARK: - Settings keys

enum MishAutoMixKeys {
    static let enabled = "mish.automix.enabled"
    static let style = "mish.automix.style"
}

// MARK: - Styles

enum MishTransitionStyle: String, CaseIterable, Identifiable {
    case auto
    case blend
    case highPassCut
    case echoFreeze
    case tapeStop

    var id: String { rawValue }

    var title: String {
        switch self {
        case .auto: return "Auto (smart pick)"
        case .blend: return "Always crossfade"
        case .highPassCut: return "Filter sweep + cut"
        case .echoFreeze: return "Echo freeze"
        case .tapeStop: return "Tape stop"
        }
    }
}

struct MishTransitionPlan {
    var style: MishTransitionStyle
    /// How many seconds before the end of the outgoing song the transition starts.
    var lead: TimeInterval
    var reason: String
}

// MARK: - Track profile

/// What the router needs to know about a song. Computed once per song, then cached.
struct MishTrackProfile {
    var bpm: Double
    /// Loudness (RMS, dBFS) of the first / last 15 seconds.
    var introEnergy: Float
    var outroEnergy: Float
    /// 0...~1.4. Higher = brighter / more distorted (a cheap stand-in for spectral centroid).
    var introBrightness: Float
    var outroBrightness: Float
    var duration: TimeInterval
}

enum MishTrackAnalyzer {
    private static let hop = 512
    private static let edgeSeconds = 15.0

    /// Blocking. Call from a background queue.
    static func analyze(url: URL) -> MishTrackProfile? {
        guard let file = try? AVAudioFile(forReading: url) else { return nil }

        let format = file.processingFormat
        let sampleRate = format.sampleRate
        let channels = Int(format.channelCount)
        guard sampleRate > 0, channels > 0, file.length > 0 else { return nil }

        let chunk: AVAudioFrameCount = 16_384
        guard let buffer = AVAudioPCMBuffer(pcmFormat: format, frameCapacity: chunk) else { return nil }

        var rms: [Float] = []
        var low: [Float] = []
        var diff: [Float] = []

        var accSq: Float = 0
        var accLow: Float = 0
        var accDiff: Float = 0
        var accCount = 0
        var lowpassed: Float = 0
        var previous: Float = 0
        let alpha = Float(1 - exp(-2 * Double.pi * 150 / sampleRate))

        while file.framePosition < file.length {
            do {
                try file.read(into: buffer, frameCount: chunk)
            } catch {
                break
            }

            let n = Int(buffer.frameLength)
            if n == 0 { break }
            guard let data = buffer.floatChannelData else { return nil }

            for i in 0..<n {
                var x: Float = 0
                for c in 0..<channels { x += data[c][i] }
                x /= Float(channels)

                lowpassed += alpha * (x - lowpassed)
                let d = x - previous
                previous = x

                accSq += x * x
                accLow += lowpassed * lowpassed
                accDiff += d * d
                accCount += 1

                if accCount == hop {
                    let h = Float(hop)
                    rms.append((accSq / h).squareRoot())
                    low.append((accLow / h).squareRoot())
                    diff.append((accDiff / h).squareRoot())
                    accSq = 0; accLow = 0; accDiff = 0; accCount = 0
                }
            }
        }

        let hopsPerSecond = sampleRate / Double(hop)
        guard rms.count > Int(hopsPerSecond * 10) else { return nil }

        let edge = max(1, Int(hopsPerSecond * edgeSeconds))
        let introRange = 0..<min(edge, rms.count)
        let outroRange = max(0, rms.count - edge)..<rms.count

        func energy(_ range: Range<Int>) -> Float {
            let sum = range.reduce(Float(0)) { $0 + rms[$1] * rms[$1] }
            let mean = sum / Float(max(range.count, 1))
            return 20 * log10(mean.squareRoot() + 1e-6)
        }

        func brightness(_ range: Range<Int>) -> Float {
            let d = range.reduce(Float(0)) { $0 + diff[$1] * diff[$1] }
            let r = range.reduce(Float(0)) { $0 + rms[$1] * rms[$1] }
            return (d / (r + 1e-9)).squareRoot()
        }

        return MishTrackProfile(
            bpm: estimateBPM(low: low, hopsPerSecond: hopsPerSecond),
            introEnergy: energy(introRange),
            outroEnergy: energy(outroRange),
            introBrightness: brightness(introRange),
            outroBrightness: brightness(outroRange),
            duration: Double(file.length) / sampleRate
        )
    }

    /// Autocorrelation of the bass-band onset curve, searched over 70...180 BPM.
    private static func estimateBPM(low: [Float], hopsPerSecond: Double) -> Double {
        guard low.count > 400 else { return 0 }

        var flux = [Float](repeating: 0, count: low.count)
        for i in 1..<low.count {
            flux[i] = max(0, low[i] - low[i - 1])
        }
        let mean = flux.reduce(0, +) / Float(flux.count)
        for i in flux.indices { flux[i] -= mean }

        let minLag = max(2, Int(hopsPerSecond * 60 / 180))
        let maxLag = Int(hopsPerSecond * 60 / 70)
        guard maxLag + 2 < flux.count, minLag < maxLag else { return 0 }

        var scores = [Float](repeating: 0, count: maxLag + 2)
        for lag in (minLag - 1)...(maxLag + 1) {
            var sum: Float = 0
            for i in lag..<flux.count {
                sum += flux[i] * flux[i - lag]
            }
            scores[lag] = sum / Float(flux.count - lag)
        }

        var bestLag = minLag
        var best = -Float.infinity
        for lag in minLag...maxLag where scores[lag] > best {
            best = scores[lag]
            bestLag = lag
        }
        guard best > 0 else { return 0 }

        // Parabolic interpolation around the peak for sub-hop accuracy.
        var lagF = Double(bestLag)
        let l = scores[bestLag - 1]
        let c = scores[bestLag]
        let r = scores[bestLag + 1]
        let denom = l - 2 * c + r
        if denom != 0 {
            lagF += Double(0.5 * (l - r) / denom)
        }
        guard lagF > 0 else { return 0 }
        return 60 * hopsPerSecond / lagF
    }
}

// MARK: - AutoMix (profiles + router + transition playback)

/// Owns everything AutoMix does except choosing *when* to run; PlayerModel's timer decides that.
final class MishAutoMix {

    // Tunable constants for the router.
    private let tempoTolerance = 0.08       // 8% BPM difference (half/double time counts as a match)
    private let energyTolerance: Float = 4  // dB between outgoing outro and incoming intro
    private let aggressiveLoudness: Float = -12   // dBFS RMS: outros louder than this count as "hot"
    private let aggressiveBrightness: Float = 0.35
    private let blendSeconds: TimeInterval = 6

    // Profiles (main thread only)
    private var profiles: [String: MishTrackProfile] = [:]
    private var requested = Set<String>()
    private let analysisQueue = DispatchQueue(label: "dev.mish.automix.analysis", qos: .utility)

    // Transition playback state (main thread only)
    private var engine: AVAudioEngine?
    private var scratch: MishScratchEngine?
    private var clock: Timer?
    private var pending: DispatchWorkItem?
    private var fading: AVAudioPlayer?

    var isActive: Bool {
        engine != nil || scratch != nil || fading != nil || clock != nil || pending != nil
    }

    // MARK: Profiles

    func profile(for url: URL) -> MishTrackProfile? {
        profiles[key(url)]
    }

    func prefetch(_ url: URL) {
        let k = key(url)
        guard profiles[k] == nil, !requested.contains(k) else { return }
        requested.insert(k)

        analysisQueue.async { [weak self] in
            let result = MishTrackAnalyzer.analyze(url: url)
            DispatchQueue.main.async {
                guard let self else { return }
                if let result {
                    self.profiles[k] = result
                    print("Mish AutoMix: analyzed \(url.lastPathComponent): \(Int(result.bpm)) BPM, outro \(result.outroEnergy) dB, intro \(result.introEnergy) dB")
                } else {
                    // Leave it in `requested` so we don't retry a file that can't be decoded.
                    print("Mish AutoMix: couldn't analyze \(url.lastPathComponent)")
                }
            }
        }
    }

    private func key(_ url: URL) -> String {
        url.standardizedFileURL.absoluteString
    }

    // MARK: Router

    func plan(from a: MishTrackProfile, to b: MishTrackProfile, forced: MishTransitionStyle) -> MishTransitionPlan {
        let gap = Self.tempoGap(a.bpm, b.bpm)
        let energyGap = abs(a.outroEnergy - b.introEnergy)
        let aggressive = a.outroEnergy > aggressiveLoudness || a.outroBrightness > aggressiveBrightness

        var style: MishTransitionStyle
        var reason: String

        if forced != .auto {
            style = forced
            reason = "forced by setting"
        } else if gap <= tempoTolerance && energyGap <= energyTolerance {
            style = .blend
            reason = "tempo gap \(Int(gap * 100))%, energy gap \(Int(energyGap)) dB"
        } else if aggressive {
            style = .highPassCut
            reason = "tempo gap \(Int(gap * 100))%, hot outro"
        } else {
            style = .echoFreeze
            reason = "tempo gap \(Int(gap * 100))%, calm outro"
        }

        return MishTransitionPlan(style: style, lead: lead(for: style, bpm: a.bpm), reason: reason)
    }

    private func lead(for style: MishTransitionStyle, bpm: Double) -> TimeInterval {
        switch style {
        case .auto, .blend: return blendSeconds
        case .highPassCut:
            // Four beats of sweep, kept between 2 and 4 seconds.
            let fourBeats = bpm > 0 ? 4 * 60 / bpm : 3
            return min(4, max(2, fourBeats))
        case .echoFreeze: return 1.6
        case .tapeStop: return 1.5
        }
    }

    /// Smallest relative BPM difference, also trying half-time and double-time.
    static func tempoGap(_ a: Double, _ b: Double) -> Double {
        guard a > 0, b > 0 else { return 1 }
        return min(abs(b / a - 1), abs(b / (2 * a) - 1), abs(2 * b / a - 1))
    }

    // MARK: Crossfade (plain AVAudioPlayers, no engine needed)

    /// Starts `incoming` silent and fades the two against each other. The caller keeps `incoming`
    /// as the current player; AutoMix keeps `outgoing` alive just long enough to finish its fade.
    func crossfade(from outgoing: AVAudioPlayer, to incoming: AVAudioPlayer, duration: TimeInterval) -> Bool {
        incoming.volume = 0
        guard incoming.play() else { return false }

        incoming.setVolume(1, fadeDuration: duration)
        outgoing.setVolume(0, fadeDuration: duration)
        fading = outgoing

        pending?.cancel()
        let work = DispatchWorkItem { [weak self] in
            self?.fading?.stop()
            self?.fading = nil
            self?.pending = nil
        }
        pending = work
        DispatchQueue.main.asyncAfter(deadline: .now() + duration + 0.15, execute: work)
        return true
    }

    // MARK: FX transitions (AVAudioEngine takes over the outgoing song's last seconds)

    /// Starts an FX transition from `seconds` into `url`. The caller must pause its own player right
    /// after this returns true. `cut` fires on the main thread at the moment the next song should start.
    func perform(
        _ style: MishTransitionStyle,
        url: URL,
        at seconds: TimeInterval,
        bpm: Double,
        cut: @escaping () -> Void
    ) -> Bool {
        cancel()

        switch style {
        case .highPassCut: return startHighPass(url: url, at: seconds, bpm: bpm, cut: cut)
        case .echoFreeze: return startEcho(url: url, at: seconds, bpm: bpm, cut: cut)
        case .tapeStop: return startTapeStop(url: url, at: seconds, cut: cut)
        case .auto, .blend: return false
        }
    }

    func cancel() {
        clock?.invalidate()
        clock = nil
        pending?.cancel()
        pending = nil

        fading?.stop()
        fading = nil

        scratch?.end()
        scratch = nil

        engine?.stop()
        engine = nil
    }

    // 1. High-pass filter sweep, then a hard cut as the next song starts.
    private func startHighPass(url: URL, at seconds: TimeInterval, bpm: Double, cut: @escaping () -> Void) -> Bool {
        guard let file = try? AVAudioFile(forReading: url) else { return false }
        let format = file.processingFormat
        let startFrame = AVAudioFramePosition(max(0, seconds) * format.sampleRate)
        let frames = file.length - startFrame
        guard format.sampleRate > 0, frames > 2048 else { return false }

        let engine = AVAudioEngine()
        let node = AVAudioPlayerNode()
        // Two stacked high-pass bands for a steeper slope.
        let eq = AVAudioUnitEQ(numberOfBands: 2)
        for band in eq.bands {
            band.filterType = .highPass
            band.frequency = 20
            band.bypass = false
        }

        engine.attach(node)
        engine.attach(eq)
        engine.connect(node, to: eq, format: format)
        engine.connect(eq, to: engine.mainMixerNode, format: format)
        node.scheduleSegment(file, startingFrame: startFrame, frameCount: AVAudioFrameCount(frames), at: nil, completionHandler: nil)

        do {
            engine.prepare()
            try engine.start()
        } catch {
            print("Mish AutoMix: filter sweep engine failed:", error)
            return false
        }
        node.play()
        self.engine = engine

        let duration = lead(for: .highPassCut, bpm: bpm)
        startClock { [weak self] t in
            guard let self else { return false }
            let progress = min(1, t / duration)
            // 20 Hz up to 4 kHz, exponentially, so it sounds even to the ear.
            let hz = Float(20 * pow(4000.0 / 20.0, progress))
            for band in eq.bands { band.frequency = hz }

            if progress >= 1 {
                node.volume = 0
                cut()
                self.engine?.stop()
                self.engine = nil
                return false
            }
            return true
        }
        return true
    }

    // 2. Echo freeze: the dry signal is muted and a short slice rings out in delay + reverb while the next song drops in.
    private func startEcho(url: URL, at seconds: TimeInterval, bpm: Double, cut: @escaping () -> Void) -> Bool {
        guard let file = try? AVAudioFile(forReading: url) else { return false }
        let format = file.processingFormat
        let startFrame = AVAudioFramePosition(max(0, seconds) * format.sampleRate)
        let frames = file.length - startFrame
        guard format.sampleRate > 0, frames > 2048 else { return false }

        let engine = AVAudioEngine()
        let node = AVAudioPlayerNode()
        let dry = AVAudioMixerNode()
        let delay = AVAudioUnitDelay()
        let reverb = AVAudioUnitReverb()

        // Half a beat, kept inside a range that sounds like an echo rather than a stutter.
        let halfBeat = bpm > 0 ? 60 / bpm / 2 : 0.3
        delay.delayTime = min(0.6, max(0.15, halfBeat))
        delay.feedback = 72
        delay.lowPassCutoff = 6000
        delay.wetDryMix = 100
        reverb.loadFactoryPreset(.largeHall)
        reverb.wetDryMix = 45

        engine.attach(node)
        engine.attach(dry)
        engine.attach(delay)
        engine.attach(reverb)

        engine.connect(
            node,
            to: [
                AVAudioConnectionPoint(node: dry, bus: 0),
                AVAudioConnectionPoint(node: delay, bus: 0)
            ],
            fromBus: 0,
            format: format
        )
        engine.connect(dry, to: engine.mainMixerNode, format: format)
        engine.connect(delay, to: reverb, format: format)
        engine.connect(reverb, to: engine.mainMixerNode, format: format)
        node.scheduleSegment(file, startingFrame: startFrame, frameCount: AVAudioFrameCount(frames), at: nil, completionHandler: nil)

        do {
            engine.prepare()
            try engine.start()
        } catch {
            print("Mish AutoMix: echo engine failed:", error)
            return false
        }
        node.play()
        self.engine = engine

        // The delay line needs a moment of audio before there's something to freeze.
        let cue: TimeInterval = 0.6
        let tail: TimeInterval = 3.2

        startClock { [weak self] t in
            guard let self else { return false }
            guard t >= cue else { return true }

            dry.outputVolume = 0
            node.volume = 0   // stop feeding the delay: what's inside now just rings out
            cut()

            let work = DispatchWorkItem { [weak self] in
                self?.engine?.stop()
                self?.engine = nil
                self?.pending = nil
            }
            self.pending = work
            DispatchQueue.main.asyncAfter(deadline: .now() + tail, execute: work)
            return false
        }
        return true
    }

    // 3. Tape stop: reuse the scratch engine, which can play at any speed down to zero.
    private func startTapeStop(url: URL, at seconds: TimeInterval, cut: @escaping () -> Void) -> Bool {
        let scratch = MishScratchEngine()
        guard scratch.begin(url: url, at: seconds) else { return false }
        self.scratch = scratch
        scratch.setSpeed(1)

        let stopSeconds: TimeInterval = 1.0
        let breath: TimeInterval = 0.2

        startClock { [weak self] t in
            guard let self else { return false }
            let remaining = max(0, 1 - t / stopSeconds)
            scratch.setSpeed(pow(remaining, 1.6))

            if t >= stopSeconds {
                scratch.end()
                self.scratch = nil

                let work = DispatchWorkItem { [weak self] in
                    self?.pending = nil
                    cut()
                }
                self.pending = work
                DispatchQueue.main.asyncAfter(deadline: .now() + breath, execute: work)
                return false
            }
            return true
        }
        return true
    }

    // MARK: Clock

    /// Calls `tick` with seconds since start about 60 times a second until it returns false.
    private func startClock(_ tick: @escaping (TimeInterval) -> Bool) {
        clock?.invalidate()
        let start = CACurrentMediaTime()

        let timer = Timer(timeInterval: 1.0 / 60.0, repeats: true) { [weak self] timer in
            let keepGoing = tick(CACurrentMediaTime() - start)
            if !keepGoing {
                timer.invalidate()
                if self?.clock === timer { self?.clock = nil }
            }
        }
        RunLoop.main.add(timer, forMode: .common)
        clock = timer
    }
}
