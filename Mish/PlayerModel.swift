import AVFoundation
import MediaPlayer
import UIKit

enum RepeatMode { case off, all, one }

struct Track: Identifiable, Equatable {
    let id = UUID()
    let url: URL
    var title: String
    var artist: String = "Unknown Artist"
    var album: String = "Unknown Album"
    var duration: TimeInterval = 0
    var artwork: UIImage? = nil

    static func == (lhs: Track, rhs: Track) -> Bool { lhs.id == rhs.id }
}

private struct Meta {
    var url: URL
    var title: String?
    var artist: String?
    var album: String?
    var duration: TimeInterval
    var artwork: UIImage?
}

/// Everything about playback lives here; the SwiftUI views only watch it and call its methods.
final class PlayerModel: NSObject, ObservableObject, MishFXPlayerDelegate {

    // MARK: - State the UI watches
    @Published private(set) var tracks: [Track] = []
    @Published private(set) var currentIndex: Int? = nil
    @Published private(set) var isPlaying = false
    /// True while the vinyl is being dragged (scrubbing).
    @Published private(set) var isScratching = false
    @Published private(set) var hasActivePlayback = false
    @Published private(set) var currentTime: TimeInterval = 0
    @Published private(set) var playlists: [MishPlaylist] = []
    private let playlistsKey = "mish.playlists"
    @Published private(set) var spectrum: [Float] =
        Array(repeating: 0, count: MishSpectrumAnalyzer.bandCount)
    private let beatDetector = MishBeatDetector()
    @Published private(set) var estimatedBPM: Double = 0
    @Published private(set) var beatIntensity: Float = 0
    @Published var repeatMode: RepeatMode = .off
    @Published var shuffleOn = false {
        didSet { rebuildOrder() }
    }

    // MARK: - Audio FX (saved between launches)
    @Published private(set) var eqEnabled = true
    @Published private(set) var eqBands: [Float] = MishAudioFX.flat
    @Published private(set) var playbackSpeed: Double = 1
    @Published private(set) var pitchSemitones: Double = 0

    private enum FXKey {
        static let eqEnabled = "mish.audioFX.eqEnabled"
        static let eqBands = "mish.audioFX.eqBands"
        static let speed = "mish.audioFX.speed"
        static let pitch = "mish.audioFX.pitch"
    }

    /// True when speed, pitch or any EQ band is not flat.
    var isAudioFXActive: Bool {
        abs(playbackSpeed - 1) > 0.001
            || abs(pitchSemitones) > 0.01
            || (eqEnabled && eqBands.contains { abs($0) >= 0.05 })
    }

    /// Active for playing and paused tracks, but false after playback reaches its end.
    var isUnderscoresMode: Bool {
        guard hasActivePlayback, let artist = currentTrack?.artist else { return false }
        // The underscores look uses black text on a white background.
        // Keep it off for AMOLED, where black text would sit on pure black.
        let defaults = UserDefaults.standard
        let specialOn = (defaults.object(forKey: "mishSpecialArtistModesEnabled") as? Bool) ?? true
        let baseTheme = defaults.string(forKey: "mish.baseTheme") ?? "smoked"
        guard specialOn, baseTheme != "amoled" else { return false }
        return artist.trimmingCharacters(in: .whitespacesAndNewlines)
            .caseInsensitiveCompare("underscores") == .orderedSame
    }
    var isJaneRemoverMode: Bool {
    guard hasActivePlayback,
          let artist = currentTrack?.artist else {
        return false
    }
    return artist.trimmingCharacters(
        in: .whitespacesAndNewlines
    ).caseInsensitiveCompare("Jane Remover") == .orderedSame
}

    var isSmilePlusMode: Bool {
    let defaults = UserDefaults.standard
    let wallOn = (defaults.object(forKey: "mishSmilePlusWallEnabled") as? Bool) ?? true
    guard wallOn,
          hasActivePlayback,
          let album = currentTrack?.album else {
        return false
    }

    return album.trimmingCharacters(
        in: .whitespacesAndNewlines
    ).caseInsensitiveCompare("SMILE! :D plus+") == .orderedSame
}

    // MARK: - Private state
    private var player: MishFXPlayer?
    private let audioSampler = MishAudioSampler()
    private let autoMix = MishAutoMix()
    private var autoMixBusy = false
    private var autoMixArmedTrackID: UUID?
    private var order: [Int] = []
    /// When non-nil, playback is restricted to this playlist's tracks.
    private var activePlaylistURLs: [String]? = nil
    private var orderPos = 0
    private var timer: Timer?
    private var roots: [URL] = []
    private var bookmarkDatas: [Data] = []
    private var accessed = Set<URL>()
    private var metadataTask: Task<Void, Never>?

    // Scrobble tracking for the current play
    private var listenedTime: TimeInterval = 0
    private var lastListenTick: Date?
    private var playStartedAt = Date()
    private var didScrobble = false

    private let bookmarksKey = "mish.bookmarks"
    private let removedLibraryKey = "mish.removedLibraryURLs"

    private var removedLibraryURLs: Set<String> {
        get { Set(UserDefaults.standard.stringArray(forKey: removedLibraryKey) ?? []) }
        set { UserDefaults.standard.set(Array(newValue), forKey: removedLibraryKey) }
    }

