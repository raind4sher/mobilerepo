import SwiftUI
import UniformTypeIdentifiers
import AVFoundation
import UIKit

// MARK: - Colors from the CSS
extension Color {
    init(hex: UInt32, opacity: Double = 1) {
        self.init(.sRGB,
                  red: Double((hex >> 16) & 0xFF) / 255,
                  green: Double((hex >> 8) & 0xFF) / 255,
                  blue: Double(hex & 0xFF) / 255,
                  opacity: opacity)
    }

    // Follows the active theme's accent color.
    static var mishGreen: Color { MishPalette.accent }
    static let mishDim = Color(hex: 0x9294a1)
}


 // MARK: - Mish Aero Glass

extension Color {
    static let aeroSilver = Color(hex: 0xE9EDF2)
    static let aeroEdge = Color.white.opacity(0.62)
    static let aeroShadow = Color.black.opacity(0.24)
}

private struct MishGlassModifier: ViewModifier {
    var cornerRadius: CGFloat = 20
    var intensity: Double = 1

    func body(content: Content) -> some View {
        let shape = RoundedRectangle(
            cornerRadius: cornerRadius,
            style: .continuous
        )

        content
            .background {
                shape
                    .fill(.ultraThinMaterial)
                    .environment(\.colorScheme, .dark)
            }
            .background {
                shape.fill(
                    LinearGradient(
                        colors: [
                            Color.white.opacity(0.14 * intensity),
                            Color.white.opacity(0.035 * intensity),
                            Color.black.opacity(0.10 * intensity)
                        ],
                        startPoint: .topLeading,
                        endPoint: .bottomTrailing
                    )
                )
            }
            .overlay {
                shape.strokeBorder(
                    LinearGradient(
                        colors: [
                            .white.opacity(0.65 * intensity),
                            .white.opacity(0.12 * intensity),
                            .white.opacity(0.28 * intensity)
                        ],
                        startPoint: .topLeading,
                        endPoint: .bottomTrailing
                    ),
                    lineWidth: 1
                )
            }
            .overlay(alignment: .top) {
                shape
                    .fill(
                        LinearGradient(
                            colors: [
                                .white.opacity(0.15 * intensity),
                                .clear
                            ],
                            startPoint: .top,
                            endPoint: .center
                        )
                    )
                    .allowsHitTesting(false)
            }
            .shadow(
                color: .black.opacity(0.20 * intensity),
                radius: 12,
                x: 0,
                y: 6
            )
    }
}

private extension View {
    func mishGlass(
        cornerRadius: CGFloat = 20,
        intensity: Double = 1
    ) -> some View {
        modifier(
            MishGlassModifier(
                cornerRadius: cornerRadius,
                intensity: intensity
            )
        )
    }
}

/// Glossy, tactile controls inspired by classic media hardware.
private struct MishGlossyButtonStyle: ButtonStyle {
    var circular = true

    func makeBody(configuration: Configuration) -> some View {
        configuration.label
            .background {
                RoundedRectangle(
                    cornerRadius: circular ? 100 : 15,
                    style: .continuous
                )
                .fill(
                    LinearGradient(
                        colors: configuration.isPressed
                            ? [
                                Color(hex: 0xAEB3BC),
                                Color(hex: 0xE0E3E9)
                            ]
                            : [
                                Color.white,
                                Color(hex: 0xDDE1E8),
                                Color(hex: 0xAEB5C0)
                            ],
                        startPoint: .topLeading,
                        endPoint: .bottomTrailing
                    )
                )
            }
            .overlay {
                RoundedRectangle(
                    cornerRadius: circular ? 100 : 15,
                    style: .continuous
                )
                .strokeBorder(
                    Color.white.opacity(0.9),
                    lineWidth: 1
                )
            }
            .shadow(
                color: .black.opacity(configuration.isPressed ? 0.08 : 0.28),
                radius: configuration.isPressed ? 2 : 5,
                x: 0,
                y: configuration.isPressed ? 1 : 3
            )
            .scaleEffect(configuration.isPressed ? 0.94 : 1)
            .animation(
                .easeOut(duration: 0.12),
                value: configuration.isPressed
            )
    }
}


func formatTime(_ t: TimeInterval) -> String {
    let s = Int(t.isFinite ? max(0, t) : 0)
    return String(format: "%d:%02d", s / 60, s % 60)
}


enum MishTab { case library, playing, queue, lyrics, about }



private struct AlbumArtBackground: View {
    let artwork: UIImage?
    let blurRadius: Double
    let blurEnabled: Bool
    let theme: MishBaseTheme

    var body: some View {
        GeometryReader { geometry in
            ZStack {
                switch theme {
                case .smoked:
                    LinearGradient(
                        colors: [
                            Color(white: 0.17),
                            Color(white: 0.06)
                        ],
                        startPoint: .top,
                        endPoint: .bottom
                    )

                case .amoled:
                    Color.black

                case .clear:
                    LinearGradient(
                        colors: [
                            Color.mishGreen.opacity(0.3),
                            Color.blue.opacity(0.2),
                            Color.purple.opacity(0.3)
                        ],
                        startPoint: .topLeading,
                        endPoint: .bottomTrailing
                    )
                    .overlay(.ultraThinMaterial)
                }

                if theme != .amoled, let artwork {
                    Image(uiImage: artwork)
                        .resizable()
                        .scaledToFill()
                        .frame(
                            width: geometry.size.width,
                            height: geometry.size.height
                        )
                        .clipped()
                        .blur(radius: blurEnabled ? blurRadius : 0)
                        .overlay {
                            Color.black.opacity(
                                theme == .clear ? 0.28 : 0.48
                            )
                        }
                        .transition(.opacity)
                }
            }
            .frame(
                width: geometry.size.width,
                height: geometry.size.height
            )
            .clipped()
        }
        .ignoresSafeArea()
    }
}



// MARK: - Root
struct ContentView: View {
    @EnvironmentObject var player: PlayerModel
    @State private var tab: MishTab = .library
    @State private var showImporter = false
    @State private var importFolder = true
    @AppStorage("mishSpecialArtistModesEnabled")
    private var specialArtistModesEnabled = true
    @AppStorage("mishSmilePlusWallEnabled")
    private var smilePlusWallEnabled = true
    @AppStorage("mishAlbumBlurEnabled")
    private var albumBlurEnabled = true
    @AppStorage("mishAlbumBlurRadius")
    private var albumBlurRadius = 55.0
    @StateObject private var lyricsModel = LyricsModel()
    @StateObject private var downloadCenter = DownloadCenter()
    @State private var showDownloader = false
    @EnvironmentObject private var settings: MishSettings
    @EnvironmentObject private var themeStore: MishThemeStore
    @State private var showAppearanceSettings = false
    @State private var showThemeEditor = false
    @State private var showAudioFX = false
    

@State private var showBackgroundSettings = false
@State private var discordStarted = false
@State private var discordReady = false
private let discordTick = Timer.publish(every: 0.1, on: .main, in: .common).autoconnect()
@State private var lastSentAt = Date.distantPast
@State private var lastSentStartMs: UInt64 = 0
@State private var presenceTask: Task<Void, Never>?
@State private var discordArtTrackId: String?
@State private var discordArtURL: String?

    private var isDoItTrack: Bool {
        guard specialArtistModesEnabled,
              let track = player.currentTrack else {
            return false
        }

        return track.title.trimmingCharacters(
            in: .whitespacesAndNewlines
        ).localizedCaseInsensitiveCompare("Do It") == .orderedSame
        && track.artist.trimmingCharacters(
            in: .whitespacesAndNewlines
        ).localizedCaseInsensitiveCompare("underscores") == .orderedSame
    }

    private var specialMode: Bool {
        specialArtistModesEnabled && player.isUnderscoresMode
    }

    /// True on the Playing tab when the full-screen art layout is active.
    /// The art then starts at the very top of the screen, under the clock and
    /// the mish bar, and the bar floats on top of the art.
    private var playingFullBleed: Bool {
        guard tab == .playing,
              !player.tracks.isEmpty,
              let track = player.currentTrack,
              track.artwork != nil,
              !player.isUnderscoresMode,
              !(smilePlusWallEnabled && player.isSmilePlusMode),
              !(specialArtistModesEnabled && player.isJaneRemoverMode),
              !isBeautySleepTrack,
              !isDoItTrack,
              settings.baseTheme != .amoled,
              themeStore.activeTheme.backgroundImageFilename == nil,
              settings.layout == .classic else {
            return false
        }
        return true
    }

    private static var underscoresBackground: UIImage? {
        guard let url = Bundle.main.url(
            forResource: "IMG_0451",
            withExtension: "jpg"
        ) else {
            return nil
        }
        return UIImage(contentsOfFile: url.path)
    }
    
    private static var janeRemoverBackground: UIImage? {
    guard let url = Bundle.main.url(
        forResource: "IMG_0465",
        withExtension: "jpg",
    ) else {
        return nil
    }

    return UIImage(contentsOfFile: url.path)
}

    private var isBeautySleepTrack: Bool {
    guard specialArtistModesEnabled,
          let track = player.currentTrack else {
        return false
    }

    return track.title.trimmingCharacters(
        in: .whitespacesAndNewlines
    ).localizedCaseInsensitiveCompare("Beauty Sleep") == .orderedSame
    && track.artist.trimmingCharacters(
        in: .whitespacesAndNewlines
    ).localizedCaseInsensitiveCompare("Jane Remover") == .orderedSame
}

    /// Normal background: the active custom theme (its blur replaces the album-art blur when "override" is on).
    private var standardBackground: some View {
        MishThemedBackground(
            artwork: player.currentTrack?.artwork,
            fallbackTheme: settings.baseTheme,
            albumBlurEnabled: albumBlurEnabled,
            albumBlurRadius: albumBlurRadius
        )
    }

    private var mainColor: Color {
        specialMode ? Color.black : MishPalette.main
    }

    private var importTypes: [UTType] {
        importFolder
            ? [.folder]
            : [.audio, UTType(filenameExtension: "flac")].compactMap { $0 }
    }

    var body: some View {
        ZStack {
            if smilePlusWallEnabled && player.isSmilePlusMode {
                SmilePlusAlbumWall(
                    artwork: player.currentTrack?.artwork,
                    bpm: player.estimatedBPM,
                    beatIntensity: player.beatIntensity
                )
        
            } else if isBeautySleepTrack {
                BeautySleepVideoBackground()
                    .ignoresSafeArea()
        
                Color.black.opacity(0.20)
                    .ignoresSafeArea()
        
            } else if isDoItTrack {
                standardBackground
            } else if specialMode {
                GeometryReader { geometry in
                    if let image = Self.underscoresBackground {
                        Image(uiImage: image)
                            .resizable()
                            .aspectRatio(contentMode: .fill)
                            .frame(
                                width: geometry.size.width,
                                height: geometry.size.height
                            )
                            .clipped()
                    } else {
                        Color.white
                    }
                }
                .ignoresSafeArea()
        
                Color.white.opacity(0.16)
                    .ignoresSafeArea()
        
            } else if specialArtistModesEnabled && player.isJaneRemoverMode {
                GeometryReader { geometry in
                    if let image = Self.janeRemoverBackground {
                        Image(uiImage: image)
                            .resizable()
                            .aspectRatio(contentMode: .fill)
                            .frame(
                                width: geometry.size.width,
                                height: geometry.size.height
                            )
                            .clipped()
                    } else {
                        Color(hex: 0x101014)
                    }
                }
                .ignoresSafeArea()
        
                Color.black.opacity(0.20)
                    .ignoresSafeArea()
        
            } else if settings.baseTheme != .amoled,
                      let art = player.currentTrack?.artwork,
                      themeStore.activeTheme.backgroundImageFilename == nil {
                MishStaticArtworkBackground(artwork: art)
            } else {
                standardBackground
            }

                
                
            VStack(spacing: 0) {
                if !playingFullBleed {
                    topBar
                }

                
                ZStack {
                    if player.tracks.isEmpty {
                        emptyState
                            .transition(.opacity)
                
                    } else {
                        Group {
                            switch tab {
                            case .playing:
                                NowPlayingView(onShowLyrics: {
                                    withAnimation(.easeInOut(duration: 0.28)) {
                                        tab = .lyrics
                                    }
                                }, onShowQueue: {
                                    withAnimation(.easeInOut(duration: 0.28)) {
                                        tab = .queue
                                    }
                                }, onShowAudioFX: {
                                    showAudioFX = true
                                })
                                .environmentObject(lyricsModel)
                
                            case .library:
                                libraryList
                
                            case .queue:
                                queueList
                
                            case .lyrics:
                                LyricsView()
                                    .environmentObject(lyricsModel)
                
                            case .about:
                                AboutView()
                            }
                        }
                        .id(tab)
                        .transition(
                            .asymmetric(
                                insertion: .move(edge: .trailing)
                                    .combined(with: .opacity),
                                removal: .move(edge: .leading)
                                    .combined(with: .opacity)
                            )
                        )
                    }
                }
                .frame(maxWidth: .infinity, maxHeight: .infinity)
                .clipped()
                .animation(
                    .spring(response: 0.34, dampingFraction: 0.88),
                    value: tab
                )
                .ignoresSafeArea(edges: playingFullBleed ? .top : [])
                bottomNav
            }
            .foregroundStyle(mainColor)
            .overlay(alignment: .top) {
                if playingFullBleed {
                    topBar
                }
            }
            .id(themeStore.paletteRevision)
        }
        .preferredColorScheme(specialMode ? .light : .dark)
        .animation(.easeInOut(duration: 0.22), value: specialMode)

        // Music file/folder importer
        .sheet(isPresented: $showImporter) {
            DocumentPicker(
                types: importTypes,
                allowsMultiple: !importFolder,
                asCopy: !importFolder,
                onPick: { urls in
                    showImporter = false
                    if importFolder {
                        player.addRoots(urls)
                    } else {
                        player.importCopies(urls)
                    }
                },
                onCancel: { showImporter = false }
            )
            .ignoresSafeArea()
        }

        .sheet(isPresented: $showBackgroundSettings) {
            BackgroundSettingsView()
        }
        .sheet(isPresented: $showAppearanceSettings) {
            AppearanceSettingsView()
                .environmentObject(settings)
        }
        .sheet(isPresented: $showAudioFX) {
            MishAudioFXView()
                .environmentObject(player)
        }
        .sheet(isPresented: $showThemeEditor) {
            MishThemeEditorView()
                .environmentObject(themeStore)
        }
        .sheet(isPresented: $showDownloader) {
            DownloadView(center: downloadCenter)
                .environmentObject(player)
        }
        .task(id: player.currentTrack?.url) {
            guard let track = player.currentTrack else {
                lyricsModel.clear()
                return
            }

            await lyricsModel.load(
                artist: track.artist,
                title: track.title
            )
        }
        .onReceive(discordTick) { _ in
            guard discordStarted else { return }
            DiscordBridge.tick()

            let ready = DiscordBridge.isReady()
            if ready != discordReady {
                discordReady = ready
                if ready { updateDiscordPresence() }
            }

            resyncIfSeeked()
        }
        .onChange(of: player.currentTrack?.url) { _, _ in updateDiscordPresence() }
        .onChange(of: player.isPlaying) { _, _ in updateDiscordPresence() }
        .onChange(of: player.duration) { _, _ in updateDiscordPresence() }
        .onAppear {
            if DiscordBridge.hasSavedLogin() { startDiscord() }
        }
    }
    