    private var queueExcludedURLs = Set<String>()

    private func trackKey(_ url: URL) -> String {
        url.standardizedFileURL.absoluteString
    }

    // AVAudioPlayer plays these natively on iOS (no .ogg, iOS can't decode it)
    private static let audioExtensions: Set<String> = ["mp3", "m4a", "aac", "wav", "aif", "aiff", "caf", "flac"]

    // MARK: - Convenience for the views
    var currentTrack: Track? {
        guard let i = currentIndex, tracks.indices.contains(i) else { return nil }
        return tracks[i]
    }

    var duration: TimeInterval { player?.duration ?? currentTrack?.duration ?? 0 }

    /// Tracks still included in the playback queue.
    var queue: [Track] {
        order.compactMap { index in
            guard tracks.indices.contains(index) else { return nil }
            let track = tracks[index]
            return queueExcludedURLs.contains(trackKey(track.url)) ? nil : track
        }
    }

    /// The next three eligible tracks.
    var upNext: [Track] {
        guard !order.isEmpty else { return [] }
        var result: [Track] = []
        var pos = currentIndex == nil ? -1 : orderPos
        var checked = 0
        while checked < order.count && result.count < 3 {
            pos += 1
            if pos >= order.count {
                guard repeatMode == .all else { break }
                pos = 0
            }
            checked += 1
            let index = order[pos]
            guard tracks.indices.contains(index) else { continue }
            if currentIndex == index { continue }
            let track = tracks[index]
            if !queueExcludedURLs.contains(trackKey(track.url)) { result.append(track) }
        }
        return result
    }

    // MARK: - Setup
    override init() {
        super.init()
        loadAudioFX()
        configureAudioSession()
        configureRemoteCommands()
        NotificationCenter.default.addObserver(self,
                                               selector: #selector(handleInterruption(_:)),
                                               name: AVAudioSession.interruptionNotification,
                                               object: nil)
        restoreLibrary()
        restorePlaylists()
        Task { await LastFMScrobbleQueue.shared.flush() }
    }

    private func configureAudioSession() {
    let session = AVAudioSession.sharedInstance()
    do {
        // no mixWithOthers option, so mish takes over the audio session
        try session.setCategory(
            .playback, 
            mode: .default, 
            options: []
        )
        try session.setActive(true)
        print("Mish Audio Session: Configured successfully with background mixing.")
    } catch {
        print("Mish Audio Session Error: Failed to set category or activate: \(error)")
    }
}

    /// Lock screen, Control Center, headphone buttons, CarPlay...
    private func configureRemoteCommands() {
        let c = MPRemoteCommandCenter.shared()
        c.playCommand.addTarget { [weak self] _ in
            DispatchQueue.main.async { self?.resume() }
            return .success
        }
        c.pauseCommand.addTarget { [weak self] _ in
            DispatchQueue.main.async { self?.pause() }
            return .success
        }
        c.togglePlayPauseCommand.addTarget { [weak self] _ in
            DispatchQueue.main.async { self?.togglePlay() }
            return .success
        }
        c.nextTrackCommand.addTarget { [weak self] _ in
            DispatchQueue.main.async { self?.next() }
            return .success
        }
        c.previousTrackCommand.addTarget { [weak self] _ in
            DispatchQueue.main.async { self?.previous() }
            return .success
        }
        c.changePlaybackPositionCommand.addTarget { [weak self] event in
            if let e = event as? MPChangePlaybackPositionCommandEvent {
                let t = e.positionTime
                DispatchQueue.main.async { self?.seek(to: t) }
            }
            return .success
        }
    }

    // MARK: - Audio FX

    func setSpeed(_ value: Double) {
        let clamped = min(max(value, MishAudioFX.minSpeed), MishAudioFX.maxSpeed)
        let rounded = (clamped * 20).rounded() / 20
        guard rounded != playbackSpeed else { return }
        playbackSpeed = rounded
        UserDefaults.standard.set(rounded, forKey: FXKey.speed)
        applyFXToPlayer()
        updateNowPlaying()
    }

    func setPitch(_ semitones: Double) {
        let clamped = min(max(semitones, MishAudioFX.minPitch), MishAudioFX.maxPitch)
        guard clamped != pitchSemitones else { return }
        pitchSemitones = clamped
        UserDefaults.standard.set(clamped, forKey: FXKey.pitch)
        applyFXToPlayer()
    }

    func setEQEnabled(_ on: Bool) {
        guard on != eqEnabled else { return }
        eqEnabled = on
        UserDefaults.standard.set(on, forKey: FXKey.eqEnabled)
        applyFXToPlayer()
    }

    func setEQBand(_ index: Int, gain: Float) {
        guard eqBands.indices.contains(index) else { return }
        let clamped = min(max(gain, -MishAudioFX.maxGain), MishAudioFX.maxGain)
        guard clamped != eqBands[index] else { return }
        var bands = eqBands
        bands[index] = clamped
        setEQBands(bands)
    }