    // MARK: Discord Rich Presence
    private func startDiscord() {
        guard !discordStarted else { return }
        discordStarted = true
        DiscordBridge.start()
    }
    
    private func updateDiscordPresence() {
        guard discordStarted, discordReady else { return }
        presenceTask?.cancel()
    
        guard let track = player.currentTrack, player.isPlaying else {
            DiscordBridge.clear()
            lastSentStartMs = 0
            return
        }
    
        let trackKey = track.url.absoluteString
        let haveArt = discordArtTrackId == trackKey
        // Send right away so Discord shows the song even while the cover uploads.
        sendPresence(track, art: haveArt ? discordArtURL : nil)
        if haveArt { return }
    
        presenceTask = Task {
            // let duration/currentTime settle, and swallow bursts of updates
            try? await Task.sleep(nanoseconds: 400_000_000)
            if Task.isCancelled { return }
    
            let art = await DiscordArtworkCache.shared.url(
                artist: track.artist, album: track.album,
                title: track.title, artwork: track.artwork)
            if Task.isCancelled { return }
            await MainActor.run {
                if player.currentTrack?.url == track.url {
                    discordArtTrackId = trackKey
                    discordArtURL = art
                }
                guard player.currentTrack?.url == track.url, player.isPlaying else { return }
                sendPresence(track, art: art)
            }
        }
    }
    
    private func sendPresence(_ track: Track, art: String?) {
        guard player.isPlaying, player.duration > 0 else { return }
        let nowMs = UInt64(Date().timeIntervalSince1970 * 1000)
        let startMs = nowMs - UInt64(max(0, player.currentTime) * 1000)
        let endMs = startMs + UInt64(player.duration * 1000)
    
        DiscordBridge.nowPlaying(track.title,
                                 artist: track.artist,
                                 album: track.album,
                                 artworkURL: art,
                                 startMs: startMs,
                                 endMs: endMs)
        lastSentStartMs = startMs
        lastSentAt = Date()
    }
    
    // call every tick: if you scrubbed the seek bar, re-sync the timer
    private func resyncIfSeeked() {
        guard discordReady, player.isPlaying, lastSentStartMs > 0,
              Date().timeIntervalSince(lastSentAt) > 5 else { return }
        let nowMs = Double(UInt64(Date().timeIntervalSince1970 * 1000))
        let expected = (nowMs - Double(lastSentStartMs)) / 1000
        if abs(expected - player.currentTime) > 2 { updateDiscordPresence() }
    }
    // MARK: Top bar
    private var topBar: some View {
        HStack {
            Menu {
                Button("Add music folder…") {
                    importFolder = true
                    showImporter = true
                }

                Button("Add music files…") {
                    importFolder = false
                    showImporter = true
                }
                Button {
                    showDownloader = true
                } label: {
                    Label("Download audio…", systemImage: "arrow.down.circle")
                }
                Button {
                    showAppearanceSettings = true
                } label: {
                    Label("Appearance", systemImage: "paintpalette")
                }
                Button {
                    showAudioFX = true
                } label: {
                    Label("Audio FX", systemImage: "slider.vertical.3")
                }
                Button {
                    if discordStarted {
                        DiscordBridge.signOut()
                        discordStarted = false
                        discordReady = false
                    } else {
                        startDiscord()
                    }
                } label: {
                    Label(discordStarted ? "Disconnect Discord" : "Connect Discord",
                          systemImage: "link")
                }
            } label: {
                Image(systemName: "line.3.horizontal")
                    .font(.system(size: 20, weight: .medium))
                    .frame(width: 44, height: 44)
            }
            .tint(mainColor)
            .frame(width: 88, alignment: .leading) // balances the two icons on the right

            Spacer()

            Text("mish")
                .font(.custom("delagothicone-regular", size: 20))
                .foregroundStyle(mainColor)

            Spacer()

            HStack(spacing: 0) {
                Button {
                    showThemeEditor = true
                } label: {
                    Image(systemName: "paintbrush.fill")
                        .font(.system(size: 18, weight: .medium))
                        .frame(width: 44, height: 44)
                }
                .buttonStyle(.plain)
                .accessibilityLabel("Theme Studio")

                Button {
                    showBackgroundSettings = true
                } label: {
                    Image(systemName: "slider.horizontal.3")
                        .font(.system(size: 18, weight: .medium))
                        .frame(width: 44, height: 44)
                }
                .buttonStyle(.plain)
                .accessibilityLabel("Background Settings")
            }
                    }
                    .foregroundColor(mainColor)
                    .padding(.horizontal, 12)
                }

    // MARK: Bottom nav
    
    private var bottomNav: some View {
        HStack(spacing: 2) {
            navItem("Library", icon: "music.note.list", for: .library)
            navItem("Playing", icon: "music.note", for: .playing)
            navItem("Queue", icon: "list.bullet", for: .queue)
            navItem("Lyrics", icon: "text.quote", for: .lyrics)
            navItem("About", icon: "info.circle", for: .about)
        }
        .padding(.horizontal, 10)
        .padding(.top, 6)
        .padding(.bottom, 4)
    }
    

    private func navItem(
        _ title: String,
        icon: String,
        for target: MishTab
    ) -> some View {
            Button {
                withAnimation(.spring(response: 0.30, dampingFraction: 0.78)) {
                    tab = target
                }
            } label: {
                VStack(spacing: 4) {
                    Image(systemName: icon)
                        .font(.system(size: 18, weight: tab == target ? .semibold : .regular))
            
                    Text(title)
                        .font(.system(size: 9, weight: tab == target ? .semibold : .medium))
                }
                .frame(maxWidth: .infinity, minHeight: 46)
                .foregroundStyle(
                    tab == target
                        ? (specialMode ? Color.black : Color.white)
                        : (specialMode
                            ? Color.black.opacity(0.55)
                            : Color.white.opacity(0.58))
                )
            }
            .buttonStyle(.plain)
        }

    // MARK: Library / Queue lists
    private var libraryList: some View {
        MishLibraryView()
    }
    private var queueList: some View {
        TrackList(
            tracks: player.queue,
            onSelect: { track in
                if let i = player.tracks.firstIndex(of: track) {
                    player.play(index: i)
                }
            },
            onRemove: { track in
                player.removeFromQueue(track)
            },
            removeLabel: "Remove from Queue"
        )
    }

    private var emptyState: some View {
        VStack(spacing: 14) {
            Image(systemName: "music.note.house")
                .font(.system(size: 44))
                .foregroundColor(.mishDim)

            Text("No music yet")
                .font(.system(size: 18, weight: .semibold))

            Text(
                "Add a folder from the menu, or copy files into the mish folder in the Files app."
            )
            .font(.system(size: 12))
            .foregroundColor(
                specialMode
                    ? Color.black.opacity(0.62)
                    : .mishDim
            )
            .multilineTextAlignment(.center)

            Button {
                importFolder = true
                showImporter = true
            } label: {
                Text("Add music folder")
                    .font(.system(size: 14, weight: .bold))
                    .padding(.horizontal, 22)
                    .padding(.vertical, 12)
                    .background(
                        Capsule().fill(Color.mishGreen)
                    )
                    .foregroundColor(Color(hex: 0x121812))
            }
        }
        .padding(30)
    }
}

// MARK: - Now playing screen
private extension View {
    /// Outline-like shadow so white text stays readable on top of album art.
    func mishOnArtText() -> some View {
        self
            .shadow(color: .black.opacity(0.95), radius: 1, x: 0, y: 1)
            .shadow(color: .black.opacity(0.7), radius: 5, x: 0, y: 2)
    }
}