    func setEQBands(_ gains: [Float]) {
        guard gains.count == MishAudioFX.bandCount else { return }
        let clamped = gains.map { min(max($0, -MishAudioFX.maxGain), MishAudioFX.maxGain) }
        eqBands = clamped
        UserDefaults.standard.set(clamped.map { Double($0) }, forKey: FXKey.eqBands)
        applyFXToPlayer()
    }

    func resetAudioFX() {
        playbackSpeed = 1
        pitchSemitones = 0
        eqBands = MishAudioFX.flat
        eqEnabled = true
        let defaults = UserDefaults.standard
        defaults.set(1, forKey: FXKey.speed)
        defaults.set(0, forKey: FXKey.pitch)
        defaults.set(MishAudioFX.flat.map { Double($0) }, forKey: FXKey.eqBands)
        defaults.set(true, forKey: FXKey.eqEnabled)
        applyFXToPlayer()
        updateNowPlaying()
    }

    private func loadAudioFX() {
        let defaults = UserDefaults.standard
        eqEnabled = (defaults.object(forKey: FXKey.eqEnabled) as? Bool) ?? true
        if let saved = defaults.array(forKey: FXKey.eqBands) as? [Double],
           saved.count == MishAudioFX.bandCount {
            eqBands = saved.map { Float($0) }
        }
        if let savedSpeed = defaults.object(forKey: FXKey.speed) as? Double {
            playbackSpeed = min(max(savedSpeed, MishAudioFX.minSpeed), MishAudioFX.maxSpeed)
        }
        if let savedPitch = defaults.object(forKey: FXKey.pitch) as? Double {
            pitchSemitones = min(max(savedPitch, MishAudioFX.minPitch), MishAudioFX.maxPitch)
        }
    }

    private func applyFXToPlayer() {
        guard let player else { return }
        applyFX(to: player)
    }

    private func applyFX(to p: MishFXPlayer) {
        p.setRate(Float(playbackSpeed))
        p.setPitch(semitones: Float(pitchSemitones))
        p.setEQ(gains: eqBands, enabled: eqEnabled)
    }

    @objc private func handleInterruption(_ notification: Notification) {
        guard let raw = notification.userInfo?[AVAudioSessionInterruptionTypeKey] as? UInt,
              let type = AVAudioSession.InterruptionType(rawValue: raw) else { return }
        let optionsRaw = notification.userInfo?[AVAudioSessionInterruptionOptionKey] as? UInt ?? 0
        DispatchQueue.main.async {
            if type == .began {
                self.pause()
            } else if AVAudioSession.InterruptionOptions(rawValue: optionsRaw).contains(.shouldResume) {
                self.resume()
            }
        }
    }

    // MARK: - Library
    /// Folders or single files chosen in the file picker.
    func addRoots(_ urls: [URL]) {
        for url in urls {
            let started = url.startAccessingSecurityScopedResource()
            if let data = try? url.bookmarkData() { bookmarkDatas.append(data) }
            if started { url.stopAccessingSecurityScopedResource() }
            roots.append(url)
        }
        UserDefaults.standard.set(bookmarkDatas, forKey: bookmarksKey)
        scan()
    }

    /// Re-scans the library after new files are saved (for example downloads).
    func rescanLibrary() {
        scan()
    }

    /// Excludes a track from the queue without removing it from the library.
    func removeFromQueue(_ track: Track) {
        queueExcludedURLs.insert(trackKey(track.url))
        objectWillChange.send()
    }

    /// Removes a track from Mish's library, but never deletes its audio file.
    func removeFromLibrary(_ track: Track) {
        var removed = removedLibraryURLs
        removed.insert(trackKey(track.url))
        removedLibraryURLs = removed

        if currentTrack?.url == track.url {
            cancelAutoMix()
            player?.stop()
            player = nil
            timer?.invalidate()
            timer = nil
            isPlaying = false
            hasActivePlayback = false
            currentTime = 0
            currentIndex = nil
            spectrum = Array(repeating: 0, count: MishSpectrumAnalyzer.bandCount)
            MPNowPlayingInfoCenter.default().nowPlayingInfo = nil
            LyricsLiveActivityManager.shared.stop()
        }
        scan()
    }

    private func restoreLibrary() {
        if let docs = FileManager.default.urls(for: .documentDirectory, in: .userDomainMask).first {
            roots.append(docs)
        }
        bookmarkDatas = UserDefaults.standard.array(forKey: bookmarksKey) as? [Data] ?? []
        for data in bookmarkDatas {
            var stale = false
            if let url = try? URL(resolvingBookmarkData: data, options: [], relativeTo: nil, bookmarkDataIsStale: &stale) {
                roots.append(url)
            }
        }
        scan()
    }