struct NowPlayingView: View {
    @EnvironmentObject var player: PlayerModel
    @EnvironmentObject var lyricsModel: LyricsModel
    var onShowLyrics: () -> Void = {}
    var onShowQueue: () -> Void = {}
    var onShowAudioFX: () -> Void = {}
    @State private var liked = false
    @State private var scrubbing = false
    @EnvironmentObject private var settings: MishSettings
    @EnvironmentObject private var themeStore: MishThemeStore
    @State private var scrubValue: Double = 0
    @State private var frozenSpectrum: [Float]? = nil
    @State private var vinylRotation: Double = 0
    
    private let waveformBarCount = 72

    private var specialMode: Bool { player.isUnderscoresMode }
        @AppStorage("mishSpecialArtistModesEnabled")
    private var specialArtistModesEnabled = true
    @AppStorage("mishSmilePlusWallEnabled")
    private var smilePlusWallEnabled = true
    private var isDoItTrack: Bool {
        guard specialArtistModesEnabled,
              let track = player.currentTrack else {
            return false
        }

        return track.title.trimmingCharacters(
            in: .whitespacesAndNewlines
        ).localizedCaseInsensitiveCompare("Do It") == .orderedSame
        && track.artist.trimmingCharacters(
            in: .whitespacesAndNewlines
        ).localizedCaseInsensitiveCompare("underscores") == .orderedSame
    }
    private var isBeautySleepTrack: Bool {
        guard specialArtistModesEnabled,
              let track = player.currentTrack else {
            return false
        }

        return track.title.trimmingCharacters(
            in: .whitespacesAndNewlines
        ).localizedCaseInsensitiveCompare("Beauty Sleep") == .orderedSame
        && track.artist.trimmingCharacters(
            in: .whitespacesAndNewlines
        ).localizedCaseInsensitiveCompare("Jane Remover") == .orderedSame
    }
    private var mainText: Color { specialMode ? .black : MishPalette.main }
    private var secondaryText: Color { specialMode ? Color.black.opacity(0.62) : Color(hex: 0xa7a8b3) }
    /// Same conditions as the full-screen album art background in ContentView:
    /// when true, the Playing tab sits directly on the edge-to-edge art (no card).
    private var edgeToEdgeArt: Bool {
        guard let track = player.currentTrack,
              track.artwork != nil,
              !specialMode,
              !(smilePlusWallEnabled && player.isSmilePlusMode),
              !(specialArtistModesEnabled && player.isJaneRemoverMode),
              !isBeautySleepTrack,
              !isDoItTrack,
              settings.baseTheme != .amoled,
              themeStore.activeTheme.backgroundImageFilename == nil else {
            return false
        }
        return true
    }
    private var progressTrack: Color { specialMode ? Color.black.opacity(0.22) : Color(hex: 0x454650) }
    private var progressFill: Color { specialMode ? .black : Color(hex: 0xf5f5f7) }
    private var displayTime: Double { scrubbing ? scrubValue : player.currentTime }
    private var progress: Double {
        player.duration > 0 ? min(max(displayTime / player.duration, 0), 1) : 0
    }
    
    /// Full-screen Apple Music style layout: static art at the top, controls
    /// below, and the lyrics in the middle where you can see them.
    private var appleMusicLayout: Bool {
        edgeToEdgeArt && settings.layout == .classic
    }

    var body: some View {
        GeometryReader { geometry in
            Group {
                if appleMusicLayout {
                    appleMusicPlayer
                } else {
                    HStack(spacing: 10) {
                        ScrollView(showsIndicators: false) {
                            VStack(
                                spacing: settings.layout == .minimal ? 12 : 18
                            ) {
                                switch settings.layout {
                                case .classic:
                                    if !edgeToEdgeArt {
                                        artwork
                                    }
            
                                    trackInfo
            
                                case .vinyl:
                                    vinylArtwork
            
                                    trackInfo
            
                                case .minimal:
                                    minimalHeader
                                }
                                seekBar
                                controls
                                audioFXRow
                                lyricsPreview
                                upNext
                            }
                            .padding(.horizontal, 12)
                            .padding(.top, 6)
                            .padding(.bottom, 12)
                        }
                        .frame(maxWidth: .infinity, maxHeight: .infinity)
                    }
                    .frame(maxWidth: .infinity, maxHeight: .infinity)
                }
            }
            .foregroundStyle(appleMusicLayout ? Color.white : mainText)
        }
        .animation(.easeInOut(duration: 0.3), value: specialMode)
        .animation(.easeInOut(duration: 0.3), value: appleMusicLayout)
        .animation(.easeInOut(duration: 0.3), value: settings.layout)
        .animation(.easeInOut(duration: 0.3), value: settings.baseTheme)
    }

    private var appleMusicPlayer: some View {
        GeometryReader { geo in
            ScrollView(showsIndicators: false) {
                VStack(alignment: .leading, spacing: 0) {
                    ZStack(alignment: .bottomLeading) {
                        appleMusicArtwork(
                            height: max(geo.size.height * 0.54 - 34, 240)
                        )
                        appleMusicLyricLine
                            .padding(.horizontal, 24)
                            .padding(.bottom, 30)
                    }
                    .padding(.top, 34)

                    VStack(alignment: .leading, spacing: 0) {
                        appleMusicTitleRow
                            .padding(.top, 8)

                        Text(subtitle)
                            .font(.system(size: 13))
                            .foregroundStyle(secondaryText)
                            .lineLimit(1)
                            .padding(.top, 4)

                        seekBar
                            .padding(.top, 18)

                        controls
                            .padding(.top, 22)

                        audioFXRow
                            .padding(.top, 12)

                        appleMusicUpNext
                            .padding(.top, 14)
                    }
                    .padding(.horizontal, 22)
                    .padding(.bottom, 8)
                }
            }
            .frame(maxWidth: .infinity, maxHeight: .infinity)
        }
    }

    /// Static album art that fills the top of the screen, edge to edge, and
    /// fades into the blurred gradient below.
    @ViewBuilder
    private func appleMusicArtwork(height: CGFloat) -> some View {
        if let image = player.currentTrack?.artwork {
            Color.clear
                .frame(maxWidth: .infinity)
                .frame(height: height)
                .overlay {
                    Image(uiImage: image)
                        .resizable()
                        .scaledToFill()
                }
                .clipped()
                .overlay(alignment: .bottom) {
                    LinearGradient(
                        colors: [
                            Color.black.opacity(0),
                            Color.black.opacity(0.55)
                        ],
                        startPoint: .top,
                        endPoint: .bottom
                    )
                    .frame(height: height * 0.45)
                    .allowsHitTesting(false)
                }
                .mask {
                    LinearGradient(
                        stops: [
                            .init(color: .white, location: 0.0),
                            .init(color: .white, location: 0.6),
                            .init(color: .white.opacity(0.55), location: 0.82),
                            .init(color: .clear, location: 1.0)
                        ],
                        startPoint: .top,
                        endPoint: .bottom
                    )
                }
        }
    }