    private func scan() {
        var found: [URL] = []
        for root in roots {
            if !accessed.contains(root), root.startAccessingSecurityScopedResource() {
                accessed.insert(root)
            }
            if Self.audioExtensions.contains(root.pathExtension.lowercased()) {
                found.append(root)
            } else if let e = FileManager.default.enumerator(at: root,
                                                             includingPropertiesForKeys: [.isRegularFileKey],
                                                             options: [.skipsHiddenFiles]) {
                for case let url as URL in e where Self.audioExtensions.contains(url.pathExtension.lowercased()) {
                    found.append(url)
                }
            }
        }

        let currentURL = currentTrack?.url
        tracks = Array(Set(found))
            .filter { !removedLibraryURLs.contains(trackKey($0)) }
            .sorted { $0.path.lowercased() < $1.path.lowercased() }
            .map { Track(url: $0, title: $0.deletingPathExtension().lastPathComponent) }

        currentIndex = currentURL.flatMap { url in tracks.firstIndex { $0.url == url } }
        rebuildOrder()
        loadMetadata()
    }

    /// Reads title / artist / album / duration / cover art in the background and fills them in.
    private func loadMetadata() {
        metadataTask?.cancel()
        let snapshot = tracks
        metadataTask = Task.detached(priority: .utility) { [weak self] in
            var batch: [Meta] = []
            for track in snapshot {
                if Task.isCancelled { return }
                let asset = AVURLAsset(url: track.url)
                var meta = Meta(url: track.url, title: nil, artist: nil, album: nil, duration: 0, artwork: nil)
                if let d = try? await asset.load(.duration) { meta.duration = CMTimeGetSeconds(d) }
                if let items = try? await asset.load(.commonMetadata) {
                    meta.title = await Self.string(items, .commonIdentifierTitle)
                    meta.artist = await Self.string(items, .commonIdentifierArtist)
                    meta.album = await Self.string(items, .commonIdentifierAlbumName)
                    meta.artwork = await Self.artwork(items)
                }
                if track.url.pathExtension.lowercased() == "flac" {
                    let tags = ArtworkMetadataReader.flacComments(for: track.url)
                    if meta.title == nil { meta.title = tags["TITLE"] }
                    if meta.artist == nil { meta.artist = tags["ARTIST"] ?? tags["ALBUMARTIST"] }
                    if meta.album == nil { meta.album = tags["ALBUM"] }
                }
                if meta.artwork == nil { meta.artwork = ArtworkMetadataReader.embeddedArtwork(for: track.url) }
                if meta.artwork == nil { meta.artwork = ArtworkMetadataReader.folderArtwork(for: track.url) }
                batch.append(meta)
                if batch.count >= 25 {
                    let toApply = batch
                    batch.removeAll()
                    await MainActor.run { self?.apply(toApply) }
                }
            }
            if !batch.isEmpty {
                let toApply = batch
                await MainActor.run { self?.apply(toApply) }
            }
        }
    }
    
    
private func savePlaylists() {
    guard let data = try? JSONEncoder().encode(playlists) else {
        return
    }

    UserDefaults.standard.set(data, forKey: playlistsKey)
}

private func restorePlaylists() {
    guard let data = UserDefaults.standard.data(
        forKey: playlistsKey
    ),
    let saved = try? JSONDecoder().decode(
        [MishPlaylist].self,
        from: data
    ) else {
        return
    }

    playlists = saved
}

@discardableResult
func createPlaylist(name: String, coverData: Data? = nil) -> UUID? {
    let cleaned = name.trimmingCharacters(
        in: .whitespacesAndNewlines
    )

    guard !cleaned.isEmpty else { return nil }

    var playlist = MishPlaylist(name: cleaned, trackPaths: [])
    if let coverData {
        playlist.coverFilename = MishPlaylistCovers.shared.save(coverData)
    }

    playlists.append(playlist)
    savePlaylists()
    return playlist.id
}

/// Custom cover for a playlist (nil if it doesn't have one).
func playlistCover(for playlist: MishPlaylist) -> UIImage? {
    MishPlaylistCovers.shared.image(named: playlist.coverFilename)
}

func setPlaylistCover(id: UUID, data: Data) {
    guard let index = playlists.firstIndex(where: { $0.id == id }),
          let newName = MishPlaylistCovers.shared.save(data) else {
        return
    }

    MishPlaylistCovers.shared.remove(named: playlists[index].coverFilename)
    playlists[index].coverFilename = newName
    savePlaylists()
}

func clearPlaylistCover(id: UUID) {
    guard let index = playlists.firstIndex(where: { $0.id == id }) else { return }

    MishPlaylistCovers.shared.remove(named: playlists[index].coverFilename)
    playlists[index].coverFilename = nil
    savePlaylists()
}

func renamePlaylist(id: UUID, name: String) {
    let cleaned = name.trimmingCharacters(
        in: .whitespacesAndNewlines
    )

    guard !cleaned.isEmpty,
          let index = playlists.firstIndex(where: {
              $0.id == id
          }) else {
        return
    }

    playlists[index].name = cleaned
    savePlaylists()
}

func deletePlaylist(id: UUID) {
    if let playlist = playlists.first(where: { $0.id == id }) {
        MishPlaylistCovers.shared.remove(named: playlist.coverFilename)
    }
    playlists.removeAll { $0.id == id }
    savePlaylists()
}

func addToPlaylist(id: UUID, track: Track) {
    guard let index = playlists.firstIndex(where: {
        $0.id == id
    }) else {
        return
    }

    // Don't add the same song to a playlist twice.
    let key = trackKey(track.url)
    guard !playlists[index].trackPaths.contains(key) else { return }

    playlists[index].add(track.url)
    savePlaylists()
}

/// Plays a specific list of songs (an album, say) as the queue, starting at `track`.
func playTracks(_ list: [Track], startingAt track: Track? = nil) {
    let paths = list.map { trackKey($0.url) }
    guard !paths.isEmpty else { return }

    let target = track ?? list[0]
    let targetKey = trackKey(target.url)

    guard let index = tracks.firstIndex(where: {
        trackKey($0.url) == targetKey
    }) else {
        return
    }

    activePlaylistURLs = paths
    rebuildOrder(startingWith: index)
    startTrack(at: index)
}

    func removeFromPlaylist(id: UUID, at index: Int) {
        guard let playlistIndex = playlists.firstIndex(where: {
            $0.id == id
        }) else {
            return
        }
    
        playlists[playlistIndex].remove(at: index)
        savePlaylists()
    }
    
    func reorderPlaylist(
        id: UUID,
        from source: IndexSet,
        to destination: Int
    ) {
        guard let index = playlists.firstIndex(where: {
            $0.id == id
        }) else {
            return
        }
    
        playlists[index].move(
            from: source,
            to: destination
        )
    
        savePlaylists()
    }
    
    func tracks(in playlist: MishPlaylist) -> [Track?] {
        playlist.trackPaths.map { path in
            guard let url = URL(string: path) else {
                return nil
            }
    
            return tracks.first { $0.url == url }
        }
    }

    /// Copies picked files into the app's Documents folder (already scanned at startup).
    func importCopies(_ urls: [URL]) {
        guard let docs = FileManager.default.urls(for: .documentDirectory, in: .userDomainMask).first else { return }
    
        for url in urls {
            var dest = docs.appendingPathComponent(url.lastPathComponent)
            if FileManager.default.fileExists(atPath: dest.path) {
                let name = url.deletingPathExtension().lastPathComponent
                dest = docs.appendingPathComponent(
                    "\(name)-\(UUID().uuidString.prefix(6)).\(url.pathExtension)"
                )
            }
            try? FileManager.default.copyItem(at: url, to: dest)
        }
        scan()
    }
    
    private static func string(_ items: [AVMetadataItem], _ id: AVMetadataIdentifier) async -> String? {
        guard let item = AVMetadataItem.metadataItems(from: items, filteredByIdentifier: id).first,
              let value = try? await item.load(.stringValue), !value.isEmpty else { return nil }
        return value
    }

    private static func artwork(_ items: [AVMetadataItem]) async -> UIImage? {
        guard let item = AVMetadataItem.metadataItems(from: items, filteredByIdentifier: .commonIdentifierArtwork).first,
              let data = try? await item.load(.dataValue) else { return nil }
        return UIImage(data: data)
    }

    private func apply(_ metas: [Meta]) {
        let currentURL = currentTrack?.url
        var touchedCurrent = false
        for m in metas {
            guard let i = tracks.firstIndex(where: { $0.url == m.url }) else { continue }
            if let t = m.title { tracks[i].title = t }
            if let a = m.artist { tracks[i].artist = a }
            if let al = m.album { tracks[i].album = al }
            if m.duration.isFinite, m.duration > 0 { tracks[i].duration = m.duration }
            if let art = m.artwork { tracks[i].artwork = art }
            if m.url == currentURL { touchedCurrent = true }
        }
        if touchedCurrent {
            updateNowPlaying()
            // Metadata may finish loading just after playback begins. Publish the
            // corrected title/artist once it is available, but never on pause/seek.
            if isPlaying { publishLastFMNowPlaying() }
        }
    }

    // MARK: - Order (shuffle)
    private func rebuildOrder(startingWith preferredFirst: Int? = nil) {
    let all: [Int]

    if let playlistURLs = activePlaylistURLs {
        all = playlistURLs.compactMap { path in
            tracks.firstIndex { trackKey($0.url) == path }
        }
    } else {
        all = Array(tracks.indices)
    }

    let anchor = preferredFirst.flatMap {
        all.contains($0) ? $0 : nil
    } ?? currentIndex.flatMap {
        all.contains($0) ? $0 : nil
    }

    if shuffleOn {
        var rest = all.filter { $0 != anchor }
        rest.shuffle()

        order = (anchor.map { [$0] } ?? []) + rest
        orderPos = 0
    } else {
        order = all
        orderPos = anchor.flatMap {
            all.firstIndex(of: $0)
        } ?? 0
    }

    objectWillChange.send()
}

    // MARK: - Playback
    func playPlaylist(id: UUID, startingAt path: String? = nil) {
    guard let playlist = playlists.first(where: {
        $0.id == id
    }) else {
        return
    }

    // Skip playlist entries that aren't available in the library.
    let availablePaths = playlist.trackPaths.filter { path in
        tracks.contains { trackKey($0.url) == path }
    }

    guard !availablePaths.isEmpty else {
        return
    }

    cancelAutoMix()
    activePlaylistURLs = availablePaths

    let selectedPath = path.flatMap { requested in
        availablePaths.contains(requested) ? requested : nil
    } ?? availablePaths[0]

    guard let index = tracks.firstIndex(where: {
        trackKey($0.url) == selectedPath
    }) else {
        return
    }

    rebuildOrder(startingWith: index)
    startTrack(at: index)
}
    func play(index: Int) {
    guard tracks.indices.contains(index) else { return }

    cancelAutoMix()

    // Selecting a track from the library exits playlist mode.
    activePlaylistURLs = nil
    rebuildOrder(startingWith: index)

    startTrack(at: index)
}