    /// Current synced line, sitting over the lower part of the art.
    /// Tap it to open the full Lyrics tab.
    private var appleMusicLyricLine: some View {
        Button(action: onShowLyrics) {
            Text(appleMusicLyricText)
                .font(.system(size: 17, weight: .bold))
                .foregroundStyle(.white)
                .lineLimit(1)
                .minimumScaleFactor(0.7)
                .contentTransition(.opacity)
                .animation(.easeInOut(duration: 0.2), value: syncedLyricIndex)
                .mishOnArtText()
                .frame(maxWidth: .infinity, alignment: .leading)
                .frame(minHeight: 24, alignment: .leading)
                .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .accessibilityHint("Opens full lyrics")
    }

    private var appleMusicLyricText: String {
        if let line = currentSyncedLine { return line }
        if let lyrics = lyricsModel.lyrics {
            let firstLine = lyrics
                .split(whereSeparator: { $0.isNewline })
                .map { $0.trimmingCharacters(in: .whitespaces) }
                .first { !$0.isEmpty }
            return firstLine ?? ""
        }
        return lyricsModel.isLoading ? "Finding lyrics…" : ""
    }

    /// One-line "UP NEXT:" row between the controls and the bottom nav.
    @ViewBuilder
    private var appleMusicUpNext: some View {
        if let next = player.upNext.first {
            HStack(spacing: 10) {
                Text("UP NEXT:")
                    .font(.system(size: 11, weight: .semibold))
                    .tracking(0.3)
                    .foregroundStyle(Color.white.opacity(0.72))
                    .fixedSize()

                Button {
                    if let i = player.tracks.firstIndex(of: next) {
                        player.play(index: i)
                    }
                } label: {
                    HStack(spacing: 10) {
                        Group {
                            if let art = next.artwork {
                                Image(uiImage: art)
                                    .resizable()
                                    .scaledToFill()
                            } else {
                                Color.white.opacity(0.12)
                            }
                        }
                        .frame(width: 34, height: 34)
                        .clipShape(
                            RoundedRectangle(cornerRadius: 6, style: .continuous)
                        )

                        (
                            Text(next.title)
                                .font(.system(size: 13, weight: .semibold))
                                .foregroundStyle(Color.white)
                            + Text(" · " + next.artist)
                                .font(.system(size: 13))
                                .foregroundStyle(Color.white.opacity(0.6))
                        )
                        .lineLimit(1)

                        Spacer(minLength: 6)

                        if next.duration > 0 {
                            Text(formatTime(next.duration))
                                .font(.system(size: 12, weight: .medium))
                                .foregroundStyle(Color.white.opacity(0.55))
                        }
                    }
                    .contentShape(Rectangle())
                }
                .buttonStyle(.plain)

                Menu {
                    ForEach(player.upNext.prefix(6)) { t in
                        Button {
                            if let i = player.tracks.firstIndex(of: t) {
                                player.play(index: i)
                            }
                        } label: {
                            Text("\(t.title) — \(t.artist)")
                        }
                    }
                    Divider()
                    Button {
                        onShowQueue()
                    } label: {
                        Label("Open queue", systemImage: "list.bullet")
                    }
                } label: {
                    Image(systemName: "ellipsis")
                        .font(.system(size: 15, weight: .bold))
                        .foregroundStyle(Color.white.opacity(0.8))
                        .frame(width: 28, height: 34)
                }
                .accessibilityLabel("Up next options")
            }
            .padding(.vertical, 4)
        }
    }

    /// Title on the left, heart and "..." on the right, like the mockup.
    private var appleMusicTitleRow: some View {
        HStack(alignment: .center, spacing: 8) {
            Text(player.currentTrack?.title ?? "Nothing playing")
                .font(.system(size: 25, weight: .bold))
                .foregroundStyle(.white)
                .lineLimit(2)
                .minimumScaleFactor(0.8)
                .fixedSize(horizontal: false, vertical: true)
                .multilineTextAlignment(.leading)

            Spacer(minLength: 4)

            Button { liked.toggle() } label: {
                Image(systemName: liked ? "heart.fill" : "heart")
                    .font(.system(size: 20, weight: .medium))
                    .foregroundStyle(liked ? Color.mishGreen : Color.white.opacity(0.9))
                    .frame(width: 40, height: 40)
            }
            .buttonStyle(.plain)
            .accessibilityLabel(liked ? "Unlike" : "Like")

            Menu {
                Button {
                    onShowLyrics()
                } label: {
                    Label("Open lyrics", systemImage: "text.quote")
                }
                Button {
                    onShowQueue()
                } label: {
                    Label("Open queue", systemImage: "list.bullet")
                }
            } label: {
                Image(systemName: "ellipsis")
                    .font(.system(size: 18, weight: .bold))
                    .foregroundStyle(.white)
                    .frame(width: 40, height: 40)
                    .background(Circle().fill(Color.white.opacity(0.16)))
            }
            .accessibilityLabel("More")
        }
    }

    
    private var vinylArtwork: some View {
        MishTurntableView()
    }

    private var minimalHeader: some View {
        HStack(spacing: 14) {
            Group {
                if let image = player.currentTrack?.artwork {
                    Image(uiImage: image)
                        .resizable()
                        .scaledToFill()
                } else {
                    RoundedRectangle(cornerRadius: 10)
                        .fill(Color.white.opacity(0.08))
                        .overlay {
                            Image(systemName: "music.note")
                                .font(.title2)
                                .foregroundStyle(Color.mishGreen)
                        }
                }
            }
            .frame(width: 68, height: 68)
            .clipShape(RoundedRectangle(cornerRadius: 10))
    
            VStack(alignment: .leading, spacing: 5) {
                Text(player.currentTrack?.title ?? "Nothing playing")
                    .font(.system(size: 18, weight: .semibold))
                    .lineLimit(2)
    
                Text(subtitle)
                    .font(.system(size: 12))
                    .foregroundStyle(secondaryText)
                    .lineLimit(2)
    
                HStack(spacing: 5) {
                    Circle()
                        .fill(player.isPlaying ? Color.mishGreen : secondaryText)
                        .frame(width: 6, height: 6)
    
                    Text(player.isPlaying ? "PLAYING" : "PAUSED")
                        .font(.system(size: 9, weight: .bold))
                        .tracking(1.4)
                        .foregroundStyle(secondaryText)
                }
            }
    
            Spacer(minLength: 0)
    
            Button {
                liked.toggle()
            } label: {
                Image(systemName: liked ? "heart.fill" : "heart")
                    .font(.system(size: 20))
                    .foregroundStyle(
                        liked ? Color.mishGreen : mainText.opacity(0.8)
                    )
            }
            .buttonStyle(.plain)
        }
        .padding(.vertical, 8)
    }
    

    
    private var artwork: some View {
        Color.clear
            .aspectRatio(1, contentMode: .fit)
            .frame(maxHeight: 330)
            .overlay {
                Group {
                    if isDoItTrack {
                        DoItVideoArtwork(
                            songTime: player.currentTime,
                            isPlaying: player.isPlaying
                        )
                    } else if let image = player.currentTrack?.artwork {
                        Image(uiImage: image)
                            .resizable()
                            .scaledToFill()
                    } else {
                        ZStack {
                            LinearGradient(
                                colors: [
                                    Color(hex: 0x38393D),
                                    Color(hex: 0x242528),
                                    Color(hex: 0x303135)
                                ],
                                startPoint: .topLeading,
                                endPoint: .bottomTrailing
                            )

                            Circle()
                                .stroke(
                                    Color.white.opacity(0.07),
                                    lineWidth: 1
                                )
                                .padding(40)

                            Text("mish")
                                .font(
                                    .custom(
                                        "delagothicone-regular",
                                        size: 42
                                    )
                                )
                                .foregroundStyle(Color(hex: 0xD4D4D8))
                        }
                    }
                }
                .frame(maxWidth: .infinity, maxHeight: .infinity)
                .clipped()
            }
            .clipShape(
                RoundedRectangle(
                    cornerRadius: 19,
                    style: .continuous
                )
            )
            .overlay {
                RoundedRectangle(
                    cornerRadius: 19,
                    style: .continuous
                )
                .strokeBorder(
                    LinearGradient(
                        colors: [
                            .white.opacity(0.65),
                            .white.opacity(0.08),
                            .white.opacity(0.22)
                        ],
                        startPoint: .topLeading,
                        endPoint: .bottomTrailing
                    ),
                    lineWidth: 1
                )
                .allowsHitTesting(false)
            }
            .overlay(alignment: .top) {
                RoundedRectangle(
                    cornerRadius: 19,
                    style: .continuous
                )
                .fill(
                    LinearGradient(
                        colors: [
                            .white.opacity(0.14),
                            .clear
                        ],
                        startPoint: .top,
                        endPoint: .center
                    )
                )
                .allowsHitTesting(false)
            }
            .shadow(
                color: Color.black.opacity(0.4),
                radius: 20,
                y: 18
            )
    }


    private var trackInfo: some View {
        HStack(alignment: .center, spacing: 8) {
            VStack(alignment: .leading, spacing: 5) {
                Text(player.currentTrack?.title ?? "Nothing playing")
                    .font(.system(size: 22, weight: .semibold)).lineLimit(2)
                Text(subtitle).font(.system(size: 12)).foregroundColor(secondaryText).lineLimit(1)
            }
            Spacer(minLength: 0)
            Button { liked.toggle() } label: {
                Image(systemName: liked ? "heart.fill" : "heart")
                    .font(.system(size: 24))
                    .foregroundColor(liked ? .mishGreen : mainText.opacity(0.85))
                    .frame(width: 44, height: 44)
            }
            .buttonStyle(.plain)
        }
        .frame(maxWidth: .infinity, alignment: .leading)
    }

    private var subtitle: String {
        guard let t = player.currentTrack else { return "Pick a song from Library" }
        let album = t.album == "Unknown Album" ? "" : " · " + t.album
        return t.artist + album
    }
    
    
    private var syncedLyricIndex: Int? {
        lyricsModel.syncedLines.lastIndex { $0.time <= player.currentTime }
    }

    private var currentSyncedLine: String? {
        guard let index = syncedLyricIndex,
              lyricsModel.syncedLines.indices.contains(index) else { return nil }
        let text = lyricsModel.syncedLines[index].text
            .trimmingCharacters(in: .whitespacesAndNewlines)
        return text.isEmpty ? "♪" : text
    }

    private var nextSyncedLine: String? {
        let start = (syncedLyricIndex ?? -1) + 1
        guard start < lyricsModel.syncedLines.count else { return nil }
        for i in start..<lyricsModel.syncedLines.count {
            let text = lyricsModel.syncedLines[i].text
                .trimmingCharacters(in: .whitespacesAndNewlines)
            if !text.isEmpty { return text }
        }
        return nil
    }

    private var lyricsPreview: some View {
        Group {
            if edgeToEdgeArt {
                lyricsPreviewOnArt
            } else {
                lyricsPreviewPanel
            }
        }
    }

    private var lyricsHeader: some View {
        HStack {
            Text("LYRICS")
                .font(.system(size: 10, weight: .heavy))
                .tracking(2)

            Spacer()

            Button(action: onShowLyrics) {
                Label(
                    "View all",
                    systemImage: "arrow.up.right"
                )
                .font(.system(size: 11, weight: .medium))
            }
            .buttonStyle(.plain)
        }
    }

    @ViewBuilder
    private var lyricsBody: some View {
        if !lyricsModel.syncedLines.isEmpty {
            VStack(alignment: .leading, spacing: 4) {
                Text(currentSyncedLine ?? "♪")
                    .font(.system(size: 15, weight: .bold))
                    .lineLimit(2)
                    .minimumScaleFactor(0.85)
                    .contentTransition(.opacity)

                if let next = nextSyncedLine {
                    Text(next)
                        .font(.system(size: 13, weight: .medium))
                        .opacity(0.78)
                        .lineLimit(1)
                }
            }
            .frame(maxWidth: .infinity, alignment: .leading)
            .animation(.easeInOut(duration: 0.2), value: syncedLyricIndex)
        } else if let lyrics = lyricsModel.lyrics {
            Text(lyrics)
                .font(.system(size: 13, weight: .medium))
                .lineSpacing(4)
                .lineLimit(3)
                .frame(maxWidth: .infinity, alignment: .leading)
        } else if lyricsModel.isLoading {
            ProgressView("Finding lyrics…")
                .font(.system(size: 12))
                .opacity(0.85)
        } else {
            Text(lyricsModel.errorMessage ?? "Lyrics will appear here.")
                .font(.system(size: 12))
                .opacity(0.75)
        }
    }

    /// Small white text straight on the album art, no panel. Uses layered shadows
    /// so the lines stay readable over bright parts of the cover.
    private var lyricsPreviewOnArt: some View {
        VStack(alignment: .leading, spacing: 8) {
            lyricsHeader
            lyricsBody
        }
        .foregroundStyle(.white)
        .mishOnArtText()
        .padding(.horizontal, 4)
        .frame(maxWidth: .infinity, alignment: .leading)
    }

    /// Dark glass panel, used only when the Playing tab is not sitting on the full-screen art.
    private var lyricsPreviewPanel: some View {
        VStack(alignment: .leading, spacing: 12) {
            lyricsHeader
            lyricsBody
        }
        .foregroundStyle(.white)
        .padding(15)
        .frame(maxWidth: .infinity, alignment: .leading)
        .background {
            RoundedRectangle(cornerRadius: 20, style: .continuous)
                .fill(Color.black.opacity(0.68))
                .background(.ultraThinMaterial, in: RoundedRectangle(cornerRadius: 20))
        }
        .overlay {
            RoundedRectangle(cornerRadius: 20, style: .continuous)
                .strokeBorder(
                    LinearGradient(
                        colors: [
                            .white.opacity(0.42),
                            .white.opacity(0.08),
                            .white.opacity(0.20)
                        ],
                        startPoint: .topLeading,
                        endPoint: .bottomTrailing
                    ),
                    lineWidth: 1
                )
        }
        .shadow(color: .black.opacity(0.3), radius: 10, y: 5)
    }
    
    private var seekBar: some View {
        VStack(spacing: 7) {
            GeometryReader { geo in
                HStack(spacing: 2) {
                    ForEach(0..<waveformBarCount, id: \.self) { index in
                        Capsule()
                            .fill(Color.white.opacity(0.72))
                            .frame(maxWidth: .infinity)
                            .frame(
                                height: waveformBarHeight(
                                    at: index,
                                    maxHeight: geo.size.height
                                )
                            )
                    }
                }
                .frame(maxWidth: .infinity, maxHeight: .infinity)
                .overlay(alignment: .leading) {
                    // The playhead is independent of the bar heights.
                    Capsule()
                        .fill(progressFill)
                        .frame(width: 2, height: geo.size.height)
                        .offset(
                            x: min(
                                max(geo.size.width * progress, 0),
                                max(geo.size.width - 2, 0)
                            )
                        )
                }
                .contentShape(Rectangle())
                .gesture(
                    DragGesture(minimumDistance: 0)
                        .onChanged { value in
                            // Freeze the displayed spectrum on the first drag event.
                            if !scrubbing {
                                frozenSpectrum = player.spectrum
                            }
    
                            scrubbing = true
    
                            let fraction = clamp01(
                                value.location.x / max(geo.size.width, 1)
                            )
    
                            scrubValue = fraction * player.duration
                        }
                        .onEnded { value in
                            let fraction = clamp01(
                                value.location.x / max(geo.size.width, 1)
                            )
    
                            player.seek(to: fraction * player.duration)
    
                            scrubbing = false
                            frozenSpectrum = nil
                        }
                )
            }
            .frame(height: 40)
    
            HStack {
                Text(formatTime(displayTime))
                Spacer()
                Text(formatTime(player.duration))
            }
            .font(.system(size: 10))
            .foregroundColor(secondaryText)
        }
    }
    
    private var displayedSpectrum: [Float] {
        if scrubbing, let frozenSpectrum {
            return frozenSpectrum
        }
    
        return player.spectrum
    }
    
    private func waveformBarHeight(
        at index: Int,
        maxHeight: CGFloat
    ) -> CGFloat {
        let spectrum = displayedSpectrum
    
        guard !spectrum.isEmpty else {
            return 3
        }
    
        let sourceIndex = min(
            spectrum.count - 1,
            index * spectrum.count / waveformBarCount
        )
    
        let magnitude = CGFloat(
            min(1, max(0, spectrum[sourceIndex]))
        )
    
        return 3 + magnitude * max(0, maxHeight - 3)
    }


    private func clamp01(_ x: Double) -> Double { min(max(x, 0), 1) }

    private var controls: some View {
        HStack {
            controlButton(icon: "shuffle", size: 20,
                          color: player.shuffleOn ? .mishGreen : (appleMusicLayout ? .white : mainText)) { player.shuffleOn.toggle() }
            Spacer()
            controlButton(icon: "backward.fill", size: 22, color: appleMusicLayout ? .white : nil) { player.previous() }
            Spacer()
            Button {
                player.togglePlay()
            } label: {
                Image(systemName: player.isPlaying ? "pause.fill" : "play.fill")
                    .font(.system(size: 22, weight: .bold))
                    .foregroundStyle(Color(hex: 0x242831))
                    .frame(width: 58, height: 58)
                    .contentTransition(.symbolEffect(.replace))
            }
            .buttonStyle(MishGlossyButtonStyle())
            Spacer()
            controlButton(icon: "forward.fill", size: 22, color: appleMusicLayout ? .white : nil) { player.next() }
            Spacer()
            controlButton(icon: player.repeatMode == .one ? "repeat.1" : "repeat", size: 20,
                          color: player.repeatMode == .off ? (appleMusicLayout ? .white : mainText) : .mishGreen) { player.cycleRepeat() }
        }
    }

    private var fxSummary: String {
        var parts: [String] = []
        if abs(player.playbackSpeed - 1) > 0.001 {
            let speed = player.playbackSpeed
            let isTenth = abs(speed * 10 - (speed * 10).rounded()) < 0.001
            parts.append(isTenth ? String(format: "%.1f×", speed) : String(format: "%.2f×", speed))
        }
        if abs(player.pitchSemitones) > 0.01 {
            parts.append(String(format: "%+.1f st", player.pitchSemitones))
        }
        if player.eqEnabled && player.eqBands.contains(where: { abs($0) >= 0.05 }) {
            parts.append("EQ")
        }
        return parts.isEmpty ? "Audio FX" : parts.joined(separator: " · ")
    }

    private var audioFXRow: some View {
        Button(action: onShowAudioFX) {
            HStack(spacing: 6) {
                Image(systemName: "slider.vertical.3")
                    .font(.system(size: 11, weight: .semibold))
                Text(fxSummary)
                    .font(.system(size: 11, weight: .semibold))
                    .monospacedDigit()
                    .lineLimit(1)
            }
            .foregroundStyle(
                player.isAudioFXActive
                    ? (specialMode ? Color.black : Color.mishGreen)
                    : mainText.opacity(0.85)
            )
            .padding(.horizontal, 12)
            .padding(.vertical, 7)
            .background(
                Capsule().fill(specialMode ? Color.black.opacity(0.08) : Color.white.opacity(0.12))
            )
            .overlay(
                Capsule().strokeBorder(
                    specialMode ? Color.black.opacity(0.15) : Color.white.opacity(0.16),
                    lineWidth: 1
                )
            )
        }
        .buttonStyle(.plain)
        .accessibilityLabel("Audio FX")
        .frame(maxWidth: .infinity)
    }

    private func controlButton(icon: String, size: CGFloat, color: Color? = nil,
                               action: @escaping () -> Void) -> some View {
        Button(action: action) {
            Image(systemName: icon).font(.system(size: size))
                .foregroundColor(color ?? mainText).frame(width: 44, height: 44)
        }
        .buttonStyle(.plain)
    }

    private var upNext: some View {
        VStack(alignment: .leading, spacing: 11) {
            HStack {
                Text("UP NEXT").font(.system(size: 10, weight: .heavy)).tracking(2)
                Spacer()
                Text("•••").font(.system(size: 10, weight: .heavy))
            }
            ForEach(Array(player.upNext.enumerated()), id: \.element.id) { offset, track in
                Button {
                    if let i = player.tracks.firstIndex(of: track) { player.play(index: i) }
                } label: {
                    TrackRow(track: track, badge: String(format: "%02d", offset + 1))
                }
                .buttonStyle(.plain)
            }
        }
        .padding(.top, 1)
    }
}

// MARK: - Shared pieces
struct TrackRow: View {
    @EnvironmentObject var player: PlayerModel
    let track: Track
    let badge: String
    var highlighted = false