    private func startTrack(at index: Int) {
        guard tracks.indices.contains(index) else { return }
    
        queueExcludedURLs.remove(trackKey(tracks[index].url))
    
        do {
            let p = try MishFXPlayer(contentsOf: tracks[index].url)
            p.delegate = self
            p.prepareToPlay()
    
            guard p.play() else {
                print("Could not start playback: \(tracks[index].url)")
                return
            }
    
            adopt(p, index: index)
        } catch {
            print(
                "Could not play \(tracks[index].url.lastPathComponent): \(error)"
            )
        }
    }
    
    /// Makes an already-playing player the current song.
    private func adopt(_ p: MishFXPlayer, index: Int) {
        queueExcludedURLs.remove(trackKey(tracks[index].url))

        player = p
        applyFX(to: p)
        currentIndex = index
        beatDetector.reset()
        estimatedBPM = 0
        beatIntensity = 0

        if let pos = order.firstIndex(of: index) {
            orderPos = pos
        }

        isPlaying = true
        hasActivePlayback = true
        currentTime = 0

        resetScrobbleTracking()
        startTimer()
        updateNowPlaying()
        publishLastFMNowPlaying()
        LyricsLiveActivityManager.shared.tick(
            title: tracks[index].title,
            artist: tracks[index].artist,
            time: 0,
            isPlaying: true
        )
    }

    // MARK: - AutoMix

    private var autoMixEnabled: Bool {
        UserDefaults.standard.bool(forKey: MishAutoMixKeys.enabled)
    }

    private var autoMixForcedStyle: MishTransitionStyle {
        MishTransitionStyle(
            rawValue: UserDefaults.standard.string(forKey: MishAutoMixKeys.style) ?? ""
        ) ?? .auto
    }

    /// Stops any transition in progress. Called by every user action that changes playback.
    private func cancelAutoMix() {
        guard autoMixBusy || autoMix.isActive else { return }
        autoMix.cancel()
        autoMixBusy = false
        player?.volume = 1
    }

    /// The song `next()` would pick, without changing anything.
    private func peekNext() -> (pos: Int, index: Int)? {
        guard !order.isEmpty else { return nil }
        var pos = orderPos
        for _ in 0..<order.count {
            pos += 1
            if pos >= order.count {
                guard repeatMode == .all else { return nil }
                pos = 0
            }
            let index = order[pos]
            guard tracks.indices.contains(index) else { continue }
            if !queueExcludedURLs.contains(trackKey(tracks[index].url)) {
                return (pos, index)
            }
        }
        return nil
    }

    /// Called from the playback timer (10 times a second).
    private func autoMixTick(_ p: MishFXPlayer) {
        guard autoMixEnabled,
              isPlaying,
              !isScratching,
              !autoMixBusy,
              repeatMode != .one,
              let track = currentTrack,
              let next = peekNext(),
              tracks[next.index].url != track.url else { return }

        let nextURL = tracks[next.index].url

        // Analysis runs in the background; by the time the song is ending the numbers are ready.
        if p.currentTime > 2 {
            autoMix.prefetch(track.url)
            autoMix.prefetch(nextURL)
        }

        guard autoMixArmedTrackID != track.id,
              let a = autoMix.profile(for: track.url),
              let b = autoMix.profile(for: nextURL) else { return }

        let plan = autoMix.plan(from: a, to: b, forced: autoMixForcedStyle)
        let remaining = p.duration - p.currentTime

        guard p.duration > plan.lead + 8,
              remaining <= plan.lead,
              remaining > 0.4 else { return }

        autoMixArmedTrackID = track.id
        print("Mish AutoMix: \(plan.style.rawValue) (\(plan.reason)) into \(tracks[next.index].title)")

        switch plan.style {
        case .auto, .blend:
            startBlend(duration: remaining, next: next)
        case .highPassCut, .echoFreeze, .tapeStop:
            startFX(plan: plan, bpm: a.bpm, next: next, from: p)
        }
    }

    private func startBlend(duration: TimeInterval, next: (pos: Int, index: Int)) {
        guard let old = player,
              let incoming = try? MishFXPlayer(contentsOf: tracks[next.index].url) else { return }

        incoming.prepareToPlay()
        old.delegate = nil          // the old song ending must not trigger next()

        guard autoMix.crossfade(from: old, to: incoming, duration: max(1, duration - 0.2)) else {
            old.delegate = self
            return
        }

        incoming.delegate = self
        orderPos = next.pos
        adopt(incoming, index: next.index)
    }