    private var specialMode: Bool { player.isUnderscoresMode }

    var body: some View {
        HStack(spacing: 11) {
            ZStack {
                if let image = track.artwork {
                    Image(uiImage: image).resizable().scaledToFill()
                } else {
                    LinearGradient(colors: [Color(hex: 0x353639), Color(hex: 0x252629)],
                                   startPoint: .topLeading, endPoint: .bottomTrailing)
                    Text("m").font(.custom("delagothicone-regular", size: 19))
                        .foregroundStyle(Color(hex: 0xC9C9CD))
                }
            }
            .frame(width: 39, height: 39)
            .clipShape(RoundedRectangle(cornerRadius: 8, style: .continuous))
            VStack(alignment: .leading, spacing: 3) {
                Text(track.title).font(.system(size: 12, weight: .semibold))
                    .foregroundColor(highlighted ? .mishGreen : (specialMode ? .black : .white))
                    .lineLimit(1)
                Text(track.artist).font(.system(size: 10))
                    .foregroundColor(specialMode ? Color.black.opacity(0.58) : .mishDim)
                    .lineLimit(1)
            }
            Spacer(minLength: 8)
            Text(track.duration > 0 ? formatTime(track.duration) : "")
                .font(.system(size: 10))
                .foregroundColor(specialMode ? Color.black.opacity(0.58) : .mishDim)
        }
        .contentShape(Rectangle())
    }
}



struct TrackList: View {
    @EnvironmentObject var player: PlayerModel
    let tracks: [Track]
    let onSelect: (Track) -> Void
    var onRemove: ((Track) -> Void)? = nil
    var removeLabel: String = "Remove"
    var allowsPlaylistAdd: Bool = false
    @State private var revealedTrackID: UUID? = nil