    private func startFX(
        plan: MishTransitionPlan,
        bpm: Double,
        next: (pos: Int, index: Int),
        from p: MishFXPlayer
    ) {
        guard let url = currentTrack?.url else { return }

        let started = autoMix.perform(plan.style, url: url, at: p.currentTime, bpm: bpm) { [weak self] in
            guard let self else { return }
            self.autoMixBusy = false
            guard self.tracks.indices.contains(next.index) else { return }
            self.orderPos = next.pos
            self.startTrack(at: next.index)
        }

        guard started else { return }
        autoMixBusy = true
        p.pause()   // the engine is playing the song's last seconds now
    }

    func togglePlay() { isPlaying ? pause() : resume() }

    func resume() {
        guard player != nil else {
            if let i = currentIndex ?? order.first { play(index: i) }
            return
        }
        player?.play()
        isPlaying = true
        // Replaying a finished queue counts as a new play.
        if !hasActivePlayback { resetScrobbleTracking() }
        hasActivePlayback = true
        startTimer()
        updateNowPlaying()
        publishLastFMNowPlaying()
        LyricsLiveActivityManager.shared.tick(
            title: currentTrack?.title,
            artist: currentTrack?.artist,
            time: player?.currentTime ?? 0,
            isPlaying: true
        )
    }

    func pause() {
        cancelAutoMix()
        player?.pause()
        isPlaying = false
        timer?.invalidate()
        updateNowPlaying()
        LyricsLiveActivityManager.shared.tick(
            title: currentTrack?.title,
            artist: currentTrack?.artist,
            time: player?.currentTime ?? 0,
            isPlaying: false
        )
    }

    func next() {
        cancelAutoMix()
        guard !order.isEmpty else {
            stopAtEnd()
            return
        }
        var pos = orderPos
        for _ in 0..<order.count {
            pos += 1
            if pos >= order.count {
                guard repeatMode == .all else {
                    stopAtEnd()
                    return
                }
                pos = 0
            }
            let index = order[pos]
            guard tracks.indices.contains(index) else { continue }
            let track = tracks[index]
            if !queueExcludedURLs.contains(trackKey(track.url)) {
                orderPos = pos
                startTrack(at: index)
                return
            }
        }
        stopAtEnd()
    }

    func previous() {
        cancelAutoMix()
        if (player?.currentTime ?? 0) > 3 {
            seek(to: 0)
            return
        }
        guard !order.isEmpty else { return }
        var pos = orderPos
        for _ in 0..<order.count {
            pos -= 1
            if pos < 0 {
                if repeatMode == .all { pos = order.count - 1 } else { pos = 0 }
            }
            let index = order[pos]
            guard tracks.indices.contains(index) else { continue }
            let track = tracks[index]
            if !queueExcludedURLs.contains(trackKey(track.url)) {
                orderPos = pos
                startTrack(at: index)
                return
            }
            if pos == 0 && repeatMode != .all { break }
        }
    }

    /// Playback position read straight from the audio player (smooth, unlike `currentTime`).
    /// While the vinyl is being scratched it follows the scratch playhead instead.
    var liveCurrentTime: TimeInterval {
        if isScratching, let engine = scratchEngine {
            return engine.currentSeconds
        }
        return player?.currentTime ?? currentTime
    }

    // MARK: Vinyl scratching
    //
    // While the record is held, normal playback pauses and MishScratchEngine plays the song
    // at whatever speed you spin the record: faster, slower, still, or backwards.

    private var scratchEngine: MishScratchEngine?
    private var scratchTimer: Timer?
    private var scratchResumesPlayback = false

    /// Returns false if the song couldn't be opened for scratching (nothing changes then).
    @discardableResult
    func beginScratch() -> Bool {
        guard let p = player, let url = currentTrack?.url else { return false }
        guard !isScratching else { return true }
        cancelAutoMix()

        let engine = MishScratchEngine()
        guard engine.begin(url: url, at: p.currentTime) else { return false }

        scratchResumesPlayback = isPlaying
        p.pause()
        if isPlaying {
            isPlaying = false
            timer?.invalidate()
        }

        scratchEngine = engine
        isScratching = true
        startScratchTimer()
        return true
    }

    /// Playback speed while scratching: 1 = normal, 2 = double, negative = backwards.
    func setScratchSpeed(_ speed: Double) {
        scratchEngine?.setSpeed(speed)
    }

    func endScratch() {
        guard isScratching else { return }

        scratchTimer?.invalidate()
        scratchTimer = nil

        let finalTime = scratchEngine?.end() ?? player?.currentTime ?? 0
        scratchEngine = nil

        if let p = player {
            p.currentTime = max(0, min(finalTime, max(0, p.duration - 0.3)))
            currentTime = p.currentTime
        }

        isScratching = false

        if scratchResumesPlayback {
            resume()
        } else {
            updateNowPlaying()
        }
        scratchResumesPlayback = false
    }

    private func startScratchTimer() {
        scratchTimer?.invalidate()

        let tick = Timer(timeInterval: 1.0 / 30.0, repeats: true) { [weak self] _ in
            guard let self, let engine = self.scratchEngine else { return }
            engine.recenterIfNeeded()
            self.currentTime = engine.currentSeconds
        }
        RunLoop.main.add(tick, forMode: .common)
        scratchTimer = tick
    }