    private var specialMode: Bool { player.isUnderscoresMode }

    var body: some View {
        ScrollView(showsIndicators: false) {
            LazyVStack(alignment: .leading, spacing: 10) {
                ForEach(Array(tracks.enumerated()), id: \.element.id) { offset, track in
                    HStack(spacing: 8) {
                        Button { onSelect(track) } label: {
                            TrackRow(track: track,
                                     badge: String(format: "%02d", offset + 1),
                                     highlighted: track == player.currentTrack)
                        }
                        .buttonStyle(.plain)

                        if let onRemove {
                            if revealedTrackID == track.id {
                                Button(role: .destructive) {
                                    onRemove(track)
                                    revealedTrackID = nil
                                } label: {
                                    Image(systemName: "trash.fill")
                                        .font(.system(size: 16, weight: .semibold))
                                        .foregroundStyle(.red)
                                        .frame(width: 42, height: 42)
                                        .background(Color.red.opacity(0.12),
                                                    in: RoundedRectangle(cornerRadius: 10))
                                }
                                .buttonStyle(.plain)
                                .accessibilityLabel(removeLabel)
                            } else {
                                Menu {
                                    if allowsPlaylistAdd {
                                        playlistMenu(for: track)
                                    }
                                    Button(role: .destructive) { onRemove(track) } label: {
                                        Label(removeLabel, systemImage: "trash")
                                    }
                                } label: {
                                    Image(systemName: "ellipsis")
                                        .font(.system(size: 17, weight: .semibold))
                                        .foregroundStyle(specialMode ? Color.black.opacity(0.7) : Color.mishDim)
                                        .frame(width: 32, height: 42)
                                        .contentShape(Rectangle())
                                }
                            }
                        }
                    }
                    .contentShape(Rectangle())
                    .simultaneousGesture(
                        DragGesture(minimumDistance: 20)
                            .onEnded { value in
                                if value.translation.width < -35 {
                                    withAnimation(.easeOut(duration: 0.18)) { revealedTrackID = track.id }
                                } else if value.translation.width > 35, revealedTrackID == track.id {
                                    withAnimation(.easeOut(duration: 0.18)) { revealedTrackID = nil }
                                }
                            }
                    )
                }
            }
            .padding(.horizontal, 20)
            .padding(.vertical, 12)
        }
        .foregroundStyle(specialMode ? Color.black : Color.white)
    }