    func seek(to time: TimeInterval) {
        guard let p = player else { return }
        cancelAutoMix()
        p.currentTime = max(0, min(time, p.duration))
        currentTime = p.currentTime
        updateNowPlaying()
        LyricsLiveActivityManager.shared.tick(
            title: currentTrack?.title,
            artist: currentTrack?.artist,
            time: p.currentTime,
            isPlaying: isPlaying
        )
    }

    func cycleRepeat() {
        switch repeatMode {
        case .off: repeatMode = .all
        case .all: repeatMode = .one
        case .one: repeatMode = .off
        }
    }

    private func stopAtEnd() {
        cancelAutoMix()
        player?.stop()
        player?.currentTime = 0
        isPlaying = false
        hasActivePlayback = false
        currentTime = 0
        timer?.invalidate()
        updateNowPlaying()
        LyricsLiveActivityManager.shared.stop()
    }

    private func startTimer() {
        timer?.invalidate()
        lastListenTick = Date()
        let tick = Timer(timeInterval: 0.1, repeats: true) { [weak self] _ in
            guard let self = self, let player = self.player else { return }
            self.currentTime = player.currentTime
            LyricsLiveActivityManager.shared.tick(
                title: self.currentTrack?.title,
                artist: self.currentTrack?.artist,
                time: player.currentTime,
                isPlaying: self.isPlaying
            )
            self.scrobbleTick()
            self.autoMixTick(player)
            guard self.player === player else { return }   // AutoMix just swapped songs
            guard self.isPlaying, let track = self.currentTrack else { return }
            let url = track.url
            let time = player.currentTime
            self.audioSampler.analyze(url: url, at: time) { [weak self] newSpectrum in
                guard let self = self, self.isPlaying, self.currentTrack?.url == url else { return }
                self.spectrum = newSpectrum
                self.beatDetector.process(
                    spectrum: newSpectrum,
                    at: time
                )
                self.estimatedBPM = self.beatDetector.bpm
                self.beatIntensity = self.beatDetector.beatIntensity
            }
        }
        // .common keeps it firing while you scroll.
        RunLoop.main.add(tick, forMode: .common)
        timer = tick
    }

    // A track finished by itself
    func fxPlayerDidFinishPlaying(_ player: MishFXPlayer, successfully flag: Bool) {
        DispatchQueue.main.async {
            guard flag else { return }
            if self.repeatMode == .one, let i = self.currentIndex {
                self.startTrack(at: i)
            } else {
                self.next()
            }
        }
    }

    // MARK: - Last.fm Now Playing
    private func publishLastFMNowPlaying() {
        guard isPlaying, let track = currentTrack else { return }
        let title = track.title
        let artist = track.artist
        let album = track.album
        let trackDuration = duration
        Task {
            await LastFMClient.updateNowPlaying(
                title: title,
                artist: artist,
                album: album,
                duration: trackDuration
            )
        }
    }

    // MARK: - Last.fm Scrobbling
    private func resetScrobbleTracking() {
        listenedTime = 0
        lastListenTick = Date()
        playStartedAt = Date()
        didScrobble = false
    }

    /// Last.fm rule: longer than 30s, and heard for half of it or 4 minutes.
    private func scrobbleTick() {
        let now = Date()
        defer { lastListenTick = now }
        guard isPlaying, let last = lastListenTick else { return }
        // Counts real listening time, so seeking ahead doesn't count.
        listenedTime += min(now.timeIntervalSince(last), 1)

        guard !didScrobble, let track = currentTrack,
              duration > 30, listenedTime >= min(duration / 2, 240),
              LastFMClient.isRealArtist(track.artist) else { return }
        didScrobble = true

        let scrobble = LastFMScrobble(
            artist: track.artist,
            title: track.title,
            album: track.album == "Unknown Album" ? "" : track.album,
            duration: Int(duration.rounded()),
            timestamp: Int(playStartedAt.timeIntervalSince1970))
        Task { await LastFMScrobbleQueue.shared.add(scrobble) }
    }

    // MARK: - Lock screen / Control Center info
    private func updateNowPlaying() {
        guard let t = currentTrack else {
            MPNowPlayingInfoCenter.default().nowPlayingInfo = nil
            return
        }
        var info: [String: Any] = [
            MPMediaItemPropertyTitle: t.title,
            MPMediaItemPropertyArtist: t.artist,
            MPMediaItemPropertyAlbumTitle: t.album,
            MPMediaItemPropertyPlaybackDuration: duration,
            MPNowPlayingInfoPropertyElapsedPlaybackTime: player?.currentTime ?? 0,
            MPNowPlayingInfoPropertyPlaybackRate: isPlaying ? playbackSpeed : 0.0
        ]
        if let image = t.artwork {
            info[MPMediaItemPropertyArtwork] = MPMediaItemArtwork(boundsSize: image.size) { _ in image }
            if #available(iOS 26.0, *) {
                if let animated = MishAnimatedArtworkStore.shared.nowPlayingArtwork(for: image) {
                    info[MPNowPlayingInfoProperty3x4AnimatedArtwork] = animated
                }
            }
        }
        MPNowPlayingInfoCenter.default().nowPlayingInfo = info
    }
}