    @ViewBuilder
    private func playlistMenu(for track: Track) -> some View {
        Menu {
            if player.playlists.isEmpty {
                Text("No playlists yet. Tap + in Library to make one.")
            } else {
                ForEach(player.playlists) { playlist in
                    Button(playlist.name) {
                        player.addToPlaylist(id: playlist.id, track: track)
                    }
                }
            }
        } label: {
            Label("Add to Playlist", systemImage: "text.badge.plus")
        }
    }
}

struct NavContainer<Content: View>: View {
    private let content: Content
    init(@ViewBuilder content: () -> Content) {
        self.content = content()
    }

    var body: some View {
        if #available(iOS 16.0, *) {
            NavigationStack { content }
        } else {
            NavigationView { content }
                .navigationViewStyle(.stack)
        }
    }
}


private struct BackgroundSettingsView: View {
    @AppStorage("mishAlbumBlurEnabled")
    private var blurEnabled = true

    @AppStorage("mishAlbumBlurRadius")
    private var blurRadius = 55.0
    
    @AppStorage("mishSpecialArtistModesEnabled")
    private var specialArtistModesEnabled = true

    @AppStorage("mishSmilePlusWallEnabled")
    private var smilePlusWallEnabled = true

    var body: some View {
        NavContainer {
            Form {
                Section("Album Artwork") {
                    Toggle("Blurred Background", isOn: $blurEnabled)

                    VStack(alignment: .leading, spacing: 12) {
                        HStack {
                            Text("Blur Radius")
                            Spacer()
                            Text("\(Int(blurRadius))")
                                .monospacedDigit()
                                .foregroundStyle(.secondary)
                        }

                        Slider(
                            value: $blurRadius,
                            in: 0...100,
                            step: 1
                        )
                        .disabled(!blurEnabled)

                        HStack {
                            Text("Sharp")
                            Spacer()
                            Text("Dreamy")
                        }
                        .font(.caption)
                        .foregroundStyle(.secondary)
                    }
                }
                
                Section("Visual Effects") {
                    Toggle(
                        "Artist-specific backgrounds",
                        isOn: $specialArtistModesEnabled
                    )
                
                    Text(
                        "Controls the special Underscores and Jane Remover backgrounds."
                    )
                    .font(.caption)
                    .foregroundStyle(.secondary)

                    Toggle(
                        "Smile Plus album wall",
                        isOn: $smilePlusWallEnabled
                    )

                    Text(
                        "Scrolling album art wall on SMILE! :D plus+. Turn off to use the normal album art background."
                    )
                    .font(.caption)
                    .foregroundStyle(.secondary)
                }
                
                Section {
                    Button("Reset to Default") {
                        blurEnabled = true
                        blurRadius = 55
                    }
                }
            }
            .navigationTitle("Background")
            .navigationBarTitleDisplayMode(.inline)
        }
        .preferredColorScheme(.dark)
    }
}


private struct DoItVideoArtwork: UIViewRepresentable {
    let songTime: TimeInterval
    let isPlaying: Bool

    final class VideoView: UIView {
        override class var layerClass: AnyClass {
            AVPlayerLayer.self
        }

        var playerLayer: AVPlayerLayer {
            layer as! AVPlayerLayer
        }
    }

    final class Coordinator {
        var player: AVPlayer?
    }

    func makeCoordinator() -> Coordinator {
        Coordinator()
    }

    func makeUIView(context: Context) -> VideoView {
        let view = VideoView()
        view.backgroundColor = .black
        view.playerLayer.videoGravity = .resizeAspectFill

        guard let url = Bundle.main.url(
            forResource: "doItVideo",
            withExtension: "mp4"
        ) else {
            print("Mish: doItVideo.mp4 not found in app bundle")
            return view
        }

        let player = AVPlayer(url: url)
        player.isMuted = true
        player.actionAtItemEnd = .pause

        context.coordinator.player = player
        view.playerLayer.player = player

        return view
    }

    func updateUIView(
        _ uiView: VideoView,
        context: Context
    ) {
        guard let player = context.coordinator.player else {
            return
        }

        player.isMuted = true

        let videoTime = player.currentTime().seconds
        let targetTime = max(
            0,
            songTime.isFinite ? songTime : 0
        )

        // Correct drift without seeking on every tiny time update.
        if !videoTime.isFinite ||
            abs(videoTime - targetTime) > 0.75 {

            let target = CMTime(
                seconds: targetTime,
                preferredTimescale: 600
            )

            player.seek(
                to: target,
                toleranceBefore: .zero,
                toleranceAfter: .zero
            ) { finished in
                guard finished else { return }

                if isPlaying {
                    player.play()
                } else {
                    player.pause()
                }
            }
        } else if isPlaying {
            if player.rate == 0 {
                player.play()
            }
        } else {
            player.pause()
        }
    }

    static func dismantleUIView(
        _ uiView: VideoView,
        coordinator: Coordinator
    ) {
        coordinator.player?.pause()
        uiView.playerLayer.player = nil
        coordinator.player = nil
    }
}



private struct BeautySleepVideoBackground: UIViewRepresentable {
    final class VideoView: UIView {
        override class var layerClass: AnyClass {
            AVPlayerLayer.self
        }

        var playerLayer: AVPlayerLayer {
            layer as! AVPlayerLayer
        }
    }

    final class Coordinator {
        var player: AVQueuePlayer?
        var looper: AVPlayerLooper?
    }

    func makeCoordinator() -> Coordinator {
        Coordinator()
    }

    func makeUIView(context: Context) -> VideoView {
        let view = VideoView()
        view.backgroundColor = .black
        view.playerLayer.videoGravity = .resizeAspectFill

        guard let url = Bundle.main.url(
            forResource: "beautysleep_cropped",
            withExtension: "mp4"
        ) else {
            print(
                "Mish: beautysleep_cropped.mp4 not found in app bundle"
            )
            return view
        }

        let item = AVPlayerItem(url: url)
        let player = AVQueuePlayer()
        player.isMuted = true
        player.actionAtItemEnd = .none

        context.coordinator.player = player
        context.coordinator.looper = AVPlayerLooper(
            player: player,
            templateItem: item
        )

        view.playerLayer.player = player
        player.play()

        return view
    }

    func updateUIView(
        _ uiView: VideoView,
        context: Context
    ) {
        // The video loops independently of music playback.
    }

    static func dismantleUIView(
        _ uiView: VideoView,
        coordinator: Coordinator
    ) {
        coordinator.player?.pause()
        uiView.playerLayer.player = nil
        coordinator.looper = nil
        coordinator.player = nil
    }
}
